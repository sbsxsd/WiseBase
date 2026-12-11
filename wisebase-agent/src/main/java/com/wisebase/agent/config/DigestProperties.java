package com.wisebase.agent.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 每日简报配置（wisebase.digest.*）。
 *
 * <p>默认关闭：定时任务会访问外部 RSS 源并调用大模型，只有显式配置了
 * {@code wisebase.digest.enabled=true} 且提供了 feeds 才会在每天 cron 时间执行；
 * 手动触发接口（ADMIN）不受 enabled 限制，便于上线后先手工验证。
 */
@Data
@Component
@ConfigurationProperties(prefix = "wisebase.digest")
public class DigestProperties {

    /** 是否启用定时生成 */
    private boolean enabled = false;

    /** 每日生成时间，默认 8:00 */
    private String cron = "0 0 8 * * ?";

    /** RSS 2.0 / Atom 源地址列表 */
    private List<String> feeds = new ArrayList<>();

    /** 单次参与生成的素材上限（按发布时间倒序截断） */
    private int maxItems = 20;

    /** 运营简报的租户/用户：素材入研究库与 Token 计量都用这两个身份 */
    private long tenantId = 1L;
    private long userId = 1L;

    /** 单条素材送入 Prompt 的最大字符数，避免 prompt 过长 */
    private int maxSummaryChars = 500;

    /** 拉取 RSS 的连接/读取超时 */
    private int connectTimeoutMs = 3000;
    private int readTimeoutMs = 8000;

    /** kb 内部接口令牌（与 kb 服务 wisebase.internal.token 一致） */
    private String internalToken = "";
}
