package com.wisebase.teach.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wisebase.teach.entity.TeachLessonSection;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 讲解文档章节 Mapper。
 *
 * <p>状态推进全部使用条件更新（CAS）：重复消息、取消、版本切换时只有第一个
 * 满足前置状态的更新能成功，调用方据影响行数决定是否继续。
 */
public interface TeachLessonSectionMapper extends BaseMapper<TeachLessonSection> {

    /** 抢占章节：只有 PENDING/FAILED 能进入 RESEARCHING */
    @Update("UPDATE teach_lesson_section SET status = 'RESEARCHING', error = NULL "
            + "WHERE id = #{sectionId} AND version = #{version} AND status IN ('PENDING','FAILED')")
    int claim(@Param("sectionId") Long sectionId, @Param("version") Integer version);

    /** 章节成功：只有仍在处理中的章节能落库，取消/版本变更后返回 0 */
    @Update("UPDATE teach_lesson_section SET content_md = #{contentMd}, content_html = #{contentHtml}, "
            + "citations = #{citations}, status = 'DONE', error = NULL, "
            + "token_in = #{tokenIn}, token_out = #{tokenOut}, gen_ms = #{genMs} "
            + "WHERE id = #{sectionId} AND version = #{version} "
            + "AND status IN ('RESEARCHING','GENERATING','REVIEWING')")
    int complete(@Param("sectionId") Long sectionId, @Param("version") Integer version,
                 @Param("contentMd") String contentMd, @Param("contentHtml") String contentHtml,
                 @Param("citations") String citations, @Param("tokenIn") Integer tokenIn,
                 @Param("tokenOut") Integer tokenOut, @Param("genMs") Integer genMs);

    /** 章节失败：同样只在处理中生效 */
    @Update("UPDATE teach_lesson_section SET status = 'FAILED', error = #{error}, gen_ms = #{genMs} "
            + "WHERE id = #{sectionId} AND version = #{version} "
            + "AND status IN ('RESEARCHING','GENERATING','REVIEWING')")
    int fail(@Param("sectionId") Long sectionId, @Param("version") Integer version,
             @Param("error") String error, @Param("genMs") Integer genMs);

    /** 取消任务时把未完成章节置为 SKIPPED，晚到的生成结果无法再落库 */
    @Update("UPDATE teach_lesson_section SET status = 'SKIPPED', error = #{reason} "
            + "WHERE lesson_id = #{lessonId} AND version = #{version} "
            + "AND status IN ('PENDING','RESEARCHING','GENERATING','REVIEWING')")
    int skipUnfinished(@Param("lessonId") Long lessonId, @Param("version") Integer version,
                       @Param("reason") String reason);

    /** 重试：把失败/被取消的章节恢复为待生成 */
    @Update("UPDATE teach_lesson_section SET status = 'PENDING', error = NULL "
            + "WHERE id = #{sectionId} AND version = #{version} AND status IN ('FAILED','SKIPPED')")
    int resetForRetry(@Param("sectionId") Long sectionId, @Param("version") Integer version);
}
