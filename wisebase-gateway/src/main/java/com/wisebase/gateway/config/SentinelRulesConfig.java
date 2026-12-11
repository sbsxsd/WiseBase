package com.wisebase.gateway.config;

import com.alibaba.csp.sentinel.adapter.gateway.common.SentinelGatewayConstants;
import com.alibaba.csp.sentinel.adapter.gateway.common.rule.GatewayFlowRule;
import com.alibaba.csp.sentinel.adapter.gateway.common.rule.GatewayParamFlowItem;
import com.alibaba.csp.sentinel.adapter.gateway.common.rule.GatewayRuleManager;
import com.alibaba.csp.sentinel.slots.block.RuleConstant;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRule;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRuleManager;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Sentinel 网关防护规则（W9 网关加固）：随启动注册默认规则，重启不丢。
 *
 * <p>资源粒度用「路由 ID」（RESOURCE_MODE_ROUTE_ID）而非路径前缀——
 * 与 application.yml 里的 routes id 一一对应，dashboard 上可按服务查看/调参。
 *
 * <p>规则分两层：
 * <ul>
 *   <li>网关流控（GatewayFlowRule）：路由级按客户端 IP 的参数限流（认证类路由收紧），
 *       直接挡掉未登录刷接口的攻击面；</li>
 *   <li>熔断降级（DegradeRule）：挂在网关统一入口资源上，下游慢调用/异常比例超阈值即熔断，
 *       避免一个下游挂死拖垮整条入口链路。</li>
 * </ul>
 *
 * <p>Sentinel 的规则是内存态：dashboard 改的参数重启即丢，代码注册的默认规则是保底；
 * 后续如需持久化可接 Nacos 数据源（sentinel-datasource-nacos），当前规模先不引入。
 */
@Slf4j
@Configuration
public class SentinelRulesConfig {

    /**
     * 认证类路由按 IP 限流（免鉴权接口，防刷注册/登录）。
     * 可配置：压测时通过 GATEWAY_AUTH_IP_QPS 抬高，验证限流行为而不被护栏挡住。
     */
    @Value("${wisebase.gateway.flow.auth-ip-qps:10}")
    private int authIpQps;

    /**
     * 业务路由按 IP 限流（登录态请求的主体流量，IP 维度兜底防单点刷爆）。
     * 可配置：压测/大促前按实测容量调整，避免改代码重新发版。
     */
    @Value("${wisebase.gateway.flow.biz-ip-qps:50}")
    private int bizIpQps;

    /** 熔断统计窗口与熔断时长 */
    private static final int DEGRADE_STAT_INTERVAL_MS = 10_000;
    private static final int DEGRADE_TIME_WINDOW_SEC = 10;

    /** 慢调用阈值（毫秒）：超过视为慢调用（对齐下游检索/LLM 调用的超时量级） */
    private static final double SLOW_CALL_RT_MS = 3000;

    @PostConstruct
    public void initGatewayRules() {
        loadGatewayFlowRules();
        loadDegradeRules();
        log.info("[Sentinel] 网关防护规则已注册：路由流控 {} 条，熔断规则 {} 条",
                GatewayRuleManager.getRules().size(), DegradeRuleManager.getRules().size());
    }

    /** 路由级流控：每个路由一条「按客户端 IP 限流」规则（免鉴权的 auth 收紧到 10 QPS/IP） */
    private void loadGatewayFlowRules() {
        Set<GatewayFlowRule> rules = new HashSet<>();

        rules.add(ipRule("auth", authIpQps));
        rules.add(ipRule("kb", bizIpQps));
        rules.add(ipRule("chat", bizIpQps));
        rules.add(ipRule("agent", bizIpQps));
        rules.add(ipRule("teach", bizIpQps));
        rules.add(ipRule("admin", bizIpQps));

        GatewayRuleManager.loadRules(rules);
    }

    /** 按客户端 IP 限流的网关流控规则（PARAM_PARSE_STRATEGY_CLIENT_IP） */
    private GatewayFlowRule ipRule(String routeId, int qpsPerIp) {
        GatewayFlowRule rule = new GatewayFlowRule(routeId);
        // RESOURCE_MODE_ROUTE_ID：资源即路由 id，与 application.yml routes 对应
        rule.setResourceMode(SentinelGatewayConstants.RESOURCE_MODE_ROUTE_ID);
        rule.setGrade(RuleConstant.FLOW_GRADE_QPS);
        rule.setCount(qpsPerIp);
        rule.setIntervalSec(1);
        // 参数维度的细粒度限流：按客户端 IP 切分总闸
        GatewayParamFlowItem item = new GatewayParamFlowItem();
        item.setParseStrategy(SentinelGatewayConstants.PARAM_PARSE_STRATEGY_CLIENT_IP);
        rule.setParamItem(item);
        return rule;
    }

    /**
     * 熔断规则：慢调用比例 + 异常比例双策略，挂网关统一入口资源。
     *
     * <p>统计窗口内请求数达到 minRequestAmount 才判定，避免低峰期偶发错误误熔断；
     * 熔断 10s 后半开探测，恢复则放行。
     */
    private void loadDegradeRules() {
        List<DegradeRule> rules = new ArrayList<>();

        // 慢调用熔断：请求数 >= 20 且慢调用比例 >= 50% 时熔断 10s（下游挂死保护）
        DegradeRule slowCall = new DegradeRule(SentinelGatewayConstants.GATEWAY_CONTEXT_DEFAULT);
        slowCall.setGrade(RuleConstant.DEGRADE_GRADE_RT);
        slowCall.setCount(SLOW_CALL_RT_MS);
        slowCall.setSlowRatioThreshold(0.5);
        slowCall.setMinRequestAmount(20);
        slowCall.setStatIntervalMs(DEGRADE_STAT_INTERVAL_MS);
        slowCall.setTimeWindow(DEGRADE_TIME_WINDOW_SEC);
        rules.add(slowCall);

        // 异常比例熔断：请求数 >= 20 且异常比例 >= 50% 时熔断 10s（下游持续报错保护）
        DegradeRule exceptionRatio = new DegradeRule(SentinelGatewayConstants.GATEWAY_CONTEXT_DEFAULT);
        exceptionRatio.setGrade(RuleConstant.DEGRADE_GRADE_EXCEPTION_RATIO);
        exceptionRatio.setCount(0.5);
        exceptionRatio.setMinRequestAmount(20);
        exceptionRatio.setStatIntervalMs(DEGRADE_STAT_INTERVAL_MS);
        exceptionRatio.setTimeWindow(DEGRADE_TIME_WINDOW_SEC);
        rules.add(exceptionRatio);

        DegradeRuleManager.loadRules(rules);
    }
}
