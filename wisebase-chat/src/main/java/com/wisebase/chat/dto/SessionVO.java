package com.wisebase.chat.dto;

import com.wisebase.chat.entity.ChatSession;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 会话列表/详情条目
 */
@Data
public class SessionVO {

    private Long id;

    private Long kbId;

    private String title;

    private Integer messageCount;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    public static SessionVO from(ChatSession session) {
        SessionVO vo = new SessionVO();
        vo.setId(session.getId());
        vo.setKbId(session.getKbId());
        vo.setTitle(session.getTitle());
        vo.setMessageCount(session.getMessageCount());
        vo.setCreateTime(session.getCreateTime());
        vo.setUpdateTime(session.getUpdateTime());
        return vo;
    }
}
