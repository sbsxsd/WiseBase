package com.wisebase.admin.service;

import com.wisebase.admin.dto.DailyAggRow;
import com.wisebase.admin.dto.DailyUsageVO;
import com.wisebase.admin.dto.ModelAggRow;
import com.wisebase.admin.dto.ModelUsageVO;
import com.wisebase.admin.dto.TenantAggRow;
import com.wisebase.admin.dto.TenantUsageVO;
import com.wisebase.admin.dto.TokenAggRow;
import com.wisebase.admin.dto.UsageSummaryVO;
import com.wisebase.admin.mapper.UsageMapper;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 用量报表：合并对话（chat_message）与教研（teach_ai_call）两类调用明细。
 *
 * <p>区间为空时默认最近 30 天（含今天）；日期为半开区间 [start, end+1)。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UsageReportService {

    private static final int DEFAULT_DAYS = 30;

    private final UsageMapper usageMapper;

    public UsageSummaryVO summary(LocalDate startDate, LocalDate endDate) {
        LocalDate end = endDate != null ? endDate : LocalDate.now();
        LocalDate start = startDate != null ? startDate : end.minusDays(DEFAULT_DAYS - 1L);
        if (start.isAfter(end)) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "开始日期不能晚于结束日期");
        }
        LocalDateTime startAt = start.atStartOfDay();
        LocalDateTime endExclusive = end.plusDays(1).atStartOfDay();

        TokenAggRow chat = usageMapper.chatSummary(startAt, endExclusive);
        TokenAggRow teach = usageMapper.teachSummary(startAt, endExclusive);

        UsageSummaryVO vo = new UsageSummaryVO();
        vo.setStartDate(start.toString());
        vo.setEndDate(end.toString());
        vo.setChatPromptTokens(nz(chat.getPromptTokens()));
        vo.setChatCompletionTokens(nz(chat.getCompletionTokens()));
        vo.setChatCalls(nz(chat.getCalls()));
        vo.setTeachPromptTokens(nz(teach.getPromptTokens()));
        vo.setTeachCompletionTokens(nz(teach.getCompletionTokens()));
        vo.setTeachCalls(nz(teach.getCalls()));
        vo.setTotalTokens(chat.total() + teach.total());
        vo.setByModel(mergeModels(
                usageMapper.chatByModel(startAt, endExclusive),
                usageMapper.teachByModel(startAt, endExclusive)));
        vo.setByDay(mergeDays(
                usageMapper.chatDaily(startAt, endExclusive),
                usageMapper.teachDaily(startAt, endExclusive)));
        vo.setByTenant(mapTenants(usageMapper.byTenant(startAt, endExclusive)));
        log.info("[管理后台] 用量报表 {}~{}: chatCalls={}, teachCalls={}, totalTokens={}",
                start, end, vo.getChatCalls(), vo.getTeachCalls(), vo.getTotalTokens());
        return vo;
    }

    /** 合并两侧按模型聚合（同一模型累加次数与 token） */
    private List<ModelUsageVO> mergeModels(List<ModelAggRow> chat, List<ModelAggRow> teach) {
        Map<String, ModelUsageVO> merged = new LinkedHashMap<>();
        for (ModelAggRow row : chat) {
            ModelUsageVO vo = merged.computeIfAbsent(row.getModel(), m -> newModel(m));
            vo.setChatCalls(vo.getChatCalls() + nz(row.getCalls()));
            vo.setTokens(vo.getTokens() + nz(row.getTokens()));
        }
        for (ModelAggRow row : teach) {
            ModelUsageVO vo = merged.computeIfAbsent(row.getModel(), this::newModel);
            vo.setTeachCalls(vo.getTeachCalls() + nz(row.getCalls()));
            vo.setTokens(vo.getTokens() + nz(row.getTokens()));
        }
        List<ModelUsageVO> list = new ArrayList<>(merged.values());
        list.sort((a, b) -> Long.compare(b.getTokens(), a.getTokens()));
        return list;
    }

    private ModelUsageVO newModel(String model) {
        ModelUsageVO vo = new ModelUsageVO();
        vo.setModel(model);
        return vo;
    }

    /** 合并两侧按日聚合（按日期升序） */
    private List<DailyUsageVO> mergeDays(List<DailyAggRow> chat, List<DailyAggRow> teach) {
        Map<String, DailyUsageVO> merged = new TreeMap<>();
        for (DailyAggRow row : chat) {
            DailyUsageVO vo = merged.computeIfAbsent(row.getDay(), this::newDay);
            vo.setChatTokens(vo.getChatTokens() + nz(row.getTokens()));
            vo.setCalls(vo.getCalls() + nz(row.getCalls()));
            vo.setTotalTokens(vo.getTotalTokens() + nz(row.getTokens()));
        }
        for (DailyAggRow row : teach) {
            DailyUsageVO vo = merged.computeIfAbsent(row.getDay(), this::newDay);
            vo.setTeachTokens(vo.getTeachTokens() + nz(row.getTokens()));
            vo.setCalls(vo.getCalls() + nz(row.getCalls()));
            vo.setTotalTokens(vo.getTotalTokens() + nz(row.getTokens()));
        }
        return new ArrayList<>(merged.values());
    }

    private DailyUsageVO newDay(String day) {
        DailyUsageVO vo = new DailyUsageVO();
        vo.setDate(day);
        return vo;
    }

    private List<TenantUsageVO> mapTenants(List<TenantAggRow> rows) {
        List<TenantUsageVO> list = new ArrayList<>(rows.size());
        for (TenantAggRow row : rows) {
            TenantUsageVO vo = new TenantUsageVO();
            vo.setTenantId(row.getTenantId());
            vo.setTenantName(row.getTenantName());
            vo.setQuotaToken(row.getQuotaToken());
            vo.setUsedToken(row.getUsedToken());
            vo.setTeachTokens(nz(row.getTeachPromptTokens()) + nz(row.getTeachCompletionTokens()));
            vo.setTeachCalls(nz(row.getTeachCalls()));
            list.add(vo);
        }
        return list;
    }

    private static long nz(Long v) {
        return v == null ? 0L : v;
    }
}
