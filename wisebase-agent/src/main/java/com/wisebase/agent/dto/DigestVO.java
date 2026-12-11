package com.wisebase.agent.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 每日简报返回体
 */
public record DigestVO(Long id,
                       LocalDate digestDate,
                       Long kbId,
                       String content,
                       List<String> sources,
                       LocalDateTime createTime) {
}
