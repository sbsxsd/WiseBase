package com.wisebase.agent.tool;

/**
 * 工具执行事件通知器：工具方法在 START/END 两个时机回调，由 AgentChatService
 * 转成 SSE {@code tool} 事件推送给前端，实现 ReAct 过程可视化（调了什么工具、
 * 传了什么参数、返回了什么结果）。
 *
 * <p>设计取舍：Spring AI 的工具执行发生在框架内部（Reactor 线程），中间过程
 * 对订阅方不可见。与其装饰 ToolCallingManager 侵入框架，不如让工具自身持有
 * 通知器——工具是每请求实例，天然携带当次的 emitter 引用，零反射零代理。
 */
@FunctionalInterface
public interface ToolNotifier {

    /**
     * @param started     true=工具开始执行，false=执行结束（含失败）
     * @param toolName    工具名，如 kb_search
     * @param summary     开始时为参数摘要，结束时为结果摘要
     */
    void onEvent(boolean started, String toolName, String summary);
}
