package com.wisebase.teach.dto;

import lombok.Data;

/** 判分结果条目 */
@Data
public class QuizResultItemVO {

    private Integer seq;
    private String questionType;
    private String stem;
    /** 用户答案（多选为按字母顺序拼接的字符串） */
    private String userAnswer;
    /** 参考答案 */
    private String answer;
    /** 解析，可含 [Sn] 来源序号 */
    private String explain;
    /** true 正确 / false 错误 / null 无法自动判分（简答、代码题） */
    private Boolean correct;
}
