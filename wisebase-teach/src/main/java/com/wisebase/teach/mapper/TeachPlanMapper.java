package com.wisebase.teach.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.wisebase.teach.entity.TeachPlan;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/** 学习路线 Mapper */
@Mapper
public interface TeachPlanMapper extends BaseMapper<TeachPlan> {

    /**
     * 规划结果落库（带版本守卫）：重复/过期消息或重规划竞态时返回 0，调用方丢弃结果。
     */
    @Update("UPDATE teach_plan SET title = #{title}, summary = #{summary}, "
            + "stage_count = #{stageCount}, item_count = #{itemCount}, update_time = NOW() "
            + "WHERE id = #{planId} AND version = #{version} AND deleted = 0")
    int saveGeneration(@Param("planId") Long planId, @Param("version") Integer version,
                       @Param("title") String title, @Param("summary") String summary,
                       @Param("stageCount") int stageCount, @Param("itemCount") int itemCount);

    /** CAS 状态流转：状态不匹配返回 0 行，实现确认/删除等操作的幂等 */
    @Update("UPDATE teach_plan SET status = #{target}, update_time = NOW() "
            + "WHERE id = #{planId} AND status = #{expect} AND deleted = 0")
    int casUpdateStatus(@Param("planId") Long planId, @Param("expect") String expect,
                        @Param("target") String target);
}
