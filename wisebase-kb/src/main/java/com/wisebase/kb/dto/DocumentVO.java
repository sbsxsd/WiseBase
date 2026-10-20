package com.wisebase.kb.dto;

import com.wisebase.kb.entity.KbDocument;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 文档返回体
 */
@Data
public class DocumentVO {

    private Long id;
    private Long kbId;
    private String docName;
    private String docType;
    private Long fileSize;
    private String status;
    private String failReason;
    private Integer chunkCount;
    private Integer retryCount;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    public static DocumentVO from(KbDocument entity) {
        DocumentVO vo = new DocumentVO();
        vo.setId(entity.getId());
        vo.setKbId(entity.getKbId());
        vo.setDocName(entity.getDocName());
        vo.setDocType(entity.getDocType() == null ? null : entity.getDocType().getValue());
        vo.setFileSize(entity.getFileSize());
        vo.setStatus(entity.getStatus() == null ? null : entity.getStatus().getValue());
        vo.setFailReason(entity.getFailReason());
        vo.setChunkCount(entity.getChunkCount());
        vo.setRetryCount(entity.getRetryCount());
        vo.setCreateTime(entity.getCreateTime());
        vo.setUpdateTime(entity.getUpdateTime());
        return vo;
    }
}
