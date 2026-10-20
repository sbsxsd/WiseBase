package com.wisebase.kb.slice;

import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.kb.enums.SliceStrategyType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 切片策略工厂：按知识库配置选择策略。
 *
 * <p>Spring 启动时把容器内所有 {@link SliceStrategy} 注册进 Map，
 * 新增策略只需实现接口并加 {@code @Component}，无需改动此处。
 */
@Slf4j
@Component
public class SliceStrategyFactory {

    private final Map<SliceStrategyType, SliceStrategy> strategies = new EnumMap<>(SliceStrategyType.class);

    public SliceStrategyFactory(List<SliceStrategy> strategyList) {
        for (SliceStrategy strategy : strategyList) {
            strategies.put(strategy.type(), strategy);
        }
        log.info("[WiseBase] 已注册切片策略: {}", strategies.keySet());
    }

    /**
     * 获取策略；SEMANTIC 等未实现策略会给出明确提示，而不是静默降级。
     */
    public SliceStrategy get(SliceStrategyType type) {
        SliceStrategyType target = type == null ? SliceStrategyType.RECURSIVE : type;
        SliceStrategy strategy = strategies.get(target);
        if (strategy == null) {
            throw new BusinessException(ErrorCode.DOC_SLICE_FAILED, "暂不支持的切片策略：" + target.getValue());
        }
        return strategy;
    }
}
