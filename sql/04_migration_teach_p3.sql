-- ============================================================================
-- WiseBase 教学知识库 P3 增量迁移脚本
-- 适用：已执行过 03_migration_teach.sql 的存量库，原地升级 P3 新增列
-- 说明：新环境直接执行 03_migration_teach.sql（新表定义已含该列）+ 本脚本即可；
--       列已存在时执行会报 Duplicate column，属预期行为。
-- 用法：mysql -uroot -p123456 < sql/04_migration_teach_p3.sql
-- ============================================================================

USE wisebase;

SET NAMES utf8mb4;

-- 三档讲解（详细/标准/速读）：
-- 标准档由前端确定性抽取正文骨架，不占存储；
-- 速读档要点摘要按章惰性生成（首次切到速读档时调 LLM），落库到 summary_md，
-- 为空的章节不消耗 Token；版本复制（单章重生成/沉淀补充章节）需随章节拷贝。
ALTER TABLE `teach_lesson_section`
    ADD COLUMN `summary_md` TEXT DEFAULT NULL COMMENT '速读档要点摘要（Markdown，惰性生成）' AFTER `content_html`;
