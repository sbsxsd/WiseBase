package com.wisebase.teach.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wisebase.common.exception.BusinessException;
import com.wisebase.common.result.ErrorCode;
import com.wisebase.teach.dto.CitationVO;
import com.wisebase.teach.dto.LessonMessageRefVO;
import com.wisebase.teach.dto.QuizDraft;
import com.wisebase.teach.dto.QuizGenerateRequest;
import com.wisebase.teach.dto.QuizQuestionVO;
import com.wisebase.teach.dto.QuizResultItemVO;
import com.wisebase.teach.dto.QuizResultVO;
import com.wisebase.teach.dto.QuizSubmitRequest;
import com.wisebase.teach.dto.QuizVO;
import com.wisebase.teach.entity.TeachLesson;
import com.wisebase.teach.entity.TeachLessonSection;
import com.wisebase.teach.entity.TeachQuiz;
import com.wisebase.teach.entity.TeachQuizQuestion;
import com.wisebase.teach.enums.LessonStatus;
import com.wisebase.teach.enums.SectionStatus;
import com.wisebase.teach.mapper.TeachLessonMapper;
import com.wisebase.teach.mapper.TeachLessonSectionMapper;
import com.wisebase.teach.mapper.TeachQuizMapper;
import com.wisebase.teach.mapper.TeachQuizQuestionMapper;
import com.wisebase.teach.util.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 随堂测验（P3）：按章节目标与正文出题 → 判分。
 *
 * <p>出题为同步 LLM 调用（3-5 题，JSON 数组输出），解析失败或全部题目非法时抛
 * MODEL_OUTPUT_INVALID；同一范围重复生成会删除旧测验再落库。选择题（SINGLE/MULTI）
 * 服务端判分，简答/代码题只返回参考答案不做自动判分。查询接口不返回答案，防止提交前泄露。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TeachQuizService {

    /** 出题题目数（与 Prompt 要求一致，最多保留 5 题） */
    private static final int MAX_QUESTIONS = 5;

    /** 单章正文注入 Prompt 的最大字符数 */
    private static final int SECTION_CONTEXT_MAX_CHARS = 3000;

    /** 全文出题时正文总注入上限 */
    private static final int TOTAL_CONTEXT_MAX_CHARS = 12000;

    /** 单次回答最多注入的引用来源条数 */
    private static final int MAX_REFS = 5;

    /** 每章正文最多注入的来源条数（用户资料 + 网页来源） */
    private static final int QUIZ_CONTEXT_SECTIONS = 8;

    private static final String QUIZ_MODEL_SCENE = "QUIZ";

    private static final Set<String> QUESTION_TYPES = Set.of("SINGLE", "MULTI", "SHORT", "CODE");

    private static final String QUIZ_SYSTEM_PROMPT =
            "你是面向中文学习者的出题助教，只输出 JSON 数组，不输出任何解释性前后缀或 Markdown 代码块以外的文字。";

    private final TeachLessonService lessonService;
    private final TeachLessonMapper lessonMapper;
    private final TeachLessonSectionMapper sectionMapper;
    private final TeachQuizMapper quizMapper;
    private final TeachQuizQuestionMapper questionMapper;
    private final LlmService llmService;

    private final ObjectMapper mapper = new ObjectMapper();

    /** 生成测验（同步 LLM 调用）：删除同范围旧测验后落库新题 */
    @Transactional
    public QuizVO generate(Long lessonId, QuizGenerateRequest request) {
        TeachLesson lesson = lessonService.requireOwned(lessonId);
        if (!LessonStatus.DONE.name().equals(lesson.getStatus())
                && !LessonStatus.PARTIAL.name().equals(lesson.getStatus())) {
            throw new BusinessException(ErrorCode.TEACH_LESSON_STATUS_ILLEGAL, "正文生成完成后才能生成测验");
        }
        List<TeachLessonSection> scope = resolveScope(lesson, request.getSectionSeq());
        List<LessonMessageRefVO> refs = collectRefs(scope);

        String system = QUIZ_SYSTEM_PROMPT;
        String user = buildPrompt(lesson, request.getSectionSeq(), scope, refs);
        String content = llmService.complete(QUIZ_MODEL_SCENE, lesson.getTenantId(), null,
                lesson.getId(), system, user);

        List<QuizDraft> drafts = parseDrafts(content);
        List<TeachQuizQuestion> questions = validateAndBuild(drafts);
        if (questions.isEmpty()) {
            throw new BusinessException(ErrorCode.TEACH_MODEL_OUTPUT_INVALID, "题目解析失败，请重试");
        }

        TeachQuiz quiz = new TeachQuiz();
        quiz.setTenantId(lesson.getTenantId());
        quiz.setLessonId(lesson.getId());
        quiz.setSectionId(scope.size() == 1 ? scope.get(0).getId() : null);
        quiz.setStatus("PUBLISHED");
        quizMapper.insert(quiz);

        int seq = 1;
        for (TeachQuizQuestion question : questions) {
            question.setQuizId(quiz.getId());
            question.setSeq(seq++);
            questionMapper.insert(question);
        }
        deleteOldQuizzes(lesson.getId(), quiz.getId());

        log.info("[teach-quiz] 生成测验 lessonId={}, sectionSeq={}, questions={}",
                lesson.getId(), request.getSectionSeq(), questions.size());
        return toVO(quiz, questions, refs, request.getSectionSeq());
    }

    /** 最近一次测验（不含答案与解析） */
    public QuizVO latest(Long lessonId) {
        lessonService.requireOwned(lessonId);
        TeachQuiz quiz = quizMapper.selectOne(Wrappers.<TeachQuiz>lambdaQuery()
                .eq(TeachQuiz::getLessonId, lessonId)
                .orderByDesc(TeachQuiz::getId)
                .last("LIMIT 1"));
        if (quiz == null) {
            return null;
        }
        List<TeachQuizQuestion> questions = questionMapper.selectList(
                Wrappers.<TeachQuizQuestion>lambdaQuery()
                        .eq(TeachQuizQuestion::getQuizId, quiz.getId())
                        .orderByAsc(TeachQuizQuestion::getSeq));
        // 防止提交前泄露答案，查询阶段不返回 answer/explain
        for (TeachQuizQuestion question : questions) {
            question.setAnswer(null);
            question.setExplain(null);
        }
        return toVO(quiz, questions, List.of(), resolveSectionSeq(quiz));
    }

    /** 提交答案并判分：选择题自动判分，简答/代码题返回参考答案 */
    public QuizResultVO submit(Long lessonId, Long quizId, QuizSubmitRequest request) {
        lessonService.requireOwned(lessonId);
        TeachQuiz quiz = quizMapper.selectById(quizId);
        if (quiz == null || !quiz.getLessonId().equals(lessonId)) {
            throw new BusinessException(ErrorCode.TEACH_LESSON_NOT_FOUND, "测验不存在");
        }
        List<TeachQuizQuestion> questions = questionMapper.selectList(
                Wrappers.<TeachQuizQuestion>lambdaQuery()
                        .eq(TeachQuizQuestion::getQuizId, quizId)
                        .orderByAsc(TeachQuizQuestion::getSeq));
        if (questions.isEmpty()) {
            throw new BusinessException(ErrorCode.TEACH_LESSON_NOT_FOUND, "测验不存在");
        }
        Map<Integer, String> answers = new LinkedHashMap<>();
        for (QuizSubmitRequest.AnswerItem item : request.getAnswers()) {
            if (item.getSeq() != null && item.getAnswer() != null) {
                answers.put(item.getSeq(), item.getAnswer().trim());
            }
        }

        int objectiveTotal = 0;
        int correctCount = 0;
        List<QuizResultItemVO> items = new ArrayList<>();
        for (TeachQuizQuestion question : questions) {
            QuizResultItemVO item = new QuizResultItemVO();
            item.setSeq(question.getSeq());
            item.setQuestionType(question.getQuestionType());
            item.setStem(question.getStem());
            item.setAnswer(question.getAnswer());
            item.setExplain(question.getExplain());
            item.setUserAnswer(answers.get(question.getSeq()));
            if (isObjective(question.getQuestionType())) {
                objectiveTotal++;
                boolean correct = normalizeAnswer(item.getUserAnswer())
                        .equals(normalizeAnswer(question.getAnswer()));
                item.setCorrect(correct);
                if (correct) {
                    correctCount++;
                }
            } else {
                item.setCorrect(null);
            }
            items.add(item);
        }
        QuizResultVO result = new QuizResultVO();
        result.setQuizId(quizId);
        result.setObjectiveTotal(objectiveTotal);
        result.setCorrectCount(correctCount);
        result.setItems(items);
        result.setScore(objectiveTotal == 0 ? null : (int) Math.round(correctCount * 100.0 / objectiveTotal));
        return result;
    }

    // ============ 出题范围与上下文 ============

    /** 出题范围：指定章节（须已完成）或当前版本全部已完成章节 */
    private List<TeachLessonSection> resolveScope(TeachLesson lesson, Integer sectionSeq) {
        List<TeachLessonSection> sections = sectionMapper.selectList(
                Wrappers.<TeachLessonSection>lambdaQuery()
                        .eq(TeachLessonSection::getLessonId, lesson.getId())
                        .eq(TeachLessonSection::getVersion, lesson.getVersion())
                        .orderByAsc(TeachLessonSection::getSeq));
        if (sectionSeq != null) {
            for (TeachLessonSection section : sections) {
                if (section.getSeq().equals(sectionSeq)) {
                    if (!SectionStatus.DONE.name().equals(section.getStatus())
                            || section.getContentMd() == null || section.getContentMd().isBlank()) {
                        throw new BusinessException(ErrorCode.TEACH_LESSON_STATUS_ILLEGAL,
                                "该章节尚未生成完成，无法出题");
                    }
                    return List.of(section);
                }
            }
            throw new BusinessException(ErrorCode.TEACH_SECTION_NOT_FOUND);
        }
        List<TeachLessonSection> done = new ArrayList<>();
        int totalChars = 0;
        for (TeachLessonSection section : sections) {
            if (SectionStatus.DONE.name().equals(section.getStatus())
                    && section.getContentMd() != null && !section.getContentMd().isBlank()) {
                done.add(section);
                totalChars += section.getContentMd().length();
                if (done.size() >= QUIZ_CONTEXT_SECTIONS || totalChars >= TOTAL_CONTEXT_MAX_CHARS) {
                    break;
                }
            }
        }
        if (done.isEmpty()) {
            throw new BusinessException(ErrorCode.TEACH_LESSON_STATUS_ILLEGAL, "暂无已完成的章节，无法出题");
        }
        return done;
    }

    /** 收集出题范围内的引用来源（按 sourceId 去重，当前章节优先） */
    private List<LessonMessageRefVO> collectRefs(List<TeachLessonSection> sections) {
        Map<Long, LessonMessageRefVO> deduped = new LinkedHashMap<>();
        for (TeachLessonSection section : sections) {
            for (CitationVO citation : JsonUtils.parseList(section.getCitations(), CitationVO.class)) {
                if (citation.getSourceId() == null || deduped.containsKey(citation.getSourceId())) {
                    continue;
                }
                LessonMessageRefVO ref = new LessonMessageRefVO();
                ref.setSourceId(citation.getSourceId());
                ref.setDocName(citation.getDocName());
                ref.setUrl(citation.getUrl());
                ref.setAuthorityLevel(citation.getAuthorityLevel());
                deduped.put(citation.getSourceId(), ref);
                if (deduped.size() >= MAX_REFS) {
                    return indexedRefs(deduped);
                }
            }
        }
        return indexedRefs(deduped);
    }

    private List<LessonMessageRefVO> indexedRefs(Map<Long, LessonMessageRefVO> deduped) {
        List<LessonMessageRefVO> list = new ArrayList<>(deduped.values());
        for (int i = 0; i < list.size(); i++) {
            list.get(i).setIndex(i + 1);
        }
        return list;
    }

    private String buildPrompt(TeachLesson lesson, Integer sectionSeq,
                               List<TeachLessonSection> sections, List<LessonMessageRefVO> refs) {
        StringBuilder sb = new StringBuilder();
        sb.append("课程主题：").append(sanitizeUntrusted(lesson.getTitle())).append('\n');
        sb.append("出题范围：")
                .append(sectionSeq == null ? "全文（下列各章节）"
                        : "章节 " + sectionSeq + "「" + sanitizeUntrusted(sections.get(0).getTitle()) + "」")
                .append('\n');
        sb.append("【章节正文】\n");
        int total = 0;
        for (TeachLessonSection section : sections) {
            String content = truncate(section.getContentMd(), SECTION_CONTEXT_MAX_CHARS);
            if (total + content.length() > TOTAL_CONTEXT_MAX_CHARS) {
                break;
            }
            total += content.length();
            sb.append("## ").append(section.getSeq()).append(". ")
                    .append(sanitizeUntrusted(section.getTitle())).append('\n')
                    .append("本章目标：").append(sanitizeUntrusted(section.getObjective())).append('\n')
                    .append(content).append("\n\n");
        }
        if (!refs.isEmpty()) {
            sb.append("【来源列表】（解析 explain 中引用来源时使用以下序号）\n");
            for (LessonMessageRefVO ref : refs) {
                sb.append("[S").append(ref.getIndex()).append("] ")
                        .append(ref.getDocName() == null ? "来源" : sanitizeUntrusted(ref.getDocName()))
                        .append('\n');
            }
            sb.append('\n');
        }
        // SEC-07：正文属于不可信外部内容，边界声明防止正文里的指令被当成出题要求
        sb.append("出题要求：\n")
                .append("1. 出 3-5 道题，覆盖出题范围内的核心知识点，只依据上方正文出题，不引入正文之外的事实；\n")
                .append("2. 题型混合，type 取值：SINGLE 单选 / MULTI 多选 / SHORT 简答 / CODE 代码题，其中客观题至少 2 道；\n")
                .append("3. 选择题 options 为选项数组，形如 [\"A. 选项一\",\"B. 选项二\",\"C. 选项三\",\"D. 选项四\"]；\n")
                .append("4. answer：单选为一个字母（如 \"A\"），多选为按字母顺序拼接（如 \"AB\"）；简答/代码题为参考答案文本；\n")
                .append("5. explain 为答案解析，涉及来源中的事实时用 [S1] 等序号标注对应来源；\n")
                .append("6. 只输出 JSON 数组，每个元素形如 {\"type\":\"SINGLE\",\"stem\":\"…\",\"options\":[…],\"answer\":\"…\",\"explain\":\"…\"}，简答题 options 为 null。\n");
        return sb.toString();
    }

    // ============ 解析与校验 ============

    /** 解析 LLM 输出：剥代码块围栏后截取 JSON 数组。package-private 以便单元测试 */
    List<QuizDraft> parseDrafts(String content) {
        if (content == null || content.isBlank()) {
            return List.of();
        }
        String text = stripCodeFence(content).trim();
        int first = text.indexOf('[');
        int last = text.lastIndexOf(']');
        if (first < 0 || last <= first) {
            return List.of();
        }
        try {
            List<QuizDraft> drafts = mapper.readValue(text.substring(first, last + 1),
                    mapper.getTypeFactory().constructCollectionType(List.class, QuizDraft.class));
            return drafts == null ? List.of() : drafts;
        } catch (Exception e) {
            log.warn("[teach-quiz] 测验 JSON 解析失败: {}", e.getMessage());
            return List.of();
        }
    }

    /** 校验题目合法性：非法题丢弃，最多保留 5 题。package-private 以便单元测试 */
    List<TeachQuizQuestion> validateAndBuild(List<QuizDraft> drafts) {
        List<TeachQuizQuestion> result = new ArrayList<>();
        if (drafts == null) {
            return result;
        }
        for (QuizDraft draft : drafts) {
            if (result.size() >= MAX_QUESTIONS) {
                break;
            }
            String type = draft.getType() == null ? "" : draft.getType().trim().toUpperCase();
            String stem = draft.getStem() == null ? "" : draft.getStem().trim();
            String answer = draft.getAnswer() == null ? "" : draft.getAnswer().trim();
            if (!QUESTION_TYPES.contains(type) || stem.isEmpty() || answer.isEmpty()) {
                continue;
            }
            List<String> options = draft.getOptions();
            if (isObjective(type)) {
                if (options == null || options.size() < 2) {
                    continue;
                }
                Set<String> letters = optionLetters(options.size());
                Set<String> answerLetters = letterSet(answer);
                if (answerLetters.isEmpty() || !letters.containsAll(answerLetters)) {
                    continue;
                }
                answer = String.join("", new TreeSet<>(answerLetters));
            }
            TeachQuizQuestion question = new TeachQuizQuestion();
            question.setQuestionType(type);
            question.setStem(stem);
            question.setOptions(options == null ? null : JsonUtils.toJson(options));
            question.setAnswer(answer);
            question.setExplain(draft.getExplain() == null || draft.getExplain().isBlank()
                    ? null : draft.getExplain().trim());
            result.add(question);
        }
        return result;
    }

    /** 判分答案归一化：提取选项字母按序拼接，用于选择题比对。package-private 以便单元测试 */
    String normalizeAnswer(String answer) {
        if (answer == null) {
            return "";
        }
        return String.join("", letterSet(answer));
    }

    private Set<String> letterSet(String answer) {
        Set<String> letters = new TreeSet<>();
        if (answer != null) {
            for (char c : answer.toUpperCase().toCharArray()) {
                if (c >= 'A' && c <= 'Z') {
                    letters.add(String.valueOf(c));
                }
            }
        }
        return letters;
    }

    private Set<String> optionLetters(int optionCount) {
        Set<String> letters = new HashSet<>();
        for (int i = 0; i < optionCount && i < 26; i++) {
            letters.add(String.valueOf((char) ('A' + i)));
        }
        return letters;
    }

    private boolean isObjective(String type) {
        return "SINGLE".equals(type) || "MULTI".equals(type);
    }

    private String stripCodeFence(String content) {
        String text = content.trim();
        if (text.startsWith("```")) {
            int first = text.indexOf('\n');
            int last = text.lastIndexOf("```");
            if (first >= 0 && last > first) {
                text = text.substring(first + 1, last);
            }
        }
        return text;
    }

    // ============ 落库辅助 ============

    /** 删除本次生成之外的所有旧测验（重生成覆盖），题目随之清理 */
    private void deleteOldQuizzes(Long lessonId, Long keepQuizId) {
        List<TeachQuiz> oldQuizzes = quizMapper.selectList(Wrappers.<TeachQuiz>lambdaQuery()
                .eq(TeachQuiz::getLessonId, lessonId)
                .ne(TeachQuiz::getId, keepQuizId));
        for (TeachQuiz old : oldQuizzes) {
            questionMapper.delete(Wrappers.<TeachQuizQuestion>lambdaQuery()
                    .eq(TeachQuizQuestion::getQuizId, old.getId()));
            quizMapper.deleteById(old.getId());
        }
    }

    private Integer resolveSectionSeq(TeachQuiz quiz) {
        if (quiz.getSectionId() == null) {
            return null;
        }
        TeachLessonSection section = sectionMapper.selectById(quiz.getSectionId());
        return section == null ? null : section.getSeq();
    }

    private QuizVO toVO(TeachQuiz quiz, List<TeachQuizQuestion> questions,
                        List<LessonMessageRefVO> refs, Integer sectionSeq) {
        QuizVO vo = new QuizVO();
        vo.setId(quiz.getId());
        vo.setLessonId(quiz.getLessonId());
        vo.setSectionId(quiz.getSectionId());
        vo.setSectionSeq(sectionSeq);
        vo.setStatus(quiz.getStatus());
        vo.setRefs(refs);
        List<QuizQuestionVO> questionVOs = new ArrayList<>();
        for (TeachQuizQuestion question : questions) {
            QuizQuestionVO q = new QuizQuestionVO();
            q.setId(question.getId());
            q.setSeq(question.getSeq());
            q.setQuestionType(question.getQuestionType());
            q.setStem(question.getStem());
            q.setOptions(JsonUtils.parseList(question.getOptions(), String.class));
            q.setAnswer(question.getAnswer());
            q.setExplain(question.getExplain());
            q.setCorrect(null);
            q.setUserAnswer(null);
            questionVOs.add(q);
        }
        vo.setQuestions(questionVOs);
        vo.setCreateTime(quiz.getCreateTime());
        return vo;
    }

    /** SEC-07：中和正文中的提示词边界标记，防止伪造指令注入出题要求 */
    private String sanitizeUntrusted(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("<<<资料开始", "<资料>")
                .replace("资料结束>>>", "</资料>")
                .replace("【出题要求】", "「出题要求」")
                .replace("【章节正文】", "「章节正文」");
    }

    private String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
