-- ============================================================================
-- WiseBase W8 增量迁移脚本
-- 适用：已按 01_schema.sql 建过库、需要补齐 W8 新增列的存量环境
-- 说明：01_schema.sql 是全量建表脚本（含这些列），本脚本用于存量库原地升级。
--       新环境直接执行 01_schema.sql 即可，无需本脚本。
-- 用法：mysql -uroot -p123456 < sql/02_migration_w8.sql
-- ============================================================================

USE wisebase;

-- 1. knowledge_base.owner_id：owner 维度隔离（PRIVATE 仅创建者可见可管理）
--    历史数据 DEFAULT 0 = 归 ADMIN 管理
ALTER TABLE knowledge_base
    ADD COLUMN `owner_id` BIGINT NOT NULL DEFAULT 0 COMMENT '创建者用户ID（0=历史数据，仅 ADMIN 可管理）' AFTER `tenant_id`,
    ADD KEY `idx_owner` (`owner_id`, `deleted`);

-- 2. kb_chunk.content_hash：Embedding 内容 hash 缓存键（重跑/重试零外呼）
--    存量数据为 NULL，索引阶段会回填；对账补齐也会按内容重新计算
ALTER TABLE kb_chunk
    ADD COLUMN `content_hash` CHAR(64) DEFAULT NULL COMMENT '切片内容SHA-256(Embedding缓存键,存量数据为NULL)' AFTER `vector_id`,
    ADD KEY `idx_content_hash` (`content_hash`);

-- 3. kb_document.version：索引版本（重建索引避免检索空窗）；01_schema 已含，此处幂等兜底
--    若已存在会报错，可忽略或自行注释
-- ALTER TABLE kb_document ADD COLUMN `version` INT NOT NULL DEFAULT 1 COMMENT '重建索引自增版本' AFTER `retry_count`;
