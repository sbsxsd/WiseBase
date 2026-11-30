package com.wisebase.teach.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

/** 提交测验答案请求 */
@Data
public class QuizSubmitRequest {

    @Valid
    @NotEmpty(message = "答案不能为空")
    private List<AnswerItem> answers;

    @Data
    public static class AnswerItem {

        @jakarta.validation.constraints.NotNull(message = "题号不能为空")
        private Integer seq;

        @NotBlank(message = "答案不能为空")
        private String answer;
    }
}
