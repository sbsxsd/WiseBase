package com.wisebase.teach.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.wisebase.teach.config.TeachProperties;
import com.wisebase.teach.dto.CitationVO;
import com.wisebase.teach.dto.RefreshCheckVO;
import com.wisebase.teach.entity.TeachLesson;
import com.wisebase.teach.entity.TeachLessonSection;
import com.wisebase.teach.entity.TeachSource;
import com.wisebase.teach.mapper.TeachLessonSectionMapper;
import com.wisebase.teach.mapper.TeachSourceMapper;
import com.wisebase.teach.util.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * 增量更新提醒（P3）：网页内容会随时间变化，文档引用的 WEB 来源抓取时间
 * 超过 {@code wisebase.teach.refresh.stale-days}（默认 30 天）即视为可能过期，
 * 阅读页据此展示提醒条并列出受影响章节。纯查询实现，零 LLM 成本。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TeachRefreshService {

    private final TeachLessonService lessonService;
    private final TeachLessonSectionMapper sectionMapper;
    private final TeachSourceMapper sourceMapper;
    private final TeachProperties properties;

    /** 检查文档当前版本引用的网页来源时效 */
    public RefreshCheckVO check(Long lessonId) {
        TeachLesson lesson = lessonService.requireOwned(lessonId);
        RefreshCheckVO vo = new RefreshCheckVO();
        vo.setStaleDays(properties.getRefresh().getStaleDays());
        List<RefreshCheckVO.StaleSource> stale = new ArrayList<>();
        if (properties.getRefresh().isEnabled()) {
            stale = findStaleSources(lesson, LocalDateTime.now(),
                    properties.getRefresh().getStaleDays());
        }
        vo.setSources(stale);
        vo.setStaleCount(stale.size());
        vo.setStale(!stale.isEmpty());
        return vo;
    }

    /** package-private 以便单元测试 */
    List<RefreshCheckVO.StaleSource> findStaleSources(TeachLesson lesson,
                                                      LocalDateTime now, int staleDays) {
        List<TeachLessonSection> sections = sectionMapper.selectList(
                Wrappers.<TeachLessonSection>lambdaQuery()
                        .eq(TeachLessonSection::getLessonId, lesson.getId())
                        .eq(TeachLessonSection::getVersion, lesson.getVersion())
                        .orderByAsc(TeachLessonSection::getSeq));
        // sourceId → 过期来源聚合（章节序号去重升序）
        Map<Long, RefreshCheckVO.StaleSource> staleBySource = new LinkedHashMap<>();
        for (TeachLessonSection section : sections) {
            for (CitationVO citation : JsonUtils.parseList(section.getCitations(), CitationVO.class)) {
                if (citation.getSourceId() == null || staleBySource.containsKey(citation.getSourceId())) {
                    continue;
                }
                TeachSource source = sourceMapper.selectById(citation.getSourceId());
                if (source == null || !source.getTenantId().equals(lesson.getTenantId())) {
                    continue;
                }
                Integer days = daysOld(source, now);
                if (days == null) {
                    continue;
                }
                if (days >= staleDays && staleBySource.size() < 20) {
                    RefreshCheckVO.StaleSource item = new RefreshCheckVO.StaleSource();
                    item.setSourceId(source.getId());
                    item.setDocName(source.getTitle());
                    item.setUrl(source.getUrl());
                    item.setSourceType(source.getSourceType());
                    item.setFetchedAt(source.getFetchedAt());
                    item.setDaysOld(days);
                    item.setSectionSeqs(new ArrayList<>(new TreeSet<>(List.of(section.getSeq()))));
                    staleBySource.put(source.getId(), item);
                }
            }
        }
        // 第二轮补齐同一来源在其他章节的引用序号
        for (TeachLessonSection section : sections) {
            for (CitationVO citation : JsonUtils.parseList(section.getCitations(), CitationVO.class)) {
                RefreshCheckVO.StaleSource item = citation.getSourceId() == null
                        ? null : staleBySource.get(citation.getSourceId());
                if (item != null && !item.getSectionSeqs().contains(section.getSeq())) {
                    item.getSectionSeqs().add(section.getSeq());
                }
            }
        }
        return new ArrayList<>(staleBySource.values());
    }

    /** 距抓取时间的天数；无抓取时间的来源（如 KB_CHUNK）不参与过期判断 */
    private Integer daysOld(TeachSource source, LocalDateTime now) {
        LocalDateTime fetchedAt = source.getFetchedAt();
        if (fetchedAt == null) {
            return null;
        }
        Duration duration = Duration.between(fetchedAt, now);
        return (int) duration.toDays();
    }
}
