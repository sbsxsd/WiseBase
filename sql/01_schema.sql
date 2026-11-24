-- =====================================================================
-- WiseBase 初始化建表脚本
-- 执行方式：MySQL 容器首次启动自动执行（挂载至 /docker-entrypoint-initdb.d）
--          或手动：mysql -uroot -proot wisebase < sql/01_schema.sql
-- 字符集：utf8mb4 / 排序规则：utf8mb4_unicode_ci
-- =====================================================================

CREATE DATABASE IF NOT EXISTS `wisebase`
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_unicode_ci;

USE `wisebase`;

-- =====================================================================
-- 1. 租户表
-- =====================================================================
DROP TABLE IF EXISTS `tenant`;
CREATE TABLE `tenant` (
    `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `name`          VARCHAR(64)  NOT NULL COMMENT '租户名称',
    `quota_storage` BIGINT       NOT NULL DEFAULT 1073741824 COMMENT '存储配额(字节)，默认1GB',
    `quota_token`   BIGINT       NOT NULL DEFAULT 1000000 COMMENT '月Token配额，默认100万',
    `used_token`    BIGINT       NOT NULL DEFAULT 0 COMMENT '本月已用Token',
    `status`        TINYINT      NOT NULL DEFAULT 1 COMMENT '状态：1启用 0禁用',
    `create_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`       TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0未删除 1已删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_name` (`name`, `deleted`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '租户表';

-- 默认租户（个人版），id 固定为 1，注册时兜底使用
INSERT INTO `tenant` (`id`, `name`, `quota_storage`, `quota_token`, `used_token`, `status`)
VALUES (1, '个人版租户', 1073741824, 1000000, 0, 1);

-- =====================================================================
-- 2. 用户表
-- =====================================================================
DROP TABLE IF EXISTS `user`;
CREATE TABLE `user` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `tenant_id`   BIGINT       NOT NULL COMMENT '所属租户ID',
    `username`    VARCHAR(32)  NOT NULL COMMENT '用户名',
    `password`    VARCHAR(100) NOT NULL COMMENT '密码(BCrypt)',
    `nickname`    VARCHAR(64)  DEFAULT NULL COMMENT '昵称',
    `role`        VARCHAR(20)  NOT NULL DEFAULT 'USER' COMMENT '角色：ADMIN/USER',
    `status`      TINYINT      NOT NULL DEFAULT 1 COMMENT '状态：1启用 0禁用',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0未删除 1已删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_tenant_username` (`tenant_id`, `username`, `deleted`),
    KEY `idx_tenant` (`tenant_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '用户表';

-- =====================================================================
-- 3. 知识库表
-- =====================================================================
DROP TABLE IF EXISTS `knowledge_base`;
CREATE TABLE `knowledge_base` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `tenant_id`       BIGINT       NOT NULL COMMENT '所属租户ID',
    `owner_id`        BIGINT       NOT NULL DEFAULT 0 COMMENT '创建者用户ID（0=历史数据，仅 ADMIN 可管理）',
    `name`            VARCHAR(64)  NOT NULL COMMENT '知识库名称',
    `description`     VARCHAR(512) DEFAULT NULL COMMENT '描述',
    `embedding_model` VARCHAR(64)  NOT NULL DEFAULT 'BAAI/bge-m3' COMMENT '向量模型',
    `slice_strategy`  VARCHAR(20)  NOT NULL DEFAULT 'RECURSIVE' COMMENT '切片策略：RECURSIVE/SEMANTIC/FIXED',
    `slice_size`      INT          NOT NULL DEFAULT 512 COMMENT '切片长度(字符)',
    `slice_overlap`   INT          NOT NULL DEFAULT 64 COMMENT '切片重叠长度',
    `visibility`      VARCHAR(20)  NOT NULL DEFAULT 'PRIVATE' COMMENT '可见性：PRIVATE(仅创建者)/TENANT(租户内可读)；PUBLIC 暂不支持',
    `kb_type`         VARCHAR(16)  NOT NULL DEFAULT 'USER' COMMENT 'USER=用户库；RESEARCH=教学研究素材库（租户共享，普通列表不可见）',
    `doc_count`       INT          NOT NULL DEFAULT 0 COMMENT '文档数量(冗余)',
    `create_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`         TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_tenant` (`tenant_id`, `deleted`),
    KEY `idx_owner` (`owner_id`, `deleted`),
    KEY `idx_type` (`tenant_id`, `kb_type`, `deleted`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '知识库表';

-- =====================================================================
-- 4. 文档表
-- =====================================================================
DROP TABLE IF EXISTS `kb_document`;
CREATE TABLE `kb_document` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `kb_id`       BIGINT       NOT NULL COMMENT '所属知识库ID',
    `tenant_id`   BIGINT       NOT NULL COMMENT '所属租户ID',
    `doc_name`    VARCHAR(255) NOT NULL COMMENT '文档名称',
    `doc_type`    VARCHAR(16)  NOT NULL COMMENT '类型：PDF/DOCX/MD/TXT/HTML/URL',
    `object_key`  VARCHAR(255) NOT NULL COMMENT 'MinIO对象Key',
    `source_url`  VARCHAR(1024) DEFAULT NULL COMMENT '网页来源URL（教学研究素材）',
    `source_key`  VARCHAR(128) DEFAULT NULL COMMENT '外部来源去重键（教学研究素材）',
    `file_size`   BIGINT       NOT NULL DEFAULT 0 COMMENT '文件大小(字节)',
    `status`      VARCHAR(20)  NOT NULL DEFAULT 'UPLOADED'
                  COMMENT '状态：UPLOADED/PARSING/SLICING/EMBEDDING/INDEXING/COMPLETED/FAILED',
    `fail_reason` VARCHAR(512) DEFAULT NULL COMMENT '失败原因',
    `chunk_count` INT          NOT NULL DEFAULT 0 COMMENT '切片数量',
    `retry_count` INT          NOT NULL DEFAULT 0 COMMENT '重试次数',
    `version`     INT          NOT NULL DEFAULT 1 COMMENT '索引版本(重建索引时自增)',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_kb` (`kb_id`, `deleted`),
    KEY `idx_status` (`status`),
    KEY `idx_tenant` (`tenant_id`),
    KEY `idx_source_key` (`tenant_id`, `source_key`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '知识库文档表';

-- =====================================================================
-- 5. 切片表（检索命中后回表取原文）
-- =====================================================================
DROP TABLE IF EXISTS `kb_chunk`;
CREATE TABLE `kb_chunk` (
    `id`          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `doc_id`      BIGINT      NOT NULL COMMENT '所属文档ID',
    `kb_id`       BIGINT      NOT NULL COMMENT '所属知识库ID',
    `tenant_id`   BIGINT      NOT NULL COMMENT '所属租户ID',
    `seq`         INT         NOT NULL COMMENT '切片序号(从0开始)',
    `content`     TEXT        NOT NULL COMMENT '切片原文',
    `token_count` INT         NOT NULL DEFAULT 0 COMMENT 'Token数量',
    `vector_id`   VARCHAR(64) NOT NULL COMMENT 'Milvus主键',
    `version`     INT         NOT NULL DEFAULT 1 COMMENT '索引版本',
    `content_hash` CHAR(64)   DEFAULT NULL COMMENT '切片内容SHA-256(Embedding缓存键,存量数据为NULL)',
    `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_doc_seq` (`doc_id`, `seq`),
    KEY `idx_kb_tenant` (`kb_id`, `tenant_id`),
    KEY `idx_content_hash` (`content_hash`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '文档切片表';

-- =====================================================================
-- 6. 会话表
-- =====================================================================
DROP TABLE IF EXISTS `chat_session`;
CREATE TABLE `chat_session` (
    `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`       BIGINT       NOT NULL COMMENT '所属用户ID',
    `kb_id`         BIGINT       NOT NULL COMMENT '绑定知识库ID',
    `title`         VARCHAR(128) DEFAULT NULL COMMENT '会话标题(首条消息摘要)',
    `message_count` INT          NOT NULL DEFAULT 0 COMMENT '消息数量',
    `create_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`       TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_user` (`user_id`, `deleted`, `update_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '对话会话表';

-- =====================================================================
-- 7. 消息表
-- =====================================================================
DROP TABLE IF EXISTS `chat_message`;
CREATE TABLE `chat_message` (
    `id`             BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `session_id`     BIGINT      NOT NULL COMMENT '所属会话ID',
    `role`           VARCHAR(16) NOT NULL COMMENT '角色：USER/ASSISTANT/SYSTEM',
    `content`        MEDIUMTEXT  NOT NULL COMMENT '消息内容',
    `refs`           JSON        DEFAULT NULL COMMENT '引用溯源[{chunkId,docName,seq,score}]',
    `model`          VARCHAR(64) DEFAULT NULL COMMENT '回答所用模型',
    `input_tokens`   INT         NOT NULL DEFAULT 0 COMMENT '输入Token数',
    `output_tokens`  INT         NOT NULL DEFAULT 0 COMMENT '输出Token数',
    `latency_ms`     INT         DEFAULT NULL COMMENT '总延迟(ms)',
    `first_token_ms` INT         DEFAULT NULL COMMENT '首Token延迟(ms)',
    `feedback`       TINYINT     DEFAULT NULL COMMENT '反馈：1赞 -1踩 NULL未评价',
    `create_time`    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_session` (`session_id`, `create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '对话消息表';

-- =====================================================================
-- 8. 模型配置表（主备降级）
-- =====================================================================
DROP TABLE IF EXISTS `model_config`;
CREATE TABLE `model_config` (
    `id`         BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `model_name` VARCHAR(64)  NOT NULL COMMENT '模型名称',
    `provider`   VARCHAR(32)  NOT NULL COMMENT '供应商：DEEPSEEK/GLM/QWEN',
    `priority`   INT          NOT NULL COMMENT '降级顺序，越小越优先',
    `base_url`   VARCHAR(255) NOT NULL COMMENT 'API地址',
    `api_key`    VARCHAR(255) NOT NULL COMMENT 'API Key(AES加密存储)',
    `max_tokens` INT          NOT NULL DEFAULT 4096 COMMENT '最大输出Token',
    `status`     TINYINT      NOT NULL DEFAULT 1 COMMENT '状态：1启用 0禁用',
    `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_provider_priority` (`provider`, `priority`),
    KEY `idx_status_priority` (`status`, `priority`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '模型配置表';

-- 预置模型（api_key 需替换为真实值，这里留空占位）
INSERT INTO `model_config` (`model_name`, `provider`, `priority`, `base_url`, `api_key`, `max_tokens`, `status`)
VALUES ('deepseek-ai/DeepSeek-V3', 'DEEPSEEK', 1, 'https://api.siliconflow.cn/v1', '', 4096, 1),
       ('glm-4-flash', 'GLM', 2, 'https://open.bigmodel.cn/api/paas/v4', '', 4096, 1);

-- =====================================================================
-- 9. 每日 AI 简报表（M3 阶段使用）
-- =====================================================================
DROP TABLE IF EXISTS `daily_digest`;
CREATE TABLE `daily_digest` (
    `id`          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `tenant_id`   BIGINT      NOT NULL COMMENT '所属租户ID',
    `kb_id`       BIGINT      NOT NULL COMMENT '关联知识库ID',
    `digest_date` DATE        NOT NULL COMMENT '简报日期',
    `source_urls` TEXT        DEFAULT NULL COMMENT '抓取来源URL列表(JSON)',
    `content`     MEDIUMTEXT  DEFAULT NULL COMMENT 'AI生成的简报内容',
    `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_kb_date` (`kb_id`, `digest_date`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '每日AI简报表';
