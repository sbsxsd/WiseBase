package com.wisebase.teach.service;

import com.wisebase.teach.client.KbInternalClient;
import com.wisebase.teach.client.SafeWebFetcher;
import com.wisebase.teach.client.TavilySearchClient;
import com.wisebase.teach.config.TeachProperties;
import com.wisebase.teach.dto.SourceRef;
import com.wisebase.teach.entity.TeachGoal;
import com.wisebase.teach.entity.TeachLessonSection;
import com.wisebase.teach.mapper.TeachSourceMapper;
import com.wisebase.teach.util.JsonUtils;
import com.wisebase.teach.util.WebContentExtractor;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.wisebase.teach.entity.TeachSource;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 权威检索（P1）：章节目标 → 检索式 → 白名单检索 → 去重 → 权威度打分 → Prompt 来源。
 *
 * <p>检索结果先按权威度/相关度/时效打分排序，再对排名靠前的来源做受控抓取与正文抽取：
 * 抓取成功时用抽取正文替换检索摘要，并把清洗后的 HTML 写入 MinIO 快照、正文入库租户研究素材库；
 * 7 天内抓取过的页面直接复用，不再重复抓取与入库（复用期以 teach_source.fetchedAt 判定）。
 * 抓取、抽取、快照或入库任一环节失败都降级为检索摘要，章节生成继续使用用户知识库或通用知识。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ResearchService {

    private static final int CONTENT_MAX_CHARS = 1200;
    /** 抓取成功后进入 Prompt 的正文上限，完整正文只保留在快照与研究素材库 */
    private static final int FETCHED_CONTENT_MAX_CHARS = 2000;
    /** 权威度权重：权威 0.5 / 相关度 0.3 / 时效 0.2 */
    private static final double W_AUTHORITY = 0.5;
    private static final double W_RELEVANCE = 0.3;
    private static final double W_FRESHNESS = 0.2;

    private final TeachProperties properties;
    private final TavilySearchClient tavilyClient;
    private final AuthorityService authorityService;
    private final LlmService llmService;
    private final SafeWebFetcher safeWebFetcher;
    private final WebSnapshotService webSnapshotService;
    private final TeachSourceMapper sourceMapper;
    private final KbInternalClient kbClient;

    public boolean usable() {
        return properties.getResearch().isEnabled() && tavilyClient.available();
    }

    /**
     * 为章节检索权威网页，返回从 {@code startIndex} 开始编号的来源引用。
     * 永不抛异常：检索不可用时返回空列表。
     */
    public List<SourceRef> research(TeachGoal goal, TeachLessonSection section,
                                    Long jobId, Long lessonId, int startIndex, int limit) {
        if (!usable() || goal == null || section == null || limit <= 0) {
            return List.of();
        }
        TeachProperties.Research config = properties.getResearch();
        List<String> queries = planQueries(goal, section, jobId, lessonId, config.getMaxQueriesPerSection());
        if (queries.isEmpty()) {
            return List.of();
        }
        Map<String, Candidate> candidates = new LinkedHashMap<>();
        for (String query : queries) {
            try {
                List<TavilySearchClient.SearchResult> results =
                        tavilyClient.search(query, config.getMaxResultsPerQuery(), authorityService.domains());
                for (TavilySearchClient.SearchResult result : results) {
                    Candidate candidate = toCandidate(result);
                    if (candidate == null) {
                        continue;
                    }
                    // 同一 canonical_url 只保留得分更高的一条
                    candidates.merge(candidate.canonicalUrl(), candidate,
                            (oldOne, newOne) -> oldOne.score() >= newOne.score() ? oldOne : newOne);
                }
            } catch (Exception e) {
                log.warn("[teach-research] 检索失败，跳过该检索式 lessonId={}, query={}: {}",
                        lessonId, query, e.getMessage());
            }
        }
        if (candidates.isEmpty()) {
            log.info("[teach-research] 未检索到可用来源 lessonId={}, queries={}", lessonId, queries.size());
            return List.of();
        }
        List<Candidate> ranked = candidates.values().stream()
                .sorted(Comparator.comparingDouble(Candidate::score).reversed())
                .limit(limit)
                .toList();
        List<SourceRef> refs = new ArrayList<>();
        int index = startIndex;
        // 每章抓取预算固定，避免章节生成因外部抓取阻塞过久
        int fetchBudget = config.isFetchEnabled() ? Math.max(0, config.getMaxFetchPerSection()) : 0;
        int fetchAttempts = 0;
        // 研究素材库 kbId 懒初始化：首个抓取成功时才建库/查库，避免无关租户白白建库
        Long researchKbId = null;
        LocalDateTime reuseSince = LocalDateTime.now().minusDays(Math.max(1, config.getReuseDays()));
        for (Candidate candidate : ranked) {
            String content = candidate.content();
            String snapshotKey = null;
            boolean reusable = recentlyFetched(goal.getTenantId(), candidate.canonicalUrl(), reuseSince);
            if (!reusable && fetchAttempts < fetchBudget) {
                fetchAttempts++;
                try {
                    SafeWebFetcher.FetchedPage page = safeWebFetcher.fetch(candidate.url());
                    WebContentExtractor.ExtractedContent extracted = WebContentExtractor.extract(
                            page.html(), page.uri().toString(), config.getExtractMaxChars());
                    snapshotKey = webSnapshotService.capture(goal.getTenantId(),
                            candidate.canonicalUrl(), extracted.html());
                    content = truncate(extracted.text(), FETCHED_CONTENT_MAX_CHARS);
                    // 正文入库研究素材库（kb 侧按来源去重键幂等），供后续章节复用检索
                    if (researchKbId == null) {
                        researchKbId = kbClient.ensureResearchKb(goal.getTenantId(), goal.getUserId());
                    }
                    if (researchKbId != null) {
                        kbClient.ingestResearchDoc(goal.getTenantId(), goal.getUserId(), researchKbId,
                                candidate.title(), candidate.canonicalUrl(), extracted.text());
                    }
                } catch (Exception e) {
                    log.warn("[teach-research] 原文抓取失败，降级使用检索摘要 lessonId={}, url={}: {}",
                            lessonId, candidate.url(), e.getMessage());
                }
            }
            refs.add(SourceRef.web(index++, candidate.title(), candidate.url(), candidate.canonicalUrl(),
                    candidate.domain(), candidate.authorityLevel(), content,
                    candidate.relevance(), candidate.publishedAt(), snapshotKey));
        }
        log.info("[teach-research] 命中来源 lessonId={}, queries={}, candidates={}, used={}, fetched={}",
                lessonId, queries.size(), candidates.size(), refs.size(), fetchAttempts);
        return refs;
    }

    /** 网页来源的 teach_source 去重键，与 CitationService 保持一致 */
    static String sourceKeyOf(String canonicalUrl) {
        return "web-" + sha256Hex(canonicalUrl);
    }

    /** 7 天复用判定：同租户同页面在 reuseSince 之后抓取过即复用，不再重新抓取与入库 */
    private boolean recentlyFetched(Long tenantId, String canonicalUrl, LocalDateTime reuseSince) {
        if (tenantId == null || canonicalUrl == null || canonicalUrl.isBlank()) {
            return false;
        }
        try {
            Long count = sourceMapper.selectCount(Wrappers.<TeachSource>lambdaQuery()
                    .eq(TeachSource::getTenantId, tenantId)
                    .eq(TeachSource::getSourceKey, sourceKeyOf(canonicalUrl))
                    .ge(TeachSource::getFetchedAt, reuseSince));
            return count != null && count > 0;
        } catch (Exception e) {
            log.warn("[teach-research] 复用检查失败，按未抓取处理: {}", e.getMessage());
            return false;
        }
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return value; // 理论不可达：退化用原文作键，仅损失一次复用机会
        }
    }

    /** 生成 1~max 条检索式；LLM 失败时退化为「章节标题 + 目标」单条检索式 */
    List<String> planQueries(TeachGoal goal, TeachLessonSection section,
                             Long jobId, Long lessonId, int max) {
        String title = section.getTitle() == null ? "" : section.getTitle();
        String objective = section.getObjective() == null ? "" : section.getObjective();
        String fallback = (title + " " + objective).trim();
        Set<String> queries = new LinkedHashSet<>();
        try {
            String system = "你是计算机/AI 课程的检索式规划助手。只输出 JSON 字符串数组，不要输出解释或 Markdown 代码块。";
            String user = "章节标题：" + title + "\n"
                    + "章节目标：" + objective + "\n"
                    + "学习者水平：" + (goal.getLearnerLevel() == null ? "零基础" : goal.getLearnerLevel()) + "\n"
                    + "请输出 " + Math.max(1, max) + " 条中文检索式组成的 JSON 数组，"
                    + "每条包含技术名与版本/关键字，避免完整问句。示例：[\"Spring Boot 3 自动配置原理\"]";
            String content = llmService.complete("RESEARCH_QUERY", goal.getTenantId(), jobId, lessonId,
                    system, user);
            for (String query : JsonUtils.parseList(stripCodeFence(content), String.class)) {
                if (query != null && !query.isBlank()) {
                    queries.add(query.trim());
                }
                if (queries.size() >= max) {
                    break;
                }
            }
        } catch (Exception e) {
            log.warn("[teach-research] 检索式生成失败，退化为标题检索 lessonId={}: {}", lessonId, e.getMessage());
        }
        if (queries.isEmpty() && !fallback.isBlank()) {
            queries.add(fallback);
        }
        return new ArrayList<>(queries);
    }

    private Candidate toCandidate(TavilySearchClient.SearchResult result) {
        if (result == null || result.url() == null || result.url().isBlank()
                || result.content() == null || result.content().isBlank()) {
            return null;
        }
        String host = AuthorityService.hostOf(result.url());
        if (host == null) {
            return null;
        }
        String canonicalUrl = canonicalize(result.url());
        int level = authorityService.levelOfHost(host);
        Double relevance = result.score();
        LocalDate publishedAt = parseDate(result.publishedDate());
        String content = result.content().length() > CONTENT_MAX_CHARS
                ? result.content().substring(0, CONTENT_MAX_CHARS) : result.content();
        String title = result.title() == null || result.title().isBlank() ? host : result.title().trim();
        return new Candidate(title, result.url(), canonicalUrl, host, level, relevance,
                publishedAt, content, combinedScore(level, relevance, publishedAt));
    }

    /** 规范化 URL：去 fragment、去 utm_ 与 ref 跟踪参数、统一小写主机与空路径 */
    static String canonicalize(String url) {
        if (url == null || url.isBlank()) {
            return "";
        }
        try {
            URI uri = URI.create(url.trim());
            String scheme = uri.getScheme() == null ? "https" : uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            StringBuilder sb = new StringBuilder(scheme).append("://").append(host);
            if (uri.getPort() > 0 && uri.getPort() != 80 && uri.getPort() != 443) {
                sb.append(':').append(uri.getPort());
            }
            String path = uri.getPath() == null || uri.getPath().isEmpty() ? "/" : uri.getPath();
            sb.append(path);
            String query = stripTrackingParams(uri.getRawQuery());
            if (!query.isEmpty()) {
                sb.append('?').append(query);
            }
            return sb.toString();
        } catch (Exception e) {
            return url.trim();
        }
    }

    /** 过滤 utm_ / ref 等跟踪参数，其余参数按字典序保留，保证同一页面的去重键稳定 */
    static String stripTrackingParams(String rawQuery) {
        if (rawQuery == null || rawQuery.isBlank()) {
            return "";
        }
        List<String> kept = new ArrayList<>();
        for (String pair : rawQuery.split("&")) {
            if (pair.isBlank()) {
                continue;
            }
            String key = pair.contains("=") ? pair.substring(0, pair.indexOf('=')) : pair;
            String lower = key.toLowerCase(Locale.ROOT);
            if (lower.startsWith("utm_") || lower.equals("ref") || lower.equals("spm")) {
                continue;
            }
            kept.add(pair);
        }
        kept.sort(String::compareTo);
        return String.join("&", kept);
    }

    /** 权威等级归一化：1 级 1.0，2 级 0.75，3 级 0.5，4 级 0.25 */
    static double authorityWeight(int level) {
        return switch (level) {
            case 1 -> 1.0;
            case 2 -> 0.75;
            case 3 -> 0.5;
            default -> 0.25;
        };
    }

    /** 时效归一化：一年内 1.0，两年内 0.6，更早 0.3，未知 0.5 */
    static double freshnessWeight(LocalDate publishedAt) {
        if (publishedAt == null) {
            return 0.5;
        }
        long days = ChronoUnit.DAYS.between(publishedAt, LocalDate.now());
        if (days <= 365) {
            return 1.0;
        }
        if (days <= 730) {
            return 0.6;
        }
        return 0.3;
    }

    static double combinedScore(int level, Double relevance, LocalDate publishedAt) {
        double rel = relevance == null ? 0.5 : Math.max(0, Math.min(1, relevance));
        return W_AUTHORITY * authorityWeight(level)
                + W_RELEVANCE * rel
                + W_FRESHNESS * freshnessWeight(publishedAt);
    }

    static LocalDate parseDate(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.trim().length() > 10 ? value.trim().substring(0, 10) : value.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String stripCodeFence(String content) {
        if (content == null) {
            return "";
        }
        String text = content.trim();
        if (text.startsWith("```")) {
            int firstLineEnd = text.indexOf('\n');
            int lastFence = text.lastIndexOf("```");
            if (firstLineEnd > 0 && lastFence > firstLineEnd) {
                return text.substring(firstLineEnd + 1, lastFence).trim();
            }
        }
        return text;
    }

    private record Candidate(String title, String url, String canonicalUrl, String domain,
                             int authorityLevel, Double relevance, LocalDate publishedAt,
                             String content, double score) {
    }
}
