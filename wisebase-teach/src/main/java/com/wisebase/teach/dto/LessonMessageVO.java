package com.wisebase.teach.dto;

import com.wisebase.teach.entity.TeachLessonMessage;
import com.wisebase.teach.util.JsonUtils;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/** 课中问答消息 VO（历史返回与 SSE done 事件共用） */
@Data
public class LessonMessageVO {

    private Long id;
    /** USER / ASSISTANT */
    private String role;
    private Long sectionId;
    private String content;
    private List<LessonMessageRefVO> refs;
    private String model;
    private Integer tokenIn;
    private Integer tokenOut;
    private Integer latencyMs;
    private Integer feedback;
    private LocalDateTime createTime;

    public static LessonMessageVO from(TeachLessonMessage entity) {
        LessonMessageVO vo = new LessonMessageVO();
        vo.setId(entity.getId());
        vo.setRole(entity.getRole());
        vo.setSectionId(entity.getSectionId());
        vo.setContent(entity.getContent());
        vo.setRefs(JsonUtils.parseList(entity.getRefs(), LessonMessageRefVO.class));
        vo.setModel(entity.getModel());
        vo.setTokenIn(entity.getTokenIn());
        vo.setTokenOut(entity.getTokenOut());
        vo.setLatencyMs(entity.getLatencyMs());
        vo.setFeedback(entity.getFeedback());
        vo.setCreateTime(entity.getCreateTime());
        return vo;
    }
}
