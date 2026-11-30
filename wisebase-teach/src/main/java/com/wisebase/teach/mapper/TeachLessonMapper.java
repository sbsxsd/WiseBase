package com.wisebase.teach.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wisebase.teach.entity.TeachLesson;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 讲解文档 Mapper。
 *
 * <p>所有状态推进与计数都带 version 与状态条件：取消（CANCELED）后任何
 * 晚到的生成/渲染结果都无法写回文档，重试通过条件恢复避免污染新版本。
 */
public interface TeachLessonMapper extends BaseMapper<TeachLesson> {

    /**
     * 保存大纲并推进到 OUTLINE_READY。
     *
     * <p>仅当版本匹配且文档未取消时生效；文档被取消时返回 0，
     * 消费方据此丢弃大纲结果。
     */
    @Update("UPDATE teach_lesson SET title = #{title}, summary = #{summary}, outline = #{outline}, "
            + "section_count = #{sectionCount}, status = 'OUTLINE_READY', update_time = NOW() "
            + "WHERE id = #{lessonId} AND version = #{version} AND status <> 'CANCELED' AND deleted = 0")
    int saveOutline(@Param("lessonId") Long lessonId,
                    @Param("version") Integer version,
                    @Param("title") String title,
                    @Param("summary") String summary,
                    @Param("outline") String outline,
                    @Param("sectionCount") int sectionCount);

    /** 进入渲染态：仅 QUEUED/生成中 可推进，取消/终态文档不会进入渲染 */
    @Update("UPDATE teach_lesson SET status = 'RENDERING', update_time = NOW() "
            + "WHERE id = #{lessonId} AND version = #{version} "
            + "AND status IN ('QUEUED','GENERATING','REVIEWING') AND deleted = 0")
    int markRendering(@Param("lessonId") Long lessonId, @Param("version") Integer version);

    /** 路线课时自动链路：大纲就绪后免人工确认（OUTLINE_READY → CONFIRMED），幂等 CAS */
    @Update("UPDATE teach_lesson SET status = 'CONFIRMED', update_time = NOW() "
            + "WHERE id = #{lessonId} AND version = #{version} "
            + "AND status = 'OUTLINE_READY' AND deleted = 0")
    int confirmOutline(@Param("lessonId") Long lessonId, @Param("version") Integer version);

    /**
     * 渲染收口：写入终态与统计；仅 RENDERING 可收口，取消后返回 0。
     */
    @Update("UPDATE teach_lesson SET status = #{status}, html_size = #{htmlSize}, "
            + "word_count = #{wordCount}, source_count = #{sourceCount}, "
            + "citation_count = #{citationCount}, gen_ms = #{genMs}, update_time = NOW() "
            + "WHERE id = #{lessonId} AND version = #{version} AND status = 'RENDERING' AND deleted = 0")
    int finishRender(@Param("lessonId") Long lessonId,
                     @Param("version") Integer version,
                     @Param("status") String status,
                     @Param("htmlSize") long htmlSize,
                     @Param("wordCount") int wordCount,
                     @Param("sourceCount") int sourceCount,
                     @Param("citationCount") int citationCount,
                     @Param("genMs") int genMs);

    /** 状态推进：文档未被取消时才允许写回（用于失败收口） */
    @Update("UPDATE teach_lesson SET status = #{to}, update_time = NOW() "
            + "WHERE id = #{lessonId} AND version = #{version} "
            + "AND status <> 'CANCELED' AND deleted = 0")
    int updateStatusIfNotCanceled(@Param("lessonId") Long lessonId,
                                  @Param("version") Integer version,
                                  @Param("to") String to);

    /** 取消任务联动：进行中（QUEUED/PLANNING/GENERATING/REVIEWING/RENDERING）的文档置为 CANCELED */
    @Update("UPDATE teach_lesson SET status = 'CANCELED', update_time = NOW() "
            + "WHERE id = #{lessonId} AND status IN ('QUEUED','PLANNING','GENERATING','REVIEWING','RENDERING') "
            + "AND deleted = 0")
    int cancelIfActive(@Param("lessonId") Long lessonId);

    /** 重试恢复：FAILED/CANCELED/PARTIAL 回到 QUEUED（仅当版本仍匹配） */
    @Update("UPDATE teach_lesson SET status = 'QUEUED', update_time = NOW() "
            + "WHERE id = #{lessonId} AND version = #{version} "
            + "AND status IN ('FAILED','CANCELED','PARTIAL') AND deleted = 0")
    int reactivateForRetry(@Param("lessonId") Long lessonId, @Param("version") Integer version);

    /** 累加本版本 Token 消耗 */
    @Update("UPDATE teach_lesson SET token_used = token_used + #{tokens}, update_time = NOW() "
            + "WHERE id = #{lessonId} AND version = #{version} AND deleted = 0")
    int addTokenUsed(@Param("lessonId") Long lessonId,
                     @Param("version") Integer version,
                     @Param("tokens") long tokens);

    /** 已完成章节数 +1（按版本） */
    @Update("UPDATE teach_lesson SET done_section_count = done_section_count + 1, update_time = NOW() "
            + "WHERE id = #{lessonId} AND version = #{version} AND deleted = 0")
    int incrementDoneSectionCount(@Param("lessonId") Long lessonId, @Param("version") Integer version);

    /** 未完成章节数（非 DONE/SKIPPED 即未完成），用于判断是否可以收口投递渲染 */
    @Select("SELECT COUNT(*) FROM teach_lesson_section "
            + "WHERE lesson_id = #{lessonId} AND version = #{version} "
            + "AND status NOT IN ('DONE','SKIPPED')")
    int countUnfinishedSections(@Param("lessonId") Long lessonId, @Param("version") Integer version);

    /** 只更新阅读进度字段，避免整实体回写覆盖 MQ 线程写入的生成状态 */
    @Update("UPDATE teach_lesson SET read_progress = #{progress}, learn_status = #{learnStatus}, "
            + "last_read_at = #{lastReadAt}, completed_at = #{completedAt}, update_time = NOW() "
            + "WHERE id = #{lessonId} AND deleted = 0")
    int updateReadProgress(@Param("lessonId") Long lessonId,
                           @Param("progress") int progress,
                           @Param("learnStatus") String learnStatus,
                           @Param("lastReadAt") LocalDateTime lastReadAt,
                           @Param("completedAt") LocalDateTime completedAt);
}
