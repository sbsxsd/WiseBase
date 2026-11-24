package com.wisebase.teach.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wisebase.teach.entity.TeachLessonCitation;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 章节引用 Mapper */
public interface TeachLessonCitationMapper extends BaseMapper<TeachLessonCitation> {

    /** 当前版本引用标记总数 */
    @Select("SELECT COUNT(*) FROM teach_lesson_citation c "
            + "JOIN teach_lesson_section s ON c.section_id = s.id "
            + "WHERE c.lesson_id = #{lessonId} AND s.version = #{version}")
    int countByLessonVersion(@Param("lessonId") Long lessonId, @Param("version") Integer version);

    /** 当前版本去重来源数 */
    @Select("SELECT COUNT(DISTINCT c.source_id) FROM teach_lesson_citation c "
            + "JOIN teach_lesson_section s ON c.section_id = s.id "
            + "WHERE c.lesson_id = #{lessonId} AND s.version = #{version}")
    int countDistinctSources(@Param("lessonId") Long lessonId, @Param("version") Integer version);
}
