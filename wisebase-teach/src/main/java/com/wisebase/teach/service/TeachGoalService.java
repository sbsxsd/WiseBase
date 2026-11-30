package com.wisebase.teach.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.wisebase.common.context.UserContext;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.common.result.PageQuery;
import com.wisebase.common.result.PageResult;
import com.wisebase.teach.dto.ClarifyQuestion;
import com.wisebase.teach.dto.CreateGoalRequest;
import com.wisebase.teach.dto.GoalListItemVO;
import com.wisebase.teach.dto.GoalMessageRequest;
import com.wisebase.teach.dto.GoalVO;
import com.wisebase.teach.entity.TeachGoal;
import com.wisebase.teach.entity.TeachIntakeMessage;
import com.wisebase.teach.enums.GoalStatus;
import com.wisebase.teach.enums.GoalType;
import com.wisebase.teach.mapper.TeachGoalMapper;
import com.wisebase.teach.mapper.TeachIntakeMessageMapper;
import com.wisebase.teach.util.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 学习目标与澄清流程 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TeachGoalService {

    private static final String DEFAULT_SUBJECT = "computer-ai";

    private final TeachGoalMapper goalMapper;
    private final TeachIntakeMessageMapper messageMapper;
    private final ClarificationService clarificationService;

    @Transactional
    public GoalVO create(CreateGoalRequest request) {
        TeachGoal goal = new TeachGoal();
        goal.setTenantId(tenantId());
        goal.setUserId(userId());
        goal.setTitle(request.getTitle());
        goal.setTopic(request.getTopic());
        goal.setSubject(blank(request.getSubject()) ? DEFAULT_SUBJECT : request.getSubject());
        goal.setGoalType(blank(request.getGoalType()) ? GoalType.TOPIC_TO_PATH.name() : request.getGoalType());
        goal.setClarityScore(0);
        goal.setSlots("{}");
        goal.setKbIds(JsonUtils.toJson(request.getKbIds()));
        goal.setDocIds(JsonUtils.toJson(request.getDocIds()));
        goal.setStatus(GoalStatus.DRAFT.name());
        goalMapper.insert(goal);

        List<ClarifyQuestion> questions = clarificationService.nextQuestions(goal);
        saveAssistantMessage(goal, questions);
        return toVO(goal, questions);
    }

    @Transactional
    public GoalVO answer(Long goalId, GoalMessageRequest request) {
        TeachGoal goal = requireOwned(goalId);

        Map<String, String> slots = new LinkedHashMap<>(JsonUtils.parseStringMap(goal.getSlots()));
        Map<String, String> answers = request.getAnswers() == null ? Map.of() : request.getAnswers();
        slots.putAll(answers);
        applyAnswers(goal, answers);

        if (!blank(request.getContent())) {
            if (blank(goal.getTopic())) {
                goal.setTopic(truncate(request.getContent(), 200));
            }
            slots.put("raw_input", request.getContent());
        }
        goal.setSlots(JsonUtils.toJson(slots));
        goal.setClarityScore(clarificationService.clarity(goal));

        List<ClarifyQuestion> questions = clarificationService.nextQuestions(goal);
        goal.setStatus(questions.isEmpty() ? GoalStatus.READY.name() : GoalStatus.DRAFT.name());
        goalMapper.updateById(goal);

        saveUserMessage(goal, request);
        saveAssistantMessage(goal, questions, clarificationService.assumption(goal));
        return toVO(goal, questions);
    }

    /** 我的学习目标列表（按更新时间倒序分页） */
    public PageResult<GoalListItemVO> list(PageQuery query) {
        Page<TeachGoal> page = Page.of(query.getPageNum(), query.getPageSize());
        IPage<TeachGoal> result = goalMapper.selectPage(page,
                Wrappers.<TeachGoal>lambdaQuery()
                        .eq(TeachGoal::getTenantId, tenantId())
                        .eq(TeachGoal::getUserId, userId())
                        .orderByDesc(TeachGoal::getUpdateTime));
        return PageResult.of(result.getRecords().stream().map(GoalListItemVO::from).toList(),
                result.getTotal(), result.getCurrent(), result.getSize());
    }

    public GoalVO detail(Long goalId) {
        TeachGoal goal = requireOwned(goalId);
        List<ClarifyQuestion> questions = GoalStatus.CONFIRMED.name().equals(goal.getStatus())
                ? new ArrayList<>() : clarificationService.nextQuestions(goal);
        return toVO(goal, questions);
    }

    public void confirm(Long goalId) {
        TeachGoal goal = requireOwned(goalId);
        if (!GoalStatus.READY.name().equals(goal.getStatus())) {
            throw new BusinessException(ErrorCode.TEACH_GOAL_NOT_READY);
        }
        goal.setStatus(GoalStatus.CONFIRMED.name());
        goalMapper.updateById(goal);
    }

    /** 归档学习目标：仅标记状态，不删除其下讲解文档 */
    public void archive(Long goalId) {
        TeachGoal goal = requireOwned(goalId);
        if (GoalStatus.ARCHIVED.name().equals(goal.getStatus())) {
            return;
        }
        goal.setStatus(GoalStatus.ARCHIVED.name());
        goalMapper.updateById(goal);
    }

    public TeachGoal requireOwned(Long goalId) {
        TeachGoal goal = goalMapper.selectOne(Wrappers.<TeachGoal>lambdaQuery()
                .eq(TeachGoal::getId, goalId)
                .eq(TeachGoal::getTenantId, tenantId())
                .eq(TeachGoal::getUserId, userId()));
        if (goal == null) {
            throw new BusinessException(ErrorCode.TEACH_GOAL_NOT_FOUND);
        }
        return goal;
    }

    public GoalVO toVO(TeachGoal goal, List<ClarifyQuestion> questions) {
        GoalVO vo = new GoalVO();
        vo.setId(goal.getId());
        vo.setTitle(goal.getTitle());
        vo.setTopic(goal.getTopic());
        vo.setSubject(goal.getSubject());
        vo.setGoalType(goal.getGoalType());
        vo.setStatus(goal.getStatus());
        vo.setClarityScore(goal.getClarityScore());
        vo.setLearnerLevel(goal.getLearnerLevel());
        vo.setPurpose(goal.getPurpose());
        vo.setTimeBudget(goal.getTimeBudget());
        vo.setKbIds(JsonUtils.parseLongList(goal.getKbIds()));
        vo.setDocIds(JsonUtils.parseLongList(goal.getDocIds()));
        vo.setQuestions(questions == null ? List.of() : questions);
        vo.setReady(GoalStatus.READY.name().equals(goal.getStatus())
                || GoalStatus.CONFIRMED.name().equals(goal.getStatus()));
        if (vo.isReady()) {
            vo.setAssumption(clarificationService.assumption(goal));
        }
        return vo;
    }

    private void applyAnswers(TeachGoal goal, Map<String, String> answers) {
        if (answers.containsKey("subject")) {
            goal.setSubject(answers.get("subject"));
        }
        if (answers.containsKey("topic")) {
            goal.setTopic(answers.get("topic"));
        }
        if (answers.containsKey("learner_level")) {
            goal.setLearnerLevel(answers.get("learner_level"));
        }
        if (answers.containsKey("purpose")) {
            goal.setPurpose(answers.get("purpose"));
        }
        if (answers.containsKey("time_budget")) {
            goal.setTimeBudget(answers.get("time_budget"));
        }
        if (answers.containsKey("preference")) {
            goal.setPreference(JsonUtils.toJson(List.of(answers.get("preference").split(","))));
        }
    }

    private void saveUserMessage(TeachGoal goal, GoalMessageRequest request) {
        TeachIntakeMessage message = new TeachIntakeMessage();
        message.setTenantId(goal.getTenantId());
        message.setGoalId(goal.getId());
        message.setRole(TeachIntakeMessage.ROLE_USER);
        message.setContent(blank(request.getContent()) ? "（结构化回答）" : request.getContent());
        message.setAnswers(JsonUtils.toJson(request.getAnswers()));
        messageMapper.insert(message);
    }

    private void saveAssistantMessage(TeachGoal goal, List<ClarifyQuestion> questions) {
        saveAssistantMessage(goal, questions, clarificationService.assumption(goal));
    }

    private void saveAssistantMessage(TeachGoal goal, List<ClarifyQuestion> questions, String assumption) {
        TeachIntakeMessage message = new TeachIntakeMessage();
        message.setTenantId(goal.getTenantId());
        message.setGoalId(goal.getId());
        message.setRole(TeachIntakeMessage.ROLE_ASSISTANT);
        message.setQuestions(JsonUtils.toJson(questions));
        if (questions.isEmpty()) {
            message.setContent("信息已齐备，可以确认学习目标并进入规划。");
        } else {
            StringBuilder sb = new StringBuilder("为了更准确地生成内容，我还需要了解：");
            for (ClarifyQuestion question : questions) {
                sb.append("\n- ").append(question.getQuestion());
            }
            sb.append("\n\n").append(assumption);
            message.setContent(sb.toString());
        }
        messageMapper.insert(message);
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

    private String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
