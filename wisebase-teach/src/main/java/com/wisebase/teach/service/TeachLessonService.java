package com.wisebase.teach.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.wisebase.common.context.UserContext;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.common.result.PageQuery;
import com.wisebase.common.result.PageResult;
import com.wisebase.teach.dto.CreateLessonRequest;
import com.wisebase.teach.dto.CitationVO;
import com.wisebase.teach.dto.GenerateLessonRequest;
import com.wisebase.teach.dto.LessonListItemVO;
import com.wisebase.teach.dto.LessonVO;
import com.wisebase.teach.dto.OutlineSaveRequest;
import com.wisebase.teach.dto.OutlineSection;
import com.wisebase.teach.dto.ProgressRequest;
import com.wisebase.teach.dto.SectionVO;
import com.wisebase.teach.entity.TeachGoal;
import com.wisebase.teach.entity.TeachJob;
import com.wisebase.teach.entity.TeachLesson;
import com.wisebase.teach.entity.TeachLessonCitation;
import com.wisebase.teach.entity.TeachLessonSection;
import com.wisebase.teach.entity.TeachSource;
import com.wisebase.teach.enums.GoalStatus;
import com.wisebase.teach.enums.JobStatus;
import com.wisebase.teach.enums.JobType;
import com.wisebase.teach.enums.LessonStatus;
import com.wisebase.teach.enums.SectionStatus;
import com.wisebase.teach.enums.StepType;
import com.wisebase.teach.config.TeachProperties;
import com.wisebase.teach.mapper.TeachLessonCitationMapper;
import com.wisebase.teach.mapper.TeachLessonMapper;
import com.wisebase.teach.mapper.TeachLessonSectionMapper;
import com.wisebase.teach.mapper.TeachSourceMapper;
import com.wisebase.teach.mq.MqPublisher;
import com.wisebase.teach.mq.TeachMessage;
import com.wisebase.teach.util.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** 讲解文档：草稿、大纲、生成、阅读进度、单章重生成 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TeachLessonService {

    private final TeachLessonMapper lessonMapper;
    private final TeachLessonSectionMapper sectionMapper;
    private final TeachLessonCitationMapper citationMapper;
    private final TeachSourceMapper sourceMapper;
    private final WebSnapshotService webSnapshotService;
    private final TeachGoalService goalService;
    private final TeachJobService jobService;
    private final MqPublisher mqPublisher;
    private final TeachProperties properties;
    private final RenderService renderService;

    @Transactional
    public LessonVO create(CreateLessonRequest request) {
        TeachGoal goal = goalService.requireOwned(request.getGoalId());
        if (!GoalStatus.CONFIRMED.name().equals(goal.getStatus())) {
            throw new BusinessException(ErrorCode.TEACH_GOAL_NOT_READY, "请先确认学习目标");
        }
        TeachLesson lesson = new TeachLesson();
        lesson.setTenantId(tenantId());
        lesson.setUserId(userId());
        lesson.setGoalId(goal.getId());
        lesson.setPlanItemId(request.getPlanItemId());
        lesson.setTitle(blank(request.getTitle()) ? goal.getTitle() : request.getTitle());
        lesson.setSubtitle(null);
        lesson.setOutputFormat("HTML");
        // P0/P1 固定中文，忽略客户端传入的其他语言
        lesson.setOutputLanguage(properties.getGeneration().getOutputLanguage());
        lesson.setStatus(LessonStatus.DRAFT.name());
        lesson.setSectionCount(0);
        lesson.setDoneSectionCount(0);
        lesson.setSourceCount(0);
        lesson.setCitationCount(0);
        lesson.setTokenUsed(0L);
        lesson.setVersion(1);
        lesson.setLearnStatus("NOT_STARTED");
        lesson.setReadProgress(0);
        lessonMapper.insert(lesson);
        return detail(lesson.getId());
    }

    /** 生成大纲（OUTLINE 任务） */
    @Transactional
    public Long outline(Long lessonId) {
        TeachLesson lesson = requireOwned(lessonId);
        if (!LessonStatus.DRAFT.name().equals(lesson.getStatus())
                && !LessonStatus.FAILED.name().equals(lesson.getStatus())) {
            throw new BusinessException(ErrorCode.TEACH_LESSON_STATUS_ILLEGAL,
                    "当前状态不允许生成大纲；如需重做请重新创建文档");
        }
        // TEACH-06：文档/用户/租户三维并发限额，防止刷新接口重复触发 LLM 放大费用
        checkActiveQuota(lesson);
        lesson.setStatus(LessonStatus.PLANNING.name());
        lessonMapper.updateById(lesson);

        TeachJob job = jobService.createJob(lesson.getTenantId(), lesson.getUserId(), lesson.getGoalId(),
                null, lesson.getId(), JobType.OUTLINE.name(),
                "outline-" + lesson.getId() + "-v" + lesson.getVersion(),
                1, 8000L);
        if (!JobStatus.QUEUED.name().equals(job.getStatus())
                && !JobStatus.RUNNING.name().equals(job.getStatus())) {
            throw new BusinessException(ErrorCode.TEACH_LESSON_STATUS_ILLEGAL, "大纲任务已结束，请刷新后重试");
        }
        jobService.addStep(lesson.getTenantId(), job.getId(), 1, StepType.OUTLINE.name(),
                lesson.getId(), "生成大纲");

        TeachMessage outlineMessage = TeachMessage.builder()
                .jobId(job.getId()).jobType(JobType.OUTLINE.name())
                .goalId(lesson.getGoalId()).lessonId(lesson.getId())
                .tenantId(lesson.getTenantId()).userId(lesson.getUserId())
                .version(lesson.getVersion())
                .build();
        publishAfterCommit(() -> mqPublisher.publishPlan(outlineMessage));
        return job.getId();
    }

    /** 保存用户编辑后的大纲；已生成章节后不允许再改 */
    @Transactional
    public LessonVO saveOutline(Long lessonId, OutlineSaveRequest request) {
        TeachLesson lesson = requireOwned(lessonId);
        if (LessonStatus.GENERATING.name().equals(lesson.getStatus())
                || LessonStatus.REVIEWING.name().equals(lesson.getStatus())
                || LessonStatus.RENDERING.name().equals(lesson.getStatus())) {
            throw new BusinessException(ErrorCode.TEACH_LESSON_STATUS_ILLEGAL, "生成中不允许编辑大纲");
        }
        long sectionCount = sectionMapper.selectCount(Wrappers.<TeachLessonSection>lambdaQuery()
                .eq(TeachLessonSection::getLessonId, lessonId)
                .eq(TeachLessonSection::getVersion, lesson.getVersion()));
        if (sectionCount > 0) {
            throw new BusinessException(ErrorCode.TEACH_LESSON_STATUS_ILLEGAL, "已生成章节，请使用重生成");
        }
        List<OutlineSection> sections = normalize(request.getSections());
        lesson.setOutline(JsonUtils.toJson(sections));
        lesson.setStatus(LessonStatus.OUTLINE_READY.name());
        lesson.setSectionCount(sections.size());
        lessonMapper.updateById(lesson);
        return detail(lessonId);
    }

    /** 确认大纲：OUTLINE_READY → CONFIRMED */
    public void confirm(Long lessonId) {
        TeachLesson lesson = requireOwned(lessonId);
        if (!LessonStatus.OUTLINE_READY.name().equals(lesson.getStatus())
                && !LessonStatus.DRAFT.name().equals(lesson.getStatus())) {
            throw new BusinessException(ErrorCode.TEACH_LESSON_STATUS_ILLEGAL, "当前状态不允许确认大纲");
        }
        List<OutlineSection> sections = parseOutline(lesson);
        if (sections.isEmpty()) {
            throw new BusinessException(ErrorCode.TEACH_LESSON_STATUS_ILLEGAL, "大纲为空");
        }
        lesson.setOutline(JsonUtils.toJson(sections));
        lesson.setSectionCount(sections.size());
        lesson.setStatus(LessonStatus.CONFIRMED.name());
        lessonMapper.updateById(lesson);
    }

    /** 启动全文生成：创建章节 + 任务步骤，然后投递 plan 消息 */
    @Transactional
    public Long generate(Long lessonId, GenerateLessonRequest request) {
        TeachLesson lesson = requireOwned(lessonId);
        if (!LessonStatus.CONFIRMED.name().equals(lesson.getStatus())) {
            throw new BusinessException(ErrorCode.TEACH_LESSON_STATUS_ILLEGAL, "请先确认大纲");
        }
        // TEACH-06：文档/用户/租户三维并发限额
        checkActiveQuota(lesson);
        List<OutlineSection> outline = parseOutline(lesson);
        if (outline.isEmpty()) {
            throw new BusinessException(ErrorCode.TEACH_LESSON_STATUS_ILLEGAL, "大纲为空");
        }
        long existing = sectionMapper.selectCount(Wrappers.<TeachLessonSection>lambdaQuery()
                .eq(TeachLessonSection::getLessonId, lessonId)
                .eq(TeachLessonSection::getVersion, lesson.getVersion()));
        if (existing > 0) {
            throw new BusinessException(ErrorCode.TEACH_LESSON_STATUS_ILLEGAL, "章节已存在，请勿重复生成");
        }
        long budget = clampBudget(request.getTokenBudget());
        String idem = blank(request.getIdempotencyKey())
                ? "lesson-" + lesson.getId() + "-v" + lesson.getVersion() : request.getIdempotencyKey();
        Long jobId = submitGeneration(lesson, outline, budget, idem);
        if (jobId == null) {
            throw new BusinessException(ErrorCode.TEACH_LESSON_STATUS_ILLEGAL,
                    "该文档当前版本已提交过生成任务，请通过任务页重试");
        }
        return jobId;
    }

    /**
     * 路线课时批量触发大纲（P2）：与 {@link #outline(Long)} 一致但跳过并发限额——
     * 路线编排会一次性提交多个大纲任务，章节级并发由 MQ 消费并发控制。
     */
    @Transactional
    public Long outlineForPlanItem(Long lessonId) {
        TeachLesson lesson = requireOwned(lessonId);
        if (lesson.getPlanItemId() == null) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "该文档不是路线课时");
        }
        if (!LessonStatus.DRAFT.name().equals(lesson.getStatus())
                && !LessonStatus.FAILED.name().equals(lesson.getStatus())) {
            throw new BusinessException(ErrorCode.TEACH_LESSON_STATUS_ILLEGAL,
                    "当前状态不允许生成大纲");
        }
        lesson.setStatus(LessonStatus.PLANNING.name());
        lessonMapper.updateById(lesson);

        TeachJob job = jobService.createJob(lesson.getTenantId(), lesson.getUserId(), lesson.getGoalId(),
                null, lesson.getId(), JobType.OUTLINE.name(),
                "outline-" + lesson.getId() + "-v" + lesson.getVersion(),
                1, 8000L);
        if (!JobStatus.QUEUED.name().equals(job.getStatus())
                && !JobStatus.RUNNING.name().equals(job.getStatus())) {
            throw new BusinessException(ErrorCode.TEACH_LESSON_STATUS_ILLEGAL, "大纲任务已结束，请刷新后重试");
        }
        jobService.addStep(lesson.getTenantId(), job.getId(), 1, StepType.OUTLINE.name(),
                lesson.getId(), "生成大纲");
        publishAfterCommit(() -> mqPublisher.publishPlan(TeachMessage.builder()
                .jobId(job.getId()).jobType(JobType.OUTLINE.name())
                .goalId(lesson.getGoalId()).lessonId(lesson.getId())
                .tenantId(lesson.getTenantId()).userId(lesson.getUserId())
                .version(lesson.getVersion())
                .build()));
        return job.getId();
    }

    /**
     * 路线课时自动链路（P2）：大纲任务完成后由消费线程调用，自动确认大纲并投递全文生成。
     * MQ 线程无 UserContext，全部走条件更新与实体驱动，不经过 requireOwned/限额校验。
     */
    @Transactional
    public void autoGenerateForPlanItem(Long lessonId) {
        TeachLesson lesson = lessonMapper.selectById(lessonId);
        if (lesson == null || lesson.getPlanItemId() == null) {
            return;
        }
        if (lessonMapper.confirmOutline(lessonId, lesson.getVersion()) == 0) {
            return;
        }
        TeachLesson confirmed = lessonMapper.selectById(lessonId);
        List<OutlineSection> outline = parseOutline(confirmed);
        if (outline.isEmpty()) {
            return;
        }
        long existing = sectionMapper.selectCount(Wrappers.<TeachLessonSection>lambdaQuery()
                .eq(TeachLessonSection::getLessonId, lessonId)
                .eq(TeachLessonSection::getVersion, confirmed.getVersion()));
        if (existing > 0) {
            return;
        }
        submitGeneration(confirmed, outline, clampBudget(null),
                "lesson-" + confirmed.getId() + "-v" + confirmed.getVersion());
    }

    /** 大纲确认后的公共提交逻辑：建章节、建任务与步骤、QUEUED、投递 LESSON 消息；历史任务命中返回 null */
    private Long submitGeneration(TeachLesson lesson, List<OutlineSection> outline,
                                  long budget, String idemKey) {
        List<TeachLessonSection> sections = new ArrayList<>();
        for (OutlineSection os : outline) {
            TeachLessonSection section = new TeachLessonSection();
            section.setTenantId(lesson.getTenantId());
            section.setLessonId(lesson.getId());
            section.setVersion(lesson.getVersion());
            section.setSeq(os.getSeq());
            section.setSectionType("NORMAL");
            section.setTitle(os.getTitle());
            section.setObjective(os.getObjective());
            section.setStatus(SectionStatus.PENDING.name());
            section.setResearchMs(0);
            section.setTokenIn(0);
            section.setTokenOut(0);
            section.setGenMs(0);
            section.setRetryCount(0);
            sectionMapper.insert(section);
            sections.add(section);
        }

        int totalSteps = sections.size() + 2;
        TeachJob job = jobService.createJob(lesson.getTenantId(), lesson.getUserId(), lesson.getGoalId(),
                null, lesson.getId(), JobType.LESSON.name(), idemKey, totalSteps, budget);
        // TEACH-06：幂等键命中时返回的是历史 job——可能已 DONE/FAILED，向其追加步骤或重投消息
        // 都会破坏状态机。用户端点抛错提示走任务重试；路线自动链路容忍跳过（返回 null）
        if (!JobStatus.QUEUED.name().equals(job.getStatus())
                && !JobStatus.RUNNING.name().equals(job.getStatus())) {
            log.warn("[teach-lesson] 幂等键命中历史任务，跳过提交 lessonId={}, jobId={}",
                    lesson.getId(), job.getId());
            return null;
        }

        int seq = 1;
        for (TeachLessonSection section : sections) {
            jobService.addStep(lesson.getTenantId(), job.getId(), seq++, StepType.SECTION.name(),
                    section.getId(), section.getTitle());
        }
        jobService.addStep(lesson.getTenantId(), job.getId(), seq++, StepType.REVIEW.name(),
                lesson.getId(), "全局审校");
        jobService.addStep(lesson.getTenantId(), job.getId(), seq, StepType.RENDER.name(),
                lesson.getId(), "渲染 HTML");

        lesson.setStatus(LessonStatus.QUEUED.name());
        lesson.setSectionCount(sections.size());
        lesson.setDoneSectionCount(0);
        lesson.setTokenUsed(0L);
        lesson.setQualityScore(null);
        lessonMapper.updateById(lesson);

        TeachMessage lessonMessage = TeachMessage.builder()
                .jobId(job.getId()).jobType(JobType.LESSON.name())
                .goalId(lesson.getGoalId()).lessonId(lesson.getId())
                .tenantId(lesson.getTenantId()).userId(lesson.getUserId())
                .version(lesson.getVersion())
                .build();
        publishAfterCommit(() -> mqPublisher.publishPlan(lessonMessage));
        return job.getId();
    }

    /** 我的讲解文档列表（最近阅读优先，其次按更新时间倒序分页） */
    public PageResult<LessonListItemVO> list(PageQuery query) {
        Page<TeachLesson> page = Page.of(query.getPageNum(), query.getPageSize());
        IPage<TeachLesson> result = lessonMapper.selectPage(page,
                Wrappers.<TeachLesson>lambdaQuery()
                        .eq(TeachLesson::getTenantId, tenantId())
                        .eq(TeachLesson::getUserId, userId())
                        // last_read_at 为空的未读文档在 MySQL DESC 下排最后
                        .orderByDesc(TeachLesson::getLastReadAt)
                        .orderByDesc(TeachLesson::getUpdateTime));
        return PageResult.of(result.getRecords().stream().map(LessonListItemVO::from).toList(),
                result.getTotal(), result.getCurrent(), result.getSize());
    }

    public LessonVO detail(Long lessonId) {
        TeachLesson lesson = requireOwned(lessonId);
        LessonVO vo = new LessonVO();
        vo.setId(lesson.getId());
        vo.setGoalId(lesson.getGoalId());
        vo.setPlanItemId(lesson.getPlanItemId());
        vo.setTitle(lesson.getTitle());
        vo.setSubtitle(lesson.getSubtitle());
        vo.setStatus(lesson.getStatus());
        vo.setVersion(lesson.getVersion());
        vo.setOutputFormat(lesson.getOutputFormat());
        vo.setOutputLanguage(lesson.getOutputLanguage());
        vo.setSummary(lesson.getSummary());
        vo.setSectionCount(lesson.getSectionCount());
        vo.setDoneSectionCount(lesson.getDoneSectionCount());
        vo.setSourceCount(lesson.getSourceCount());
        vo.setCitationCount(lesson.getCitationCount());
        vo.setQualityScore(lesson.getQualityScore());
        vo.setLearnStatus(lesson.getLearnStatus());
        vo.setReadProgress(lesson.getReadProgress());
        vo.setOutline(parseOutline(lesson));
        vo.setSections(toSectionVOs(sectionsOf(lesson)));
        return vo;
    }

    public List<SectionVO> sections(Long lessonId, Integer version) {
        TeachLesson lesson = requireOwned(lessonId);
        int v = version == null ? lesson.getVersion() : version;
        return toSectionVOs(sectionMapper.selectList(Wrappers.<TeachLessonSection>lambdaQuery()
                .eq(TeachLessonSection::getLessonId, lessonId)
                .eq(TeachLessonSection::getVersion, v)
                .orderByAsc(TeachLessonSection::getSeq)));
    }

    public SectionVO section(Long lessonId, Integer seq) {
        TeachLesson lesson = requireOwned(lessonId);
        TeachLessonSection section = sectionMapper.selectOne(Wrappers.<TeachLessonSection>lambdaQuery()
                .eq(TeachLessonSection::getLessonId, lessonId)
                .eq(TeachLessonSection::getVersion, lesson.getVersion())
                .eq(TeachLessonSection::getSeq, seq));
        if (section == null) {
            throw new BusinessException(ErrorCode.TEACH_SECTION_NOT_FOUND);
        }
        return toSectionVO(section);
    }

    public String html(Long lessonId) {
        TeachLesson lesson = requireOwned(lessonId);
        return renderService.assemble(lesson, sectionsOf(lesson));
    }

    public void progress(Long lessonId, ProgressRequest request) {
        TeachLesson lesson = requireOwned(lessonId);
        int progress = request.getProgress() == null ? lesson.getReadProgress() : request.getProgress();
        boolean completed = Boolean.TRUE.equals(request.getCompleted()) || progress >= 100;
        LocalDateTime now = LocalDateTime.now();
        // 只更新阅读进度字段，避免整实体回写覆盖 MQ 线程写入的生成状态
        lessonMapper.updateReadProgress(lessonId, progress, completed ? "COMPLETED" : "LEARNING",
                now, completed ? now : lesson.getCompletedAt());
    }

    /** 单章重生成：版本 +1，复制其余章节，仅目标章节重新生成 */
    @Transactional
    public Long regenerateSection(Long lessonId, Integer seq) {
        TeachLesson lesson = requireOwned(lessonId);
        if (LessonStatus.GENERATING.name().equals(lesson.getStatus())
                || LessonStatus.REVIEWING.name().equals(lesson.getStatus())
                || LessonStatus.RENDERING.name().equals(lesson.getStatus())) {
            throw new BusinessException(ErrorCode.TEACH_REGENERATE_ILLEGAL);
        }
        // TEACH-06：文档/用户/租户三维并发限额
        checkActiveQuota(lesson);
        List<TeachLessonSection> oldSections = sectionsOf(lesson);
        if (oldSections.isEmpty()) {
            throw new BusinessException(ErrorCode.TEACH_SECTION_NOT_FOUND);
        }
        TeachLessonSection target = oldSections.stream()
                .filter(s -> s.getSeq().equals(seq))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.TEACH_SECTION_NOT_FOUND));

        int newVersion = lesson.getVersion() + 1;
        TeachLessonSection newTarget = null;
        int done = 0;
        for (TeachLessonSection old : oldSections) {
            TeachLessonSection copy = new TeachLessonSection();
            copy.setTenantId(old.getTenantId());
            copy.setLessonId(old.getLessonId());
            copy.setVersion(newVersion);
            copy.setSeq(old.getSeq());
            copy.setSectionType(old.getSectionType());
            copy.setTitle(old.getTitle());
            copy.setObjective(old.getObjective());
            copy.setResearchMs(0);
            copy.setTokenIn(0);
            copy.setTokenOut(0);
            copy.setGenMs(0);
            copy.setRetryCount(0);
            if (old.getSeq().equals(seq)) {
                copy.setStatus(SectionStatus.PENDING.name());
            } else {
                copy.setContentMd(old.getContentMd());
                copy.setContentHtml(old.getContentHtml());
                copy.setSummaryMd(old.getSummaryMd());
                // 引用快照必须随章节一起复制，否则前端角标找不到对应的 CitationVO
                copy.setCitations(old.getCitations());
                copy.setStatus(old.getStatus());
                if (SectionStatus.DONE.name().equals(old.getStatus())) {
                    done++;
                }
            }
            sectionMapper.insert(copy);
            if (old.getSeq().equals(seq)) {
                newTarget = copy;
            } else if (SectionStatus.DONE.name().equals(old.getStatus())) {
                // 引用行按 section_id 关联，新版本必须复制一份才能参与统计与来源面板
                copyCitations(old, copy);
            }
        }

        lesson.setVersion(newVersion);
        lesson.setStatus(LessonStatus.QUEUED.name());
        lesson.setSectionCount(oldSections.size());
        lesson.setDoneSectionCount(done);
        lesson.setTokenUsed(0L);
        lesson.setQualityScore(null);
        lessonMapper.updateById(lesson);

        TeachJob job = jobService.createJob(lesson.getTenantId(), lesson.getUserId(), lesson.getGoalId(),
                null, lesson.getId(), JobType.SECTION_REGENERATE.name(),
                "section-" + lesson.getId() + "-v" + newVersion + "-" + seq, 2, clampBudget(null));
        // TEACH-06：幂等键命中时拒绝向终态任务追加步骤/消息，重试走任务页
        if (!JobStatus.QUEUED.name().equals(job.getStatus())
                && !JobStatus.RUNNING.name().equals(job.getStatus())) {
            throw new BusinessException(ErrorCode.TEACH_REGENERATE_ILLEGAL,
                    "该章节当前版本已提交过重生成任务，请通过任务页重试");
        }
        jobService.addStep(lesson.getTenantId(), job.getId(), 1, StepType.SECTION.name(),
                newTarget == null ? null : newTarget.getId(), target.getTitle());
        jobService.addStep(lesson.getTenantId(), job.getId(), 2, StepType.RENDER.name(),
                lesson.getId(), "渲染 HTML");

        TeachMessage sectionMessage = TeachMessage.builder()
                .jobId(job.getId()).jobType(JobType.SECTION_REGENERATE.name())
                .goalId(lesson.getGoalId()).lessonId(lesson.getId())
                .sectionId(newTarget == null ? null : newTarget.getId())
                .seq(seq).version(newVersion)
                .tenantId(lesson.getTenantId()).userId(lesson.getUserId())
                .build();
        publishAfterCommit(() -> mqPublisher.publishSection(sectionMessage));
        return job.getId();
    }

    @Transactional
    public void delete(Long lessonId) {
        TeachLesson lesson = requireOwned(lessonId);
        if (LessonStatus.GENERATING.name().equals(lesson.getStatus())
                || LessonStatus.REVIEWING.name().equals(lesson.getStatus())
                || LessonStatus.RENDERING.name().equals(lesson.getStatus())) {
            throw new BusinessException(ErrorCode.TEACH_LESSON_STATUS_ILLEGAL, "生成中不允许删除");
        }
        lessonMapper.deleteById(lessonId);
        sectionMapper.delete(Wrappers.<TeachLessonSection>lambdaQuery()
                .eq(TeachLessonSection::getLessonId, lessonId));
        citationMapper.delete(Wrappers.<TeachLessonCitation>lambdaQuery()
                .eq(TeachLessonCitation::getLessonId, lessonId));
    }

    /** 复制章节的引用关系（新版本新 sectionId），保证统计与来源面板一致 */
    private void copyCitations(TeachLessonSection from, TeachLessonSection to) {
        List<TeachLessonCitation> citations = citationMapper.selectList(
                Wrappers.<TeachLessonCitation>lambdaQuery()
                        .eq(TeachLessonCitation::getSectionId, from.getId()));
        for (TeachLessonCitation source : citations) {
            TeachLessonCitation copy = new TeachLessonCitation();
            copy.setTenantId(to.getTenantId());
            copy.setLessonId(to.getLessonId());
            copy.setSectionId(to.getId());
            copy.setSourceId(source.getSourceId());
            copy.setQuote(source.getQuote());
            copy.setLocator(source.getLocator());
            copy.setRelevance(source.getRelevance());
            copy.setOrderNo(source.getOrderNo());
            citationMapper.insert(copy);
        }
    }

    /** 快照预签名 URL：校验课程归属与引用关系后签发短时效直链（P1 来源面板） */
    public Map<String, Object> snapshotUrl(Long lessonId, Long sourceId) {
        requireOwned(lessonId);
        Long count = citationMapper.selectCount(Wrappers.<TeachLessonCitation>lambdaQuery()
                .eq(TeachLessonCitation::getLessonId, lessonId)
                .eq(TeachLessonCitation::getSourceId, sourceId));
        if (count == null || count == 0) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "该来源未被本文档引用");
        }
        TeachSource source = sourceMapper.selectById(sourceId);
        if (source == null || source.getSnapshotKey() == null || source.getSnapshotKey().isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "该来源暂无原文快照");
        }
        try {
            return Map.of("url", webSnapshotService.presignedUrl(source.getSnapshotKey()));
        } catch (IllegalStateException e) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "快照链接生成失败，请稍后重试");
        }
    }

    public TeachLesson requireOwned(Long lessonId) {
        TeachLesson lesson = lessonMapper.selectOne(Wrappers.<TeachLesson>lambdaQuery()
                .eq(TeachLesson::getId, lessonId)
                .eq(TeachLesson::getTenantId, tenantId())
                .eq(TeachLesson::getUserId, userId()));
        if (lesson == null) {
            throw new BusinessException(ErrorCode.TEACH_LESSON_NOT_FOUND);
        }
        return lesson;
    }

    public List<TeachLessonSection> sectionsOf(TeachLesson lesson) {
        return sectionMapper.selectList(Wrappers.<TeachLessonSection>lambdaQuery()
                .eq(TeachLessonSection::getLessonId, lesson.getId())
                .eq(TeachLessonSection::getVersion, lesson.getVersion())
                .orderByAsc(TeachLessonSection::getSeq));
    }

    public List<OutlineSection> parseOutline(TeachLesson lesson) {
        List<OutlineSection> sections = JsonUtils.parseList(lesson.getOutline(), OutlineSection.class);
        sections.sort(Comparator.comparing(s -> s.getSeq() == null ? 0 : s.getSeq()));
        return sections;
    }

    private List<OutlineSection> normalize(List<OutlineSection> sections) {
        List<OutlineSection> list = new ArrayList<>();
        int seq = 1;
        for (OutlineSection section : sections) {
            if (section.getTitle() == null || section.getTitle().isBlank()) {
                continue;
            }
            section.setSeq(seq++);
            list.add(section);
            if (list.size() >= properties.getGeneration().getMaxSections()) {
                break;
            }
        }
        if (list.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_ERROR, "大纲章节不能为空");
        }
        return list;
    }

    private List<SectionVO> toSectionVOs(List<TeachLessonSection> sections) {
        List<SectionVO> list = new ArrayList<>();
        for (TeachLessonSection section : sections) {
            list.add(toSectionVO(section));
        }
        return list;
    }

    private SectionVO toSectionVO(TeachLessonSection section) {
        SectionVO vo = new SectionVO();
        vo.setId(section.getId());
        vo.setSeq(section.getSeq());
        vo.setTitle(section.getTitle());
        vo.setStatus(section.getStatus());
        vo.setVersion(section.getVersion());
        vo.setSectionType(section.getSectionType());
        vo.setObjective(section.getObjective());
        vo.setContentMd(section.getContentMd());
        vo.setContentHtml(section.getContentHtml());
        vo.setSummaryMd(section.getSummaryMd());
        vo.setCitations(JsonUtils.parseList(section.getCitations(), CitationVO.class));
        vo.setError(section.getError());
        return vo;
    }

    private long clampBudget(Long requested) {
        long budget = requested == null ? properties.getGeneration().getDefaultTokenBudget() : requested;
        return Math.max(1000L, Math.min(budget, properties.getGeneration().getMaxTokenBudget()));
    }

    private Long tenantId() {
        Long tenantId = UserContext.getTenantId();
        if (tenantId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return tenantId;
    }

    private Long userId() {
        Long userId = UserContext.getUserId();
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return userId;
    }

    private boolean blank(String value) {
        return value == null || value.isBlank();
    }

    /** TEACH-06：并发限额三维校验——同一文档、同一用户、同一租户的在途任务上限 */
    private void checkActiveQuota(TeachLesson lesson) {
        if (jobService.countActiveByLesson(lesson.getId()) > 0) {
            throw new BusinessException(ErrorCode.TEACH_LESSON_STATUS_ILLEGAL, "已有进行中的任务，请稍后再试");
        }
        if (jobService.countActiveByUser(lesson.getUserId())
                >= properties.getGeneration().getMaxActiveJobsPerUser()) {
            throw new BusinessException(ErrorCode.RATE_LIMIT_EXCEEDED,
                    "您进行中的生成任务已达上限（" + properties.getGeneration().getMaxActiveJobsPerUser()
                            + " 个），请等待完成后再试");
        }
        if (jobService.countActiveByTenant(lesson.getTenantId())
                >= properties.getGeneration().getMaxActiveJobsPerTenant()) {
            throw new BusinessException(ErrorCode.RATE_LIMIT_EXCEEDED,
                    "当前租户进行中的生成任务已达上限（" + properties.getGeneration().getMaxActiveJobsPerTenant()
                            + " 个），请稍后再试");
        }
    }

    /** MQ 消息必须在事务提交后发送，避免消费者读不到未提交的章节 */
    private void publishAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
