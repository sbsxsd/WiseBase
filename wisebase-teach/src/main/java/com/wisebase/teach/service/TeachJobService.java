package com.wisebase.teach.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.wisebase.common.context.UserContext;
import com.wisebase.teach.dto.JobStepVO;
import com.wisebase.teach.dto.JobVO;
import com.wisebase.teach.entity.TeachJob;
import com.wisebase.teach.entity.TeachJobStep;
import com.wisebase.teach.entity.TeachLesson;
import com.wisebase.teach.enums.JobStatus;
import com.wisebase.teach.enums.StepStatus;
import com.wisebase.teach.mapper.TeachJobMapper;
import com.wisebase.teach.mapper.TeachJobStepMapper;
import com.wisebase.teach.mapper.TeachLessonMapper;
import com.wisebase.teach.mapper.TeachLessonSectionMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 教学生成任务服务：任务创建、状态推进（CAS）、步骤管理、取消与重试。
 *
 * <p>任务状态机：QUEUED → RUNNING → DONE/PARTIAL/FAILED/CANCELED。
 * 状态推进全部使用 CAS 条件更新：取消后不可写回 RUNNING，终态不可被覆盖，
 * 重试必须显式重置后才能重新抢占。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TeachJobService {

    private final TeachJobMapper jobMapper;
    private final TeachJobStepMapper stepMapper;
    private final TeachLessonMapper lessonMapper;
    private final TeachLessonSectionMapper sectionMapper;

    /** 创建任务并返回实体（幂等键唯一，重复返回已有任务） */
    @Transactional
    public TeachJob createJob(Long tenantId, Long userId, Long goalId, Long planId, Long lessonId,
                              String jobType, String idempotencyKey, Integer totalSteps, Long tokenBudget) {
        TeachJob existing = jobMapper.selectOne(Wrappers.<TeachJob>lambdaQuery()
                .eq(TeachJob::getTenantId, tenantId)
                .eq(TeachJob::getUserId, userId)
                .eq(TeachJob::getIdempotencyKey, idempotencyKey));
        if (existing != null) {
            return existing;
        }
        TeachJob job = new TeachJob();
        job.setTenantId(tenantId);
        job.setUserId(userId);
        job.setGoalId(goalId);
        job.setPlanId(planId);
        job.setLessonId(lessonId);
        job.setJobType(jobType);
        job.setIdempotencyKey(idempotencyKey);
        job.setStatus(JobStatus.QUEUED.name());
        job.setProgress(0);
        job.setTotalSteps(totalSteps == null ? 0 : totalSteps);
        job.setDoneSteps(0);
        job.setFailedSteps(0);
        job.setTokenBudget(tokenBudget);
        job.setTokenUsed(0L);
        jobMapper.insert(job);
        return job;
    }

    /** 新增步骤 */
    @Transactional
    public void addStep(Long tenantId, Long jobId, int seq, String stepType, Long refId, String title) {
        TeachJobStep step = new TeachJobStep();
        step.setTenantId(tenantId);
        step.setJobId(jobId);
        step.setSeq(seq);
        step.setStepType(stepType);
        step.setRefId(refId);
        step.setTitle(title);
        step.setStatus(StepStatus.PENDING.name());
        step.setTokenUsed(0L);
        step.setCostMs(0);
        stepMapper.insert(step);
    }

    /** 任务步骤列表（按 seq 排序） */
    public List<TeachJobStep> steps(Long jobId) {
        return stepMapper.selectList(Wrappers.<TeachJobStep>lambdaQuery()
                .eq(TeachJobStep::getJobId, jobId)
                .orderByAsc(TeachJobStep::getSeq));
    }

    /** 重置非 DONE 步骤为 PENDING（重试用） */
    @Transactional
    public void resetStep(TeachJobStep step) {
        stepMapper.resetForRetry(step.getId());
    }

    /** 进行中（QUEUED/RUNNING）任务数，用于防止同一文档并发多个任务 */
    public long countActiveByLesson(Long lessonId) {
        Long count = jobMapper.selectCount(Wrappers.<TeachJob>lambdaQuery()
                .eq(TeachJob::getLessonId, lessonId)
                .in(TeachJob::getStatus, JobStatus.QUEUED.name(), JobStatus.RUNNING.name()));
        return count == null ? 0 : count;
    }

    /** 进行中任务数（按用户）：提交前并发限额校验（TEACH-06） */
    public long countActiveByUser(Long userId) {
        Long count = jobMapper.selectCount(Wrappers.<TeachJob>lambdaQuery()
                .eq(TeachJob::getUserId, userId)
                .in(TeachJob::getStatus, JobStatus.QUEUED.name(), JobStatus.RUNNING.name()));
        return count == null ? 0 : count;
    }

    /** 进行中任务数（按租户）：提交前并发限额校验（TEACH-06） */
    public long countActiveByTenant(Long tenantId) {
        Long count = jobMapper.selectCount(Wrappers.<TeachJob>lambdaQuery()
                .eq(TeachJob::getTenantId, tenantId)
                .in(TeachJob::getStatus, JobStatus.QUEUED.name(), JobStatus.RUNNING.name()));
        return count == null ? 0 : count;
    }

    /** 任务当前 Token 实际消耗（生成期预算检查用，需实时读库而非用启动时的快照） */
    public long tokenUsed(Long jobId) {
        TeachJob job = jobMapper.selectById(jobId);
        return job == null || job.getTokenUsed() == null ? 0 : job.getTokenUsed();
    }

    /** MQ 消费侧加载任务，不存在视为非法消息 */
    public TeachJob require(Long jobId) {
        TeachJob job = jobMapper.selectById(jobId);
        if (job == null) {
            throw new IllegalArgumentException("任务不存在: " + jobId);
        }
        return job;
    }

    /** 任务详情，校验归属 */
    public TeachJob requireOwned(Long jobId) {
        TeachJob job = require(jobId);
        Long userId = UserContext.getUserId();
        if (userId != null && !userId.equals(job.getUserId())) {
            throw new IllegalArgumentException("无权访问该任务: " + jobId);
        }
        return job;
    }

    /**
     * CAS 抢占任务：仅 QUEUED/RUNNING 可进入 RUNNING 并记录当前阶段。
     *
     * <p>任务已取消/终态时返回 false，消费方据此跳过，避免取消后继续生成。
     */
    @Transactional
    public boolean markRunning(TeachJob job, String phase) {
        return jobMapper.update(null, Wrappers.<TeachJob>lambdaUpdate()
                .eq(TeachJob::getId, job.getId())
                .in(TeachJob::getStatus, JobStatus.QUEUED.name(), JobStatus.RUNNING.name())
                .set(TeachJob::getStatus, JobStatus.RUNNING.name())
                .set(TeachJob::getPhase, phase)
                .set(TeachJob::getUpdateTime, LocalDateTime.now())
                .setSql("started_at = IFNULL(started_at, NOW())")) > 0;
    }

    /** 按类型与关联对象查找步骤 */
    public TeachJobStep findStep(Long jobId, com.wisebase.teach.enums.StepType stepType, Long refId) {
        return stepMapper.selectOne(Wrappers.<TeachJobStep>lambdaQuery()
                .eq(TeachJobStep::getJobId, jobId)
                .eq(TeachJobStep::getStepType, stepType.name())
                .eq(refId != null, TeachJobStep::getRefId, refId));
    }

    /** CAS 抢占步骤：PENDING/FAILED → RUNNING */
    @Transactional
    public void stepRunning(TeachJobStep step) {
        if (step == null) {
            return;
        }
        stepMapper.update(null, Wrappers.<TeachJobStep>lambdaUpdate()
                .eq(TeachJobStep::getId, step.getId())
                .in(TeachJobStep::getStatus, StepStatus.PENDING.name(), StepStatus.FAILED.name())
                .set(TeachJobStep::getStatus, StepStatus.RUNNING.name())
                .set(TeachJobStep::getStartedAt, LocalDateTime.now()));
    }

    /** 步骤完成：PENDING/RUNNING → DONE（审校步骤未显式 RUNNING 也可直接收口） */
    @Transactional
    public void stepDone(TeachJobStep step, long tokenUsed, int costMs) {
        if (step == null) {
            return;
        }
        stepMapper.update(null, Wrappers.<TeachJobStep>lambdaUpdate()
                .eq(TeachJobStep::getId, step.getId())
                .in(TeachJobStep::getStatus, StepStatus.PENDING.name(), StepStatus.RUNNING.name())
                .set(TeachJobStep::getStatus, StepStatus.DONE.name())
                .set(TeachJobStep::getTokenUsed, tokenUsed)
                .set(TeachJobStep::getCostMs, costMs)
                .set(TeachJobStep::getFinishedAt, LocalDateTime.now()));
    }

    /** 步骤失败：RUNNING → FAILED */
    @Transactional
    public void stepFailed(TeachJobStep step, String error, int costMs) {
        if (step == null) {
            return;
        }
        stepMapper.update(null, Wrappers.<TeachJobStep>lambdaUpdate()
                .eq(TeachJobStep::getId, step.getId())
                .eq(TeachJobStep::getStatus, StepStatus.RUNNING.name())
                .set(TeachJobStep::getStatus, StepStatus.FAILED.name())
                .set(TeachJobStep::getError, abbreviate(error))
                .set(TeachJobStep::getCostMs, costMs)
                .set(TeachJobStep::getFinishedAt, LocalDateTime.now()));
    }

    /** 累加任务 Token 消耗 */
    @Transactional
    public void addTokenUsed(Long jobId, long delta) {
        if (delta <= 0) {
            return;
        }
        jobMapper.update(null, Wrappers.<TeachJob>lambdaUpdate()
                .eq(TeachJob::getId, jobId)
                .setSql("token_used = token_used + " + delta));
    }

    /** 重算任务进度：完成/失败步骤数与百分比 */
    @Transactional
    public void refreshProgress(Long jobId) {
        List<TeachJobStep> steps = stepMapper.selectList(Wrappers.<TeachJobStep>lambdaQuery()
                .eq(TeachJobStep::getJobId, jobId));
        int done = 0;
        int failed = 0;
        for (TeachJobStep step : steps) {
            if (StepStatus.DONE.name().equals(step.getStatus())) {
                done++;
            } else if (StepStatus.FAILED.name().equals(step.getStatus())) {
                failed++;
            }
        }
        int progress = steps.isEmpty() ? 0 : (int) (done * 100L / steps.size());
        jobMapper.update(null, Wrappers.<TeachJob>lambdaUpdate()
                .eq(TeachJob::getId, jobId)
                .set(TeachJob::getDoneSteps, done)
                .set(TeachJob::getFailedSteps, failed)
                .set(TeachJob::getProgress, progress)
                .set(TeachJob::getUpdateTime, LocalDateTime.now()));
    }

    /** 标记任务失败：仅 QUEUED/RUNNING 可置为 FAILED，终态（DONE/PARTIAL/CANCELED）不被覆盖 */
    @Transactional
    public void markFailed(Long jobId, String error) {
        jobMapper.update(null, Wrappers.<TeachJob>lambdaUpdate()
                .eq(TeachJob::getId, jobId)
                .in(TeachJob::getStatus, JobStatus.QUEUED.name(), JobStatus.RUNNING.name())
                .set(TeachJob::getStatus, JobStatus.FAILED.name())
                .set(TeachJob::getError, abbreviate(error))
                .set(TeachJob::getFinishedAt, LocalDateTime.now())
                .set(TeachJob::getUpdateTime, LocalDateTime.now()));
    }

    /** 任务收口：partial 为 true 时进入 PARTIAL，否则 DONE */
    @Transactional
    public void markDone(Long jobId, boolean partial, String error) {
        jobMapper.update(null, Wrappers.<TeachJob>lambdaUpdate()
                .eq(TeachJob::getId, jobId)
                .in(TeachJob::getStatus, JobStatus.QUEUED.name(), JobStatus.RUNNING.name())
                .set(TeachJob::getStatus, partial ? JobStatus.PARTIAL.name() : JobStatus.DONE.name())
                .set(TeachJob::getError, error)
                .set(TeachJob::getFinishedAt, LocalDateTime.now())
                .set(TeachJob::getUpdateTime, LocalDateTime.now()));
    }

    /**
     * 取消任务（仅 QUEUED/RUNNING 可取消），并联动：
     * 未完成步骤 → SKIPPED、进行中文档 → CANCELED、未完成章节 → SKIPPED。
     * 取消后晚到的生成/渲染结果因状态条件无法写回。
     */
    @Transactional
    public boolean cancel(Long jobId) {
        boolean claimed = jobMapper.update(null, Wrappers.<TeachJob>lambdaUpdate()
                .eq(TeachJob::getId, jobId)
                .in(TeachJob::getStatus, JobStatus.QUEUED.name(), JobStatus.RUNNING.name())
                .set(TeachJob::getStatus, JobStatus.CANCELED.name())
                .set(TeachJob::getError, "用户取消")
                .set(TeachJob::getFinishedAt, LocalDateTime.now())
                .set(TeachJob::getUpdateTime, LocalDateTime.now())) > 0;
        if (!claimed) {
            return false;
        }
        TeachJob job = jobMapper.selectById(jobId);
        stepMapper.skipActiveSteps(jobId, "任务已取消");
        if (job != null && job.getLessonId() != null) {
            TeachLesson lesson = lessonMapper.selectById(job.getLessonId());
            if (lesson != null) {
                lessonMapper.cancelIfActive(job.getLessonId());
                sectionMapper.skipUnfinished(job.getLessonId(), lesson.getVersion(), "任务已取消");
            }
        }
        return true;
    }

    /** 重试：任务回到 QUEUED（仅失败/部分成功/已取消可重试），进度由 refreshProgress 重算 */
    @Transactional
    public boolean markRetry(TeachJob job) {
        return jobMapper.update(null, Wrappers.<TeachJob>lambdaUpdate()
                .eq(TeachJob::getId, job.getId())
                .in(TeachJob::getStatus, JobStatus.FAILED.name(), JobStatus.PARTIAL.name(),
                        JobStatus.CANCELED.name())
                .set(TeachJob::getStatus, JobStatus.QUEUED.name())
                .set(TeachJob::getError, null)
                .set(TeachJob::getFinishedAt, null)
                .set(TeachJob::getUpdateTime, LocalDateTime.now())) > 0;
    }

    /** 任务 VO 转换（含步骤列表） */
    public JobVO toVO(TeachJob job) {
        JobVO vo = new JobVO();
        vo.setJobId(job.getId());
        vo.setJobType(job.getJobType());
        vo.setStatus(job.getStatus());
        vo.setPhase(job.getPhase());
        vo.setProgress(job.getProgress());
        vo.setTotalSteps(job.getTotalSteps());
        vo.setDoneSteps(job.getDoneSteps());
        vo.setFailedSteps(job.getFailedSteps());
        vo.setTokenUsed(job.getTokenUsed());
        vo.setTokenBudget(job.getTokenBudget());
        vo.setError(job.getError());
        vo.setSteps(steps(job.getId()).stream().map(this::toStepVO).toList());
        return vo;
    }

    private JobStepVO toStepVO(TeachJobStep step) {
        JobStepVO vo = new JobStepVO();
        vo.setSeq(step.getSeq());
        vo.setType(step.getStepType());
        vo.setRefId(step.getRefId());
        vo.setTitle(step.getTitle());
        vo.setStatus(step.getStatus());
        vo.setError(step.getError());
        vo.setTokenUsed(step.getTokenUsed());
        vo.setCostMs(step.getCostMs());
        return vo;
    }

    private String abbreviate(String text) {
        if (text == null) {
            return null;
        }
        return text.length() <= 500 ? text : text.substring(0, 500);
    }
}
