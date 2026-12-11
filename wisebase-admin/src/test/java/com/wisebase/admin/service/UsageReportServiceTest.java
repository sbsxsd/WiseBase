package com.wisebase.admin.service;

import com.wisebase.admin.dto.DailyAggRow;
import com.wisebase.admin.dto.ModelAggRow;
import com.wisebase.admin.dto.TenantAggRow;
import com.wisebase.admin.dto.TokenAggRow;
import com.wisebase.admin.dto.UsageSummaryVO;
import com.wisebase.admin.mapper.UsageMapper;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 用量报表：chat 与 teach 两源合并、按模型/按日聚合、总量口径与默认区间。
 */
@ExtendWith(MockitoExtension.class)
class UsageReportServiceTest {

    @Mock
    private UsageMapper usageMapper;

    private UsageReportService service;

    @BeforeEach
    void setUp() {
        service = new UsageReportService(usageMapper);
    }

    private TokenAggRow agg(long prompt, long completion, long calls) {
        TokenAggRow row = new TokenAggRow();
        row.setPromptTokens(prompt);
        row.setCompletionTokens(completion);
        row.setCalls(calls);
        return row;
    }

    private ModelAggRow model(String name, long calls, long tokens) {
        ModelAggRow row = new ModelAggRow();
        row.setModel(name);
        row.setCalls(calls);
        row.setTokens(tokens);
        return row;
    }

    private DailyAggRow day(String date, long calls, long tokens) {
        DailyAggRow row = new DailyAggRow();
        row.setDay(date);
        row.setCalls(calls);
        row.setTokens(tokens);
        return row;
    }

    @Test
    void summaryMergesBothSourcesAndTotals() {
        when(usageMapper.chatSummary(any(), any())).thenReturn(agg(100, 50, 3));
        when(usageMapper.teachSummary(any(), any())).thenReturn(agg(200, 80, 2));
        when(usageMapper.chatByModel(any(), any())).thenReturn(List.of(model("deepseek", 3, 150)));
        when(usageMapper.teachByModel(any(), any())).thenReturn(List.of(model("deepseek", 2, 280)));
        when(usageMapper.chatDaily(any(), any())).thenReturn(List.of(day("2026-12-01", 3, 150)));
        when(usageMapper.teachDaily(any(), any())).thenReturn(List.of(day("2026-12-01", 2, 280)));
        when(usageMapper.byTenant(any(), any())).thenReturn(List.of());

        UsageSummaryVO vo = service.summary(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 7));

        assertEquals(100, vo.getChatPromptTokens());
        assertEquals(50, vo.getChatCompletionTokens());
        assertEquals(3, vo.getChatCalls());
        assertEquals(200, vo.getTeachPromptTokens());
        assertEquals(80, vo.getTeachCompletionTokens());
        assertEquals(2, vo.getTeachCalls());
        // 总量 = (100+50) + (200+80)
        assertEquals(430, vo.getTotalTokens());

        // 同一模型两源合并：次数相加、token 相加
        assertEquals(1, vo.getByModel().size());
        assertEquals(5, vo.getByModel().get(0).getChatCalls() + vo.getByModel().get(0).getTeachCalls());
        assertEquals(430, vo.getByModel().get(0).getTokens());

        // 同一日期两源合并
        assertEquals(1, vo.getByDay().size());
        assertEquals(430, vo.getByDay().get(0).getTotalTokens());
        assertEquals(150, vo.getByDay().get(0).getChatTokens());
        assertEquals(280, vo.getByDay().get(0).getTeachTokens());
        assertEquals(5, vo.getByDay().get(0).getCalls());
    }

    @Test
    void nullRowsTreatedAsZero() {
        // 聚合查询无数据时返回全 0 行（SUM/COUNT 恒有结果），字段为 null 按 0 处理
        when(usageMapper.chatSummary(any(), any())).thenReturn(new TokenAggRow());
        when(usageMapper.teachSummary(any(), any())).thenReturn(new TokenAggRow());
        when(usageMapper.chatByModel(any(), any())).thenReturn(List.of());
        when(usageMapper.teachByModel(any(), any())).thenReturn(List.of());
        when(usageMapper.chatDaily(any(), any())).thenReturn(List.of());
        when(usageMapper.teachDaily(any(), any())).thenReturn(List.of());
        when(usageMapper.byTenant(any(), any())).thenReturn(List.of());

        UsageSummaryVO vo = service.summary(null, null);

        assertEquals(0, vo.getTotalTokens());
        // 缺省区间为最近 30 天（含今天）
        LocalDate end = LocalDate.now();
        assertEquals(end.toString(), vo.getEndDate());
        assertEquals(end.minusDays(29).toString(), vo.getStartDate());
    }

    @Test
    void tenantRowsMappedWithTeachTotals() {
        when(usageMapper.chatSummary(any(), any())).thenReturn(new TokenAggRow());
        when(usageMapper.teachSummary(any(), any())).thenReturn(new TokenAggRow());
        when(usageMapper.chatByModel(any(), any())).thenReturn(List.of());
        when(usageMapper.teachByModel(any(), any())).thenReturn(List.of());
        when(usageMapper.chatDaily(any(), any())).thenReturn(List.of());
        when(usageMapper.teachDaily(any(), any())).thenReturn(List.of());

        TenantAggRow row = new TenantAggRow();
        row.setTenantId(1L);
        row.setTenantName("默认租户");
        row.setQuotaToken(1_000_000L);
        row.setUsedToken(123L);
        row.setTeachPromptTokens(10L);
        row.setTeachCompletionTokens(5L);
        row.setTeachCalls(2L);
        when(usageMapper.byTenant(any(), any())).thenReturn(List.of(row));

        UsageSummaryVO vo = service.summary(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 7));

        assertEquals(1, vo.getByTenant().size());
        assertEquals(1L, vo.getByTenant().get(0).getTenantId());
        assertEquals(15L, vo.getByTenant().get(0).getTeachTokens());
        assertEquals(2L, vo.getByTenant().get(0).getTeachCalls());
        assertEquals(123L, vo.getByTenant().get(0).getUsedToken());
    }

    @Test
    void reversedRangeRejected() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> service.summary(LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 1)));
        assertEquals(ErrorCode.PARAM_ERROR.getCode(), e.getCode());
    }
}
