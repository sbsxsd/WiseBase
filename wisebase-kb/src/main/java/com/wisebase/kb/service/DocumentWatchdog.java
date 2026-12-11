package com.wisebase.kb.service;

import com.wisebase.common.lock.RedisLock;
import com.wisebase.kb.entity.KbDocument;
import com.wisebase.kb.mapper.KbDocumentMapper;
import com.wisebase.kb.mq.DocMessageSender;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 非终态文档看门狗（W8 收尾 #27）。
 *
 * <p>兜底场景：消息在「入队后消费者崩溃未 ACK 且 Broker 未重投」等边界丢失，
 * 或重试/死信投递与原消息 ACK 双重失败时，文档会永久停留在 PARSING/SLICING/EMBEDDING/INDEXING，
 * 前端无限轮询。三端对账任务只比对索引数据、不检查文档状态，故需本任务补齐。
 *
 * <p>策略：扫描 update_time 超阈值（默认 10 分钟）的非终态文档，
 * retry_count 未超上限（复用 MQ 的 maxRetry）则重置为 UPLOADED 并重投解析消息；
 * 超上限则落 FAILED，等待人工重试（避免反复重投无效任务）。
 *
 * <p>多副本（--scale kb=2）：抢 Redis 分布式锁后再扫描，抢不到直接跳过本轮，
 * 避免 N 个实例同时全表扫描并争抢同一批行。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentWatchdog {

    private final KbDocumentMapper documentMapper;
    private final DocMessageSender docMessageSender;
    private final RedisLock redisLock;

    /** 分布式锁：同一轮巡检只允许一个实例执行 */
    private static final String LOCK_KEY = "wisebase:lock:kb:watchdog";

    /** 略小于 5 分钟调度周期：本轮异常未释放时，下一轮开始前锁已自动过期 */
    private static final Duration LOCK_TTL = Duration.ofMinutes(4);

    /** 定时巡检开关（@Scheduled 无法用条件注解，方法内判断） */
    @Value("${wisebase.watchdog.enabled:true}")
    private boolean enabled;

    /** 判定为「卡死」的静默时长（分钟）：正常处理远小于此值 */
    @Value("${wisebase.watchdog.stale-minutes:10}")
    private long staleMinutes;

    /** 单轮最多处理的文档数，避免一次性重投过多任务打爆队列 */
    @Value("${wisebase.watchdog.batch-size:50}")
    private int batchSize;

    /** 每 5 分钟巡检一次（wisebase.watchdog.cron 可调） */
    @Scheduled(cron = "${wisebase.watchdog.cron:0 */5 * * * ?}")
    public void scan() {
        if (!enabled) {
            return;
        }
        String lockToken = redisLock.tryLock(LOCK_KEY, LOCK_TTL);
        if (lockToken == null) {
            log.debug("[看门狗] 其他实例正在巡检，本轮跳过");
            return;
        }
        try {
            LocalDateTime before = LocalDateTime.now().minusMinutes(staleMinutes);
            List<KbDocument> stale = documentMapper.selectStaleUnfinished(before, batchSize);
            if (stale.isEmpty()) {
                return;
            }
            int redelivered = 0, failed = 0;
            for (KbDocument doc : stale) {
                if (doc.getRetryCount() != null && doc.getRetryCount() >= docMessageSender.maxRetry()) {
                    documentMapper.markFailed(doc.getId(),
                            "看门狗：文档长时间停留非终态且重试次数已达上限，请手动重试");
                    failed++;
                    continue;
                }
                if (documentMapper.resetForWatchdog(doc.getId()) == 0) {
                    continue; // 期间已被推进为终态，跳过
                }
                try {
                    docMessageSender.sendParse(doc.getId());
                    redelivered++;
                } catch (Exception e) {
                    log.error("[看门狗] 重投失败 docId={}", doc.getId(), e);
                    documentMapper.markFailedIfUnfinished(doc.getId(), "看门狗重投失败：" + e.getMessage());
                }
            }
            log.warn("[看门狗] 发现非终态卡死文档 {} 个：重投 {}，落 FAILED {}", stale.size(), redelivered, failed);
        } catch (Exception e) {
            // 定时任务异常不外抛，避免中断后续调度
            log.error("[看门狗] 巡检失败", e);
        } finally {
            redisLock.unlock(LOCK_KEY, lockToken);
        }
    }
}
