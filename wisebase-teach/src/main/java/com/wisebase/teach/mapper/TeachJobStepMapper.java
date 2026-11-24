package com.wisebase.teach.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wisebase.teach.entity.TeachJobStep;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 教学任务步骤 Mapper。
 *
 * <p>步骤状态推进使用 CAS 条件更新（PENDING/RUNNING → DONE/FAILED），
 * 取消与重试通过条件批量恢复，避免晚到的消费者覆盖终态。
 */
public interface TeachJobStepMapper extends BaseMapper<TeachJobStep> {

    /** 取消任务联动：把未完成步骤全部置为 SKIPPED，晚到的完成无法写回 */
    @Update("UPDATE teach_job_step SET status = 'SKIPPED', error = #{reason}, finished_at = NOW() "
            + "WHERE job_id = #{jobId} AND status IN ('PENDING','RUNNING')")
    int skipActiveSteps(@Param("jobId") Long jobId, @Param("reason") String reason);

    /** 重试：把非 DONE 步骤恢复为待执行 */
    @Update("UPDATE teach_job_step SET status = 'PENDING', error = NULL, finished_at = NULL "
            + "WHERE id = #{stepId} AND status <> 'DONE'")
    int resetForRetry(@Param("stepId") Long stepId);
}
