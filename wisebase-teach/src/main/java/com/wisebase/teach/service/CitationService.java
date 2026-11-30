package com.wisebase.teach.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.wisebase.teach.dto.CitationVO;
import com.wisebase.teach.dto.SourceRef;
import com.wisebase.teach.entity.TeachGoalSource;
import com.wisebase.teach.entity.TeachLesson;
import com.wisebase.teach.entity.TeachLessonCitation;
import com.wisebase.teach.entity.TeachSource;
import com.wisebase.teach.mapper.TeachGoalSourceMapper;
import com.wisebase.teach.mapper.TeachLessonCitationMapper;
import com.wisebase.teach.mapper.TeachSourceMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 引用溯源：把检索命中的切片写入 teach_source / teach_goal_source，
 * 再根据生成正文中的 [S1] 标记写入 teach_lesson_citation。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CitationService {

    private static final Pattern CITATION_PATTERN = Pattern.compile("\\[S(\\d+)]");
    private static final int QUOTE_MAX_CHARS = 500;
    private static final int SNIPPET_MAX_CHARS = 1000;

    private final TeachSourceMapper sourceMapper;
    private final TeachGoalSourceMapper goalSourceMapper;
    private final TeachLessonCitationMapper citationMapper;

    /**
     * 为章节建立来源与引用关系，返回正文实际引用到的条目（按 [S1] 序号排序）。
     */
    @Transactional(rollbackFor = Exception.class)
    public List<CitationVO> persist(TeachLesson lesson, Long sectionId, String contentMd,
                                    List<SourceRef> refs) {
        if (refs == null || refs.isEmpty()) {
            return List.of();
        }
        Map<Integer, SourceRef> refByIndex = new LinkedHashMap<>();
        Map<Integer, TeachSource> sourceByIndex = new LinkedHashMap<>();
        for (SourceRef ref : refs) {
            // 用户切片与网页来源都要落库；两者都缺标识的脏数据跳过
            if (ref.chunkId() == null && (ref.url() == null || ref.url().isBlank())) {
                continue;
            }
            TeachSource source = ensureSource(lesson.getTenantId(), ref);
            ensureGoalSource(lesson.getTenantId(), lesson.getGoalId(), source.getId());
            refByIndex.put(ref.index(), ref);
            sourceByIndex.put(ref.index(), source);
        }

        Set<Integer> cited = parseCitationIndices(contentMd);
        List<CitationVO> result = new ArrayList<>();
        for (Map.Entry<Integer, TeachSource> entry : sourceByIndex.entrySet()) {
            Integer index = entry.getKey();
            if (!cited.contains(index)) {
                continue;
            }
            SourceRef ref = refByIndex.get(index);
            TeachSource source = entry.getValue();
            ensureCitation(lesson, sectionId, source.getId(), ref, index);
            result.add(toVO(index, source, ref));
        }
        log.info("[teach-citation] lessonId={}, sectionId={}, refs={}, cited={}",
                lesson.getId(), sectionId, sourceByIndex.size(), result.size());
        return result;
    }

    /** 章节结果被丢弃（取消/版本变更）时清理已写入的引用，避免统计虚高 */
    @Transactional
    public void removeBySection(Long sectionId) {
        citationMapper.delete(Wrappers.<TeachLessonCitation>lambdaQuery()
                .eq(TeachLessonCitation::getSectionId, sectionId));
    }

    private TeachSource ensureSource(Long tenantId, SourceRef ref) {
        boolean web = ref.isWeb();
        String sourceKey = web
                ? "web-" + sha256(ref.canonicalUrl() == null || ref.canonicalUrl().isBlank()
                        ? ref.url() : ref.canonicalUrl())
                : "chunk-" + ref.chunkId();
        TeachSource existing = sourceMapper.selectOne(Wrappers.<TeachSource>lambdaQuery()
                .eq(TeachSource::getTenantId, tenantId)
                .eq(TeachSource::getSourceKey, sourceKey)
                .last("LIMIT 1"));
        if (existing != null) {
            fillSnapshotKey(existing, ref);
            return existing;
        }
        TeachSource source = new TeachSource();
        source.setTenantId(tenantId);
        source.setSourceKey(sourceKey);
        if (web) {
            int level = ref.authorityLevel() == null ? 4 : ref.authorityLevel();
            source.setSourceType("WEB");
            source.setUrl(ref.url());
            source.setCanonicalUrl(ref.canonicalUrl());
            source.setDomain(ref.domain());
            source.setAuthorityLevel(level);
            // 等级 4 为一般网页，显式标记「未经权威验证」
            source.setUnverified(level >= 4 ? 1 : 0);
            source.setPublishedAt(ref.publishedAt());
            // P1-B：记录原文快照地址；抓取/快照失败时为空，引用仍保留原始 URL
            source.setSnapshotKey(ref.snapshotKey());
        } else {
            source.setSourceType("KB_CHUNK");
            source.setKbId(ref.kbId());
            source.setDocId(ref.docId());
            source.setChunkId(ref.chunkId());
            source.setAuthorityLevel(1);
            source.setUnverified(0);
        }
        source.setTitle(ref.docName());
        source.setSnippet(truncate(ref.content(), SNIPPET_MAX_CHARS));
        source.setContentHash(sha256(ref.content()));
        source.setFetchedAt(LocalDateTime.now());
        source.setStatus("ACTIVE");
        try {
            sourceMapper.insert(source);
            return source;
        } catch (DuplicateKeyException e) {
            TeachSource duplicated = sourceMapper.selectOne(Wrappers.<TeachSource>lambdaQuery()
                    .eq(TeachSource::getTenantId, tenantId)
                    .eq(TeachSource::getSourceKey, sourceKey)
                    .last("LIMIT 1"));
            if (duplicated == null) {
                throw e;
            }
            return duplicated;
        }
    }

    /**
     * 已存在的网页来源在后续检索中拿到快照地址时补齐，避免历史来源永远缺快照。
     * 补齐失败只告警：引用关系本身仍然有效。
     */
    private void fillSnapshotKey(TeachSource source, SourceRef ref) {
        String key = ref.snapshotKey();
        if (!ref.isWeb() || key == null || key.isBlank()
                || (source.getSnapshotKey() != null && !source.getSnapshotKey().isBlank())) {
            return;
        }
        source.setSnapshotKey(key);
        try {
            sourceMapper.updateById(source);
        } catch (Exception e) {
            log.warn("[teach-citation] 补齐快照地址失败 sourceId={}: {}", source.getId(), e.getMessage());
        }
    }

    private void ensureGoalSource(Long tenantId, Long goalId, Long sourceId) {
        TeachGoalSource existing = goalSourceMapper.selectOne(Wrappers.<TeachGoalSource>lambdaQuery()
                .eq(TeachGoalSource::getGoalId, goalId)
                .eq(TeachGoalSource::getSourceId, sourceId)
                .last("LIMIT 1"));
        if (existing != null) {
            return;
        }
        TeachGoalSource relation = new TeachGoalSource();
        relation.setTenantId(tenantId);
        relation.setGoalId(goalId);
        relation.setSourceId(sourceId);
        relation.setFirstUsedAt(LocalDateTime.now());
        try {
            goalSourceMapper.insert(relation);
        } catch (DuplicateKeyException ignored) {
            // 并发章节同时命中同一来源，唯一键兜底
        }
    }

    private void ensureCitation(TeachLesson lesson, Long sectionId, Long sourceId,
                                SourceRef ref, int index) {
        TeachLessonCitation existing = citationMapper.selectOne(Wrappers.<TeachLessonCitation>lambdaQuery()
                .eq(TeachLessonCitation::getSectionId, sectionId)
                .eq(TeachLessonCitation::getSourceId, sourceId)
                .last("LIMIT 1"));
        if (existing != null) {
            return;
        }
        TeachLessonCitation citation = new TeachLessonCitation();
        citation.setTenantId(lesson.getTenantId());
        citation.setLessonId(lesson.getId());
        citation.setSectionId(sectionId);
        citation.setSourceId(sourceId);
        citation.setQuote(truncate(ref.content(), QUOTE_MAX_CHARS));
        citation.setLocator(locatorOf(ref));
        citation.setRelevance(ref.rerankScore() == null ? null : BigDecimal.valueOf(ref.rerankScore()));
        citation.setOrderNo(index);
        try {
            citationMapper.insert(citation);
        } catch (DuplicateKeyException ignored) {
            // 同一章节同一来源只保留一条关系
        }
    }

    /** package-private 以便单元测试直接覆盖解析规则 */
    Set<Integer> parseCitationIndices(String content) {
        Set<Integer> indices = new LinkedHashSet<>();
        if (content == null) {
            return indices;
        }
        Matcher matcher = CITATION_PATTERN.matcher(content);
        while (matcher.find()) {
            try {
                indices.add(Integer.parseInt(matcher.group(1)));
            } catch (NumberFormatException ignored) {
                // 非法序号忽略
            }
        }
        return indices;
    }

    private CitationVO toVO(int index, TeachSource source, SourceRef ref) {
        CitationVO vo = new CitationVO();
        vo.setIndex(index);
        vo.setSourceId(source.getId());
        vo.setKbId(source.getKbId());
        vo.setChunkId(source.getChunkId());
        vo.setDocId(source.getDocId());
        vo.setDocName(source.getTitle());
        vo.setQuote(truncate(ref.content(), QUOTE_MAX_CHARS));
        vo.setLocator(locatorOf(ref));
        vo.setRelevance(ref.rerankScore());
        vo.setAuthorityLevel(source.getAuthorityLevel());
        vo.setSourceType(source.getSourceType());
        vo.setUrl(source.getUrl());
        vo.setDomain(source.getDomain());
        vo.setPublishedAt(source.getPublishedAt());
        vo.setSnapshotKey(source.getSnapshotKey());
        vo.setFetchedAt(source.getFetchedAt());
        return vo;
    }

    private String locatorOf(SourceRef ref) {
        if (ref.isWeb()) {
            return truncate(ref.docName() == null ? ref.domain() : ref.docName(), 200);
        }
        return (ref.docName() == null ? "用户资料" : ref.docName())
                + " #" + (ref.seq() == null ? "-" : ref.seq() + 1);
    }

    private String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private String sha256(String value) {
        if (value == null) {
            return null;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }
}
