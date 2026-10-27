package com.wisebase.agent.tool;

import org.springframework.ai.tool.annotation.Tool;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.Locale;

/**
 * date_time 工具：返回当前日期时间。
 *
 * <p>最简工具，用于演示模型自主决策——用户问"现在几点"时模型会主动调用，
 * 而非凭训练数据猜测。每请求实例（持有当次通知器），无状态方法。
 */
public class DateTimeTool {

    private static final DateTimeFormatter FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final ToolNotifier notifier;

    public DateTimeTool(ToolNotifier notifier) {
        this.notifier = notifier;
    }

    @Tool(description = "获取当前的日期、星期与时间（东八区）。当用户询问现在的时间/日期/星期，"
            + "或后续任务需要知道当前时间时调用")
    public String currentTime() {
        notifier.onEvent(true, "date_time", "查询当前时间");
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Shanghai"));
        String week = now.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.CHINA);
        String result = now.format(FORMATTER) + "，" + week;
        notifier.onEvent(false, "date_time", result);
        return result;
    }
}
