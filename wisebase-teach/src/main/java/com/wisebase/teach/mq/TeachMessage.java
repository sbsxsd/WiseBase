package com.wisebase.teach.mq;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** MQ 消息体（JSON） */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TeachMessage {

    private Long jobId;
    private String jobType;
    private Long goalId;
    private Long planId;
    private Long lessonId;
    private Long sectionId;
    private Integer seq;
    private Integer version;
    private Long tenantId;
    private Long userId;
    /** RENDER 触发原因：ALL_DONE / SECTION_RETRY / SUPPLEMENT */
    private String reason;
}
