-- ============================================================================
-- WiseBase S4 增量迁移脚本
-- 适用：已按 01_schema.sql 建过库、需要补齐 S4 新增列的存量环境
-- 说明：01_schema.sql 是全量建表脚本（含该列），本脚本用于存量库原地升级。
--       新环境直接执行 01_schema.sql 即可，无需本脚本。
-- 用法：mysql -uroot -p123456 < sql/03_migration_s4.sql
-- ============================================================================

USE wisebase;

-- 1. user.status：用户启用/禁用（S4#44）
--    历史用户默认启用；禁用后登录与 /api/auth/me 均返回 USER_DISABLED
ALTER TABLE `user`
    ADD COLUMN `status` TINYINT NOT NULL DEFAULT 1 COMMENT '状态：1启用 0禁用' AFTER `role`;
