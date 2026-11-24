package com.wisebase.teach.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wisebase.teach.entity.TeachJob;

/**
 * 教学生成任务 Mapper。
 *
 * <p>任务状态推进（QUEUED/RUNNING → DONE/PARTIAL/FAILED/CANCELED）统一在
 * TeachJobService 中用 CAS 条件更新实现，避免并发消费导致状态回退。
 */
public interface TeachJobMapper extends BaseMapper<TeachJob> {
}
