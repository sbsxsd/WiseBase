package com.wisebase.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * WiseBase API 网关（P1 微服务化）：统一入口 8080。
 *
 * <p>职责边界：
 * <ul>
 *   <li>只做路由与转发（lb://服务名 → Nacos 实例负载均衡），不做鉴权——
 *       JWT 校验在各业务服务内完成（共用同一 secret），避免两处逻辑漂移</li>
 *   <li>内网接口（/api/internal/**）不配置路由，天然无法从网关触达</li>
 * </ul>
 */
@SpringBootApplication
public class GatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }
}
