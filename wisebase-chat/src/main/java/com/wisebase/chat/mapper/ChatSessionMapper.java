package com.wisebase.chat.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wisebase.chat.entity.ChatSession;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 会话 Mapper。
 *
 * <p>计数与标题用原子 SQL 而非 MP 的 updateById：并发提问时读-改-写会互相覆盖
 * （计数少计、标题后写覆盖前写），这里交给数据库做原子累加与条件更新。
 */
public interface ChatSessionMapper extends BaseMapper<ChatSession> {

    /** 原子累加消息数（不读旧值，避免并发丢失更新） */
    @Update("UPDATE chat_session SET message_count = message_count + #{delta}, update_time = NOW() "
            + "WHERE id = #{sessionId} AND deleted = 0")
    int increaseMessageCount(@Param("sessionId") Long sessionId, @Param("delta") int delta);

    /** 仅当标题为空时写入（首条消息摘要），并发下先写入者生效 */
    @Update("UPDATE chat_session SET title = #{title}, update_time = NOW() "
            + "WHERE id = #{sessionId} AND deleted = 0 AND (title IS NULL OR title = '')")
    int updateTitleIfBlank(@Param("sessionId") Long sessionId, @Param("title") String title);
}
