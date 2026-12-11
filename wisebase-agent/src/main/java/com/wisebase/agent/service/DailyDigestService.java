package com.wisebase.agent.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wisebase.agent.client.DigestFeedClient;
import com.wisebase.agent.client.DigestFeedClient.FeedItem;
import com.wisebase.agent.client.KbInternalDigestClient;
import com.wisebase.agent.config.DigestProperties;
import com.wisebase.agent.dto.DigestVO;
import com.wisebase.agent.entity.DailyDigest;
import com.wisebase.agent.mapper.DailyDigestMapper;
import com.wisebase.agent.mapper.TenantQuotaMapper;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.lock.RedisLock;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.common.util.TokenEstimator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 每日 AI 简报：RSS/Atom 采集 → 素材入研究库 → LLM 生成 → 落 daily_digest。
 *
 * <p>与 teach P1-B 的素材沉淀复用同一套内部接口（研究库 + 按 URL 幂等入库），
 * 区别是这里没有用户请求，身份来自配置（剔除跨租户越权面），并由定时任务驱动。
 *
 * <p>可靠性与成本控制：
 * <ul>
 *   <li>Redis 分布式锁：多实例部署时同一天只有一台机器执行；Redis 故障时锁降级为空串，仍可执行；</li>
 *   <li>幂等：同一天已有简报时默认直接返回，force=true 才覆盖；</li>
 *   <li>Token 计量：生成前按输入预估原子预留，结束后按真实 usage 校准（与 agent 问答一致）；</li>
 *   <li>降级：单个源失败跳过，入库失败只影响素材沉淀，不阻断简报正文。</li>
 * </ul>
 */
@Slf4j
@Service
public class DailyDigestService {

    private static final String LOCK_PREFIX = "wisebase:digest:run:";
    private static final Duration LOCK_TTL = Duration.ofMinutes(20);

    private static final String SYSTEM_PROMPT = """
            你是 WiseBase 的资讯编辑，负责把当天采集的多条素材整理成一份中文简报。
            要求：
            1. 只使用给定素材，不得编造事实或补充素材之外的信息；
            2. 用 Markdown 输出，结构固定为三个二级标题：## 今日要闻、## 要点提炼、## 值得关注；
            3. 今日要闻按重要度排序，每条一句话概括并在末尾附来源链接；
            4. 要点提炼给出 3-5 条跨素材的共性结论；
            5. 值得关注给出 1-3 条后续值得跟进的方向并说明理由；
            6. 全文控制在 800 字以内，语言简洁、避免空话。
            """;

    private final DigestProperties properties;
    private final DigestFeedClient feedClient;
    private final KbInternalDigestClient kbClient;
    private final DailyDigestMapper digestMapper;
    private final ChatClient chatClient;
    private final RedisLock redisLock;
    private final TenantQuotaMapper tenantQuotaMapper;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DailyDigestService(DigestProperties properties,
                              DigestFeedClient feedClient,
                              KbInternalDigestClient kbClient,
                              DailyDigestMapper digestMapper,
                              ChatClient chatClient,
                              RedisLock redisLock,
                              TenantQuotaMapper tenantQuotaMapper) {
        this.properties = properties;
        this.feedClient = feedClient;
        this.kbClient = kbClient;
        this.digestMapper = digestMapper;
        this.chatClient = chatClient;
        this.redisLock = redisLock;
        this.tenantQuotaMapper = tenantQuotaMapper;
    }

    /** 定时生成：失败只记日志，不抛（避免调度线程被异常打断） */
    @Scheduled(cron = "${wisebase.digest.cron:0 0 8 * * ?}")
    public void scheduledRun() {
        if (!properties.isEnabled()) {
            log.debug("[简报] 定时任务未启用，跳过");
            return;
        }
        try {
            DigestVO vo = generate(LocalDate.now(), false);
            log.info("[简报] 定时生成完成 date={}, digestId={}", vo.digestDate(), vo.id());
        } catch (Exception e) {
            log.error("[简报] 定时生成失败: {}", e.getMessage(), e);
        }
    }

    /** 手动触发（ADMIN）：已有当天简报且 force=false 时直接返回 */
    public DigestVO runNow(LocalDate date, boolean force) {
        return generate(date == null ? LocalDate.now() : date, force);
    }

    /** 当前租户最新一份简报（没有则返回 null） */
    public DigestVO latest(Long tenantId) {
        DailyDigest digest = digestMapper.selectOne(Wrappers.<DailyDigest>lambdaQuery()
                .eq(DailyDigest::getTenantId, tenantId)
                .orderByDesc(DailyDigest::getDigestDate)
                .last("LIMIT 1"));
        return digest == null ? null : toVO(digest);
    }

    /** 指定日期简报（没有则返回 null） */
    public DigestVO byDate(Long tenantId, LocalDate date) {
        DailyDigest digest = digestMapper.selectOne(Wrappers.<DailyDigest>lambdaQuery()
                .eq(DailyDigest::getTenantId, tenantId)
                .eq(DailyDigest::getDigestDate, date)
                .last("LIMIT 1"));
        return digest == null ? null : toVO(digest);
    }

    private DigestVO generate(LocalDate date, boolean force) {
        long tenantId = properties.getTenantId();
        long userId = properties.getUserId();

        String lockKey = LOCK_PREFIX + date;
        String lockToken = redisLock.tryLock(lockKey, LOCK_TTL);
        if (lockToken == null) {
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "简报生成任务正在执行，请稍后重试");
        }
        try {
            Long kbId = kbClient.ensureResearchKb(tenantId, userId);
            if (kbId == null) {
                throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "研究素材库不可用，无法生成简报");
            }

            DailyDigest existing = digestMapper.selectOne(Wrappers.<DailyDigest>lambdaQuery()
                    .eq(DailyDigest::getKbId, kbId)
                    .eq(DailyDigest::getDigestDate, date)
                    .last("LIMIT 1"));
            if (existing != null && !force) {
                log.info("[简报] 当天已生成，直接返回 digestId={}, date={}", existing.getId(), date);
                return toVO(existing);
            }

            List<FeedItem> items = collect();
            if (items.isEmpty()) {
                throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "未采集到任何素材，请检查 RSS 源配置");
            }

            int ingested = 0;
            for (FeedItem item : items) {
                if (kbClient.ingest(tenantId, userId, kbId, item.title(), item.link(), material(item)) != null) {
                    ingested++;
                }
            }

            String content = generateContent(date, items);
            List<String> sources = items.stream().map(FeedItem::link).distinct().toList();
            DailyDigest saved = save(existing, tenantId, kbId, date, sources, content);
            log.info("[简报] 生成完成 date={}, 素材{}条, 入库{}条, 简报{}字",
                    date, items.size(), ingested, content.length());
            return toVO(saved);
        } finally {
            redisLock.unlock(lockKey, lockToken);
        }
    }

    /** 逐个源采集，去重后按发布时间倒序截断 */
    private List<FeedItem> collect() {
        List<FeedItem> all = new ArrayList<>();
        for (String feed : properties.getFeeds()) {
            if (StringUtils.hasText(feed)) {
                all.addAll(feedClient.fetch(feed.trim()));
            }
        }
        Set<String> seen = new LinkedHashSet<>();
        List<FeedItem> unique = new ArrayList<>();
        for (FeedItem item : all) {
            if (seen.add(item.link())) {
                unique.add(item);
            }
        }
        unique.sort(Comparator.comparing(
                (FeedItem item) -> item.publishedAt() == null ? Instant.EPOCH : item.publishedAt())
                .reversed());
        int limit = Math.max(1, properties.getMaxItems());
        return unique.size() <= limit ? unique : new ArrayList<>(unique.subList(0, limit));
    }

    /**
     * 生成简报正文：一次同步 LLM 调用，Token 先预留后按 usage 校准。
     * package-private 以便单元测试（无外部依赖的 prompt 组装可在测试中单独验证）。
     */
    String generateContent(LocalDate date, List<FeedItem> items) {
        String prompt = buildUserPrompt(date, items);
        long tenantId = properties.getTenantId();
        long reserved = reserveTokenQuota(tenantId, TokenEstimator.estimate(prompt));

        ChatResponse response = chatClient.prompt()
                .system(SYSTEM_PROMPT)
                .user(prompt)
                .call()
                .chatResponse();
        String content = response == null || response.getResult() == null
                || response.getResult().getOutput() == null
                ? null : response.getResult().getOutput().getText();
        if (content == null || content.isBlank()) {
            throw new BusinessException(ErrorCode.LLM_CALL_FAILED, "简报生成返回空内容");
        }
        adjustUsedToken(tenantId, realUsageTotal(response, reserved + TokenEstimator.estimate(content)) - reserved);
        return content.trim();
    }

    /** 素材清单 → Prompt；素材数受 maxItems 限制，单条摘要受 maxSummaryChars 限制 */
    String buildUserPrompt(LocalDate date, List<FeedItem> items) {
        StringBuilder sb = new StringBuilder();
        sb.append("日期：").append(date).append('\n');
        sb.append("素材（共 ").append(items.size()).append(" 条）：\n");
        for (int i = 0; i < items.size(); i++) {
            FeedItem item = items.get(i);
            sb.append('\n').append('[').append(i + 1).append("] ").append(item.title()).append('\n');
            sb.append("来源：").append(item.link()).append('\n');
            if (StringUtils.hasText(item.summary())) {
                sb.append("摘要：").append(item.summary()).append('\n');
            }
        }
        return sb.toString();
    }

    /** 入库正文：标题 + 来源 + 摘要（RSS 摘要即素材正文，正文过长由 kb 侧切片） */
    private String material(FeedItem item) {
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(item.title()).append("\n\n");
        sb.append("来源：").append(item.link()).append("\n\n");
        if (StringUtils.hasText(item.summary())) {
            sb.append(item.summary());
        }
        return sb.toString();
    }

    private DailyDigest save(DailyDigest existing, long tenantId, Long kbId, LocalDate date,
                             List<String> sources, String content) {
        String sourceUrls = toJson(sources);
        if (existing == null) {
            DailyDigest digest = new DailyDigest();
            digest.setTenantId(tenantId);
            digest.setKbId(kbId);
            digest.setDigestDate(date);
            digest.setSourceUrls(sourceUrls);
            digest.setContent(content);
            digestMapper.insert(digest);
            return digest;
        }
        existing.setSourceUrls(sourceUrls);
        existing.setContent(content);
        digestMapper.updateById(existing);
        return existing;
    }

    private DigestVO toVO(DailyDigest digest) {
        return new DigestVO(digest.getId(), digest.getDigestDate(), digest.getKbId(),
                digest.getContent(), fromJson(digest.getSourceUrls()), digest.getCreateTime());
    }

    private String toJson(List<String> values) {
        try {
            return objectMapper.writeValueAsString(values);
        } catch (Exception e) {
            return "[]";
        }
    }

    private List<String> fromJson(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    /** 生成前按输入预留 Token，配额不足直接拒绝（与 agent 问答一致的原子预留） */
    private long reserveTokenQuota(long tenantId, long estimatedTokens) {
        Long quota = tenantQuotaMapper.selectTokenQuota(tenantId);
        if (quota == null) {
            return 0;
        }
        if (tenantQuotaMapper.tryReserveToken(tenantId, estimatedTokens) == 0) {
            throw new BusinessException(ErrorCode.TOKEN_QUOTA_EXCEEDED);
        }
        return estimatedTokens;
    }

    private void adjustUsedToken(long tenantId, long delta) {
        if (delta == 0) {
            return;
        }
        try {
            tenantQuotaMapper.adjustUsedToken(tenantId, delta);
        } catch (Exception e) {
            log.warn("[简报] Token 计量校准失败 tenantId={}, delta={}: {}", tenantId, delta, e.getMessage());
        }
    }

    /** 真实 usage 总量；上游未返回时回退估算值 */
    private long realUsageTotal(ChatResponse response, long fallback) {
        try {
            Usage usage = response == null || response.getMetadata() == null
                    ? null : response.getMetadata().getUsage();
            if (usage == null || usage.getPromptTokens() == null || usage.getCompletionTokens() == null) {
                return fallback;
            }
            long total = usage.getPromptTokens() + usage.getCompletionTokens();
            return total > 0 ? total : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }
}
