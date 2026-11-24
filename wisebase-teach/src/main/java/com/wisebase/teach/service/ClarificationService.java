package com.wisebase.teach.service;

import com.wisebase.teach.dto.ClarifyQuestion;
import com.wisebase.teach.entity.TeachGoal;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * P0 澄清策略：确定性槽位补齐，不依赖 LLM。
 *
 * <p>后续可替换为 LLM + JSON Schema 的结构化澄清，接口保持不变。
 */
@Service
public class ClarificationService {

    private static final String SUBJECT = "subject";
    private static final String TOPIC = "topic";
    private static final String LEVEL = "learner_level";
    private static final String PURPOSE = "purpose";
    private static final String TIME = "time_budget";

    /** 本轮最多 3 个问题 */
    public List<ClarifyQuestion> nextQuestions(TeachGoal goal) {
        List<ClarifyQuestion> list = new ArrayList<>();
        if (isBlank(goal.getSubject())) {
            list.add(question(SUBJECT, "你主要想学哪个方向？", new String[][]{
                    {"计算机基础", "computer"}, {"人工智能", "ai"},
                    {"编程语言", "language"}, {"后端开发", "backend"}
            }));
        }
        if (isBlank(goal.getLearnerLevel())) {
            list.add(question(LEVEL, "你目前的编程基础是？", new String[][]{
                    {"零基础", "ZERO"}, {"会一点语法", "BEGINNER"},
                    {"有项目经验", "INTERMEDIATE"}, {"进阶", "ADVANCED"}
            }));
        }
        if (isBlank(goal.getPurpose())) {
            list.add(question(PURPOSE, "你学习这个主题的目的是？", new String[][]{
                    {"入门了解", "LEARN"}, {"准备面试", "INTERVIEW"},
                    {"做项目", "PROJECT"}, {"转行", "TRANSITION"}
            }));
        }
        if (list.size() < 3 && isBlank(goal.getTimeBudget())) {
            list.add(question(TIME, "每周大概能投入多少时间？", new String[][]{
                    {"每周 5 小时", "5h"}, {"每周 10 小时", "10h"}, {"每周 20 小时以上", "20h+"}
            }));
        }
        if (list.size() < 3 && isBlank(goal.getTopic())) {
            ClarifyQuestion q = new ClarifyQuestion();
            q.setKey(TOPIC);
            q.setQuestion("具体想学哪个知识点或技术？可以直接输入，例如“Python 基础”“机器学习入门”。");
            q.setOptions(new ArrayList<>());
            q.setAllowSkip(true);
            list.add(q);
        }
        return list.size() > 3 ? list.subList(0, 3) : list;
    }

    public int clarity(TeachGoal goal) {
        int score = 0;
        if (!isBlank(goal.getSubject())) {
            score += 15;
        }
        if (!isBlank(goal.getTopic())) {
            score += 15;
        }
        if (!isBlank(goal.getLearnerLevel())) {
            score += 30;
        }
        if (!isBlank(goal.getPurpose())) {
            score += 25;
        }
        if (!isBlank(goal.getTimeBudget())) {
            score += 15;
        }
        return Math.min(100, score);
    }

    public String assumption(TeachGoal goal) {
        String level = isBlank(goal.getLearnerLevel()) ? "零基础" : goal.getLearnerLevel();
        String time = isBlank(goal.getTimeBudget()) ? "未指定时间" : goal.getTimeBudget();
        return "按 " + level + "、" + time + "、中文输出生成；后续可在大纲页调整。";
    }

    private ClarifyQuestion question(String key, String text, String[][] options) {
        ClarifyQuestion q = new ClarifyQuestion();
        q.setKey(key);
        q.setQuestion(text);
        List<ClarifyQuestion.Option> list = new ArrayList<>();
        for (String[] option : options) {
            list.add(new ClarifyQuestion.Option(option[0], option[1]));
        }
        q.setOptions(list);
        q.setAllowSkip(true);
        return q;
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
