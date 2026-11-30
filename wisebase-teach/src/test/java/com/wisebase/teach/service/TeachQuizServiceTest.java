package com.wisebase.teach.service;

import com.wisebase.teach.dto.QuizDraft;
import com.wisebase.teach.entity.TeachQuizQuestion;
import com.wisebase.teach.mapper.TeachLessonMapper;
import com.wisebase.teach.mapper.TeachLessonSectionMapper;
import com.wisebase.teach.mapper.TeachQuizMapper;
import com.wisebase.teach.mapper.TeachQuizQuestionMapper;
import com.wisebase.teach.util.JsonUtils;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * 随堂测验纯逻辑回归：LLM JSON 解析、题目校验、答案归一化判分。
 */
class TeachQuizServiceTest {

    private final TeachLessonMapper lessonMapper = mock(TeachLessonMapper.class);
    private final TeachLessonSectionMapper sectionMapper = mock(TeachLessonSectionMapper.class);
    private final TeachQuizMapper quizMapper = mock(TeachQuizMapper.class);
    private final TeachQuizQuestionMapper questionMapper = mock(TeachQuizQuestionMapper.class);

    private final TeachQuizService service = new TeachQuizService(
            mock(TeachLessonService.class), lessonMapper, sectionMapper,
            quizMapper, questionMapper, mock(LlmService.class));

    @Test
    void parseDraftsHandlesFenceAndPrefix() {
        String content = "以下是题目：\n```json\n"
                + "[{\"type\":\"SINGLE\",\"stem\":\"…\",\"options\":[\"A. x\",\"B. y\"],\"answer\":\"A\",\"explain\":\"…\"}]"
                + "\n```";
        List<QuizDraft> drafts = service.parseDrafts(content);
        assertEquals(1, drafts.size());
        assertEquals("SINGLE", drafts.get(0).getType());
    }

    @Test
    void parseDraftsReturnsEmptyOnInvalid() {
        assertTrue(service.parseDrafts(null).isEmpty());
        assertTrue(service.parseDrafts("").isEmpty());
        assertTrue(service.parseDrafts("这不是 JSON").isEmpty());
        // 未知字段被忽略后得到空草稿，题型缺失由 validateAndBuild 兜底过滤
        List<QuizDraft> drafts = service.parseDrafts("[{\"bad\":1}]");
        assertEquals(1, drafts.size());
        assertTrue(service.validateAndBuild(drafts).isEmpty());
    }

    @Test
    void validateFiltersIllegalQuestions() {
        List<QuizDraft> drafts = new ArrayList<>();
        drafts.add(draft("SINGLE", "单选题干", List.of("A. x", "B. y"), "A", "解析"));
        drafts.add(draft("SINGLE", "缺选项", null, "A", null));
        drafts.add(draft("SINGLE", "答案越界", List.of("A. x", "B. y"), "E", null));
        drafts.add(draft("TRUE", "非法题型", List.of("A. x", "B. y"), "A", null));
        drafts.add(draft("MULTI", "多选题干", List.of("A. x", "B. y", "C. z"), "b,a", null));
        drafts.add(draft("SHORT", "简答题干", null, "参考答案", "[S1] 来源解析"));
        drafts.add(draft("CODE", "代码题干", List.of(), "print(1)", null));

        List<TeachQuizQuestion> questions = service.validateAndBuild(drafts);
        assertEquals(4, questions.size(), "缺选项/答案越界/非法题型被过滤");
        assertEquals("A", questions.get(0).getAnswer());
        assertEquals("AB", questions.get(1).getAnswer(), "多选答案按字母顺序归一化");
        assertNull(questions.get(2).getOptions(), "简答题选项为空");
        assertEquals("[S1] 来源解析", questions.get(2).getExplain());
        assertEquals("print(1)", questions.get(3).getAnswer());
    }

    @Test
    void validateCapsAtFive() {
        List<QuizDraft> drafts = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            drafts.add(draft("SINGLE", "题干" + i, List.of("A. x", "B. y"), "A", null));
        }
        assertEquals(5, service.validateAndBuild(drafts).size());
    }

    @Test
    void normalizeAnswerExtractsLettersInOrder() {
        assertEquals("AB", service.normalizeAnswer("a,b"));
        assertEquals("AB", service.normalizeAnswer("A B"));
        assertEquals("BC", service.normalizeAnswer("CB"));
        assertEquals("", service.normalizeAnswer(null));
        assertEquals("", service.normalizeAnswer("1、2"));
    }

    @Test
    void normalizeAnswerIgnoresNonLetterNoise() {
        assertEquals("A", service.normalizeAnswer("A. "));
        assertEquals("AC", service.normalizeAnswer("C;a"));
    }

    @Test
    void parseDraftsToleratesTrailingText() {
        String content = "[{\"type\":\"SHORT\",\"stem\":\"s\",\"answer\":\"a\"}] 解释说明";
        List<QuizDraft> drafts = service.parseDrafts(content);
        assertEquals(1, drafts.size());
    }

    private QuizDraft draft(String type, String stem, List<String> options, String answer, String explain) {
        QuizDraft draft = new QuizDraft();
        draft.setType(type);
        draft.setStem(stem);
        draft.setOptions(options);
        draft.setAnswer(answer);
        draft.setExplain(explain);
        return draft;
    }
}
