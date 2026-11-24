-- =====================================================================
-- WiseBase 教学知识库（Teaching KB）增量迁移脚本
-- 版本：v1.1
-- 适用：已初始化过 sql/01_schema.sql 的存量库
-- 说明：
--   1. 本脚本只执行一次；重复执行 ALTER 会报列已存在，属预期行为
--   2. 新装环境可把本文件内容合并进 sql/01_schema.sql
--   3. 研究素材库按租户共享，来源通过 teach_goal_source 关联目标
-- =====================================================================

USE `wisebase`;

SET NAMES utf8mb4;

-- =====================================================================
-- 0. 对现有表的扩展
-- =====================================================================

-- 知识库区分「用户库」与「研究素材库」，研究库不出现在普通列表
ALTER TABLE `knowledge_base`
    ADD COLUMN `kb_type` VARCHAR(16) NOT NULL DEFAULT 'USER' COMMENT 'USER/RESEARCH' AFTER `visibility`,
    ADD KEY `idx_type` (`tenant_id`, `kb_type`, `deleted`);

-- 文档记录网页来源，支持去重与来源面板回链
ALTER TABLE `kb_document`
    ADD COLUMN `source_url` VARCHAR(1024) DEFAULT NULL COMMENT '网页来源URL' AFTER `object_key`,
    ADD COLUMN `source_key` VARCHAR(128) DEFAULT NULL COMMENT '外部来源去重键' AFTER `source_url`,
    ADD KEY `idx_source_key` (`tenant_id`, `source_key`);

-- =====================================================================
-- 1. 学习目标
-- =====================================================================
CREATE TABLE IF NOT EXISTS `teach_goal` (
    `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `tenant_id`     BIGINT       NOT NULL COMMENT '租户ID',
    `user_id`       BIGINT       NOT NULL COMMENT '用户ID',
    `title`         VARCHAR(128) NOT NULL COMMENT '目标标题',
    `topic`         VARCHAR(255) DEFAULT NULL COMMENT '学习主题原文',
    `subject`       VARCHAR(64)  DEFAULT NULL COMMENT '学科标识（如 computer-ai）',
    `goal_type`     VARCHAR(24)  NOT NULL DEFAULT 'TOPIC_TO_PATH'
                    COMMENT 'DOC_TO_LESSON/TOPIC_TO_PATH/CONTENT_TO_EXPLAIN',
    `learner_level` VARCHAR(16)  DEFAULT NULL COMMENT 'ZERO/BEGINNER/INTERMEDIATE/ADVANCED',
    `purpose`       VARCHAR(24)  DEFAULT NULL COMMENT 'LEARN/INTERVIEW/PROJECT/TRANSITION/OTHER',
    `time_budget`   VARCHAR(32)  DEFAULT NULL COMMENT '时间预算描述（如 每周10小时）',
    `preference`    JSON         DEFAULT NULL COMMENT '内容偏好 ["CODE","DIAGRAM","QUIZ"]',
    `slots`         JSON         DEFAULT NULL COMMENT '槽位明细 {key:{value,source,confidence}}',
    `clarity_score` TINYINT      NOT NULL DEFAULT 0 COMMENT '需求清晰度 0-100',
    `kb_ids`        JSON         DEFAULT NULL COMMENT '关联知识库ID数组',
    `doc_ids`       JSON         DEFAULT NULL COMMENT '关联文档ID数组',
    `status`        VARCHAR(16)  NOT NULL DEFAULT 'DRAFT'
                    COMMENT 'DRAFT/READY/CONFIRMED/ARCHIVED',
    `create_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`       TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_user` (`user_id`, `status`, `deleted`, `update_time`),
    KEY `idx_tenant` (`tenant_id`, `deleted`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '学习目标表';

-- =====================================================================
-- 2. 澄清对话
-- =====================================================================
CREATE TABLE IF NOT EXISTS `teach_intake_message` (
    `id`          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `tenant_id`   BIGINT      NOT NULL COMMENT '租户ID',
    `goal_id`     BIGINT      NOT NULL COMMENT '学习目标ID',
    `role`        VARCHAR(16) NOT NULL COMMENT 'USER/ASSISTANT/SYSTEM',
    `content`     TEXT        NOT NULL COMMENT '消息内容',
    `questions`   JSON        DEFAULT NULL COMMENT '本轮结构化问题 [{key,question,options,allowSkip}]',
    `answers`     JSON        DEFAULT NULL COMMENT '用户回答 {key:value}',
    `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_goal` (`goal_id`, `create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '学习目标澄清对话表';

-- =====================================================================
-- 3. 学习路线（P2 使用，P0 先建表）
-- =====================================================================
CREATE TABLE IF NOT EXISTS `teach_plan` (
    `id`            BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `tenant_id`     BIGINT        NOT NULL COMMENT '租户ID',
    `user_id`       BIGINT        NOT NULL COMMENT '用户ID',
    `goal_id`       BIGINT        NOT NULL COMMENT '学习目标ID',
    `title`         VARCHAR(128)  NOT NULL COMMENT '路线标题',
    `summary`       VARCHAR(1000) DEFAULT NULL COMMENT '路线概述',
    `learner_level` VARCHAR(16)   DEFAULT NULL COMMENT '目标难度',
    `stage_count`   INT           NOT NULL DEFAULT 0 COMMENT '阶段数',
    `item_count`    INT           NOT NULL DEFAULT 0 COMMENT '课时数',
    `template_id`   BIGINT        DEFAULT NULL COMMENT '技能图谱模板ID',
    `status`        VARCHAR(16)   NOT NULL DEFAULT 'DRAFT'
                    COMMENT 'DRAFT/CONFIRMED/GENERATING/DONE',
    `version`       INT           NOT NULL DEFAULT 1 COMMENT '版本号',
    `create_time`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`   DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`       TINYINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_goal` (`goal_id`, `deleted`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '学习路线表';

CREATE TABLE IF NOT EXISTS `teach_plan_stage` (
    `id`          BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `tenant_id`   BIGINT        NOT NULL COMMENT '租户ID',
    `plan_id`     BIGINT        NOT NULL COMMENT '路线ID',
    `seq`         INT           NOT NULL COMMENT '阶段序号（从1开始）',
    `title`       VARCHAR(128)  NOT NULL COMMENT '阶段标题',
    `objective`   VARCHAR(512)  DEFAULT NULL COMMENT '阶段目标',
    `outcome`     VARCHAR(512)  DEFAULT NULL COMMENT '阶段产出物',
    `est_hours`   DECIMAL(5,1)  DEFAULT NULL COMMENT '预计投入小时',
    `create_time` DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_plan_seq` (`plan_id`, `seq`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '学习路线阶段表';

CREATE TABLE IF NOT EXISTS `teach_plan_item` (
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `tenant_id`      BIGINT       NOT NULL COMMENT '租户ID',
    `plan_id`       BIGINT       NOT NULL COMMENT '路线ID',
    `stage_id`      BIGINT       NOT NULL COMMENT '阶段ID',
    `seq`           INT          NOT NULL COMMENT '课时序号（阶段内）',
    `title`         VARCHAR(128) NOT NULL COMMENT '课时标题',
    `points`        JSON         DEFAULT NULL COMMENT '知识点 ["..."]',
    `prereq`        JSON         DEFAULT NULL COMMENT '前置知识点 ["..."]',
    `resource_types` JSON        DEFAULT NULL COMMENT '期望资源 ["DOC","CODE","DIAGRAM","QUIZ"]',
    `status`        VARCHAR(16)  NOT NULL DEFAULT 'PENDING'
                    COMMENT 'PENDING/GENERATING/DONE/PARTIAL/FAILED/SKIPPED',
    `create_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_stage_seq` (`stage_id`, `seq`),
    KEY `idx_plan` (`plan_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '学习路线课时表';

-- =====================================================================
-- 4. 讲解文档与章节
-- =====================================================================
CREATE TABLE IF NOT EXISTS `teach_lesson` (
    `id`               BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `tenant_id`        BIGINT        NOT NULL COMMENT '租户ID',
    `user_id`          BIGINT        NOT NULL COMMENT '用户ID',
    `goal_id`          BIGINT        NOT NULL COMMENT '学习目标ID',
    `plan_item_id`     BIGINT        DEFAULT NULL COMMENT '路线课时ID',
    `title`            VARCHAR(128)  NOT NULL COMMENT '文档标题',
    `subtitle`         VARCHAR(255)  DEFAULT NULL COMMENT '副标题/一句话简介',
    `output_format`    VARCHAR(16)   NOT NULL DEFAULT 'HTML' COMMENT 'HTML/MARKDOWN',
    `output_language`  VARCHAR(16)   NOT NULL DEFAULT 'zh-CN' COMMENT '输出语言（P0/P1 仅 zh-CN）',
    `status`           VARCHAR(20)   NOT NULL DEFAULT 'DRAFT'
                       COMMENT 'DRAFT/QUEUED/PLANNING/OUTLINE_READY/CONFIRMED/GENERATING/REVIEWING/RENDERING/DONE/PARTIAL/FAILED',
    `outline`          JSON          DEFAULT NULL COMMENT '确认后的大纲快照',
    `toc`              JSON          DEFAULT NULL COMMENT '渲染用目录',
    `summary`          VARCHAR(1000) DEFAULT NULL COMMENT '全文摘要',
    `framework_versions` JSON        DEFAULT NULL COMMENT '技术版本锁定',
    `glossary`         JSON          DEFAULT NULL COMMENT '术语表',
    `html_object_key`  VARCHAR(255)  DEFAULT NULL COMMENT '最终 HTML 的 MinIO Key',
    `md_object_key`    VARCHAR(255)  DEFAULT NULL COMMENT '中间态 Markdown 的 MinIO Key',
    `html_size`        BIGINT        NOT NULL DEFAULT 0 COMMENT 'HTML 字节数',
    `word_count`       INT           NOT NULL DEFAULT 0 COMMENT '正文字数',
    `section_count`    INT           NOT NULL DEFAULT 0 COMMENT '章节总数',
    `done_section_count` INT         NOT NULL DEFAULT 0 COMMENT '已完成章节数',
    `source_count`     INT           NOT NULL DEFAULT 0 COMMENT '引用来源数',
    `citation_count`   INT           NOT NULL DEFAULT 0 COMMENT '引用标记数',
    `quality_score`    TINYINT       DEFAULT NULL COMMENT '整体质检分 0-100',
    `model`            VARCHAR(64)   DEFAULT NULL COMMENT '生成模型',
    `token_used`       BIGINT        NOT NULL DEFAULT 0 COMMENT '本版本消耗 Token',
    `gen_ms`           INT           DEFAULT NULL COMMENT '生成总耗时(ms)',
    `version`          INT           NOT NULL DEFAULT 1 COMMENT '版本号（重生成自增）',
    `learn_status`     VARCHAR(16)   NOT NULL DEFAULT 'NOT_STARTED'
                       COMMENT 'NOT_STARTED/LEARNING/COMPLETED',
    `read_progress`    TINYINT       NOT NULL DEFAULT 0 COMMENT '阅读进度 0-100',
    `last_read_at`     DATETIME      DEFAULT NULL COMMENT '最近阅读时间',
    `completed_at`     DATETIME      DEFAULT NULL COMMENT '完成时间',
    `feedback`         TINYINT       DEFAULT NULL COMMENT '文档反馈：1赞 -1踩',
    `feedback_comment` VARCHAR(512)  DEFAULT NULL COMMENT '反馈说明',
    `create_time`      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`          TINYINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_goal` (`goal_id`, `deleted`),
    KEY `idx_item` (`plan_item_id`),
    KEY `idx_status` (`status`),
    KEY `idx_learn` (`user_id`, `learn_status`, `last_read_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '讲解文档表';

CREATE TABLE IF NOT EXISTS `teach_lesson_section` (
    `id`           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `tenant_id`    BIGINT       NOT NULL COMMENT '租户ID',
    `lesson_id`    BIGINT       NOT NULL COMMENT '文档ID',
    `version`      INT          NOT NULL DEFAULT 1 COMMENT '所属文档版本',
    `seq`          INT          NOT NULL COMMENT '章节序号（从1开始）',
    `section_type` VARCHAR(16)  NOT NULL DEFAULT 'NORMAL' COMMENT 'NORMAL/SUPPLEMENT',
    `title`        VARCHAR(128) NOT NULL COMMENT '章节标题',
    `objective`    VARCHAR(512) DEFAULT NULL COMMENT '本章学习目标',
    `content_md`   MEDIUMTEXT   DEFAULT NULL COMMENT 'Markdown 正文',
    `content_html` MEDIUMTEXT   DEFAULT NULL COMMENT '渲染后 HTML',
    `status`       VARCHAR(16)  NOT NULL DEFAULT 'PENDING'
                   COMMENT 'PENDING/RESEARCHING/GENERATING/REVIEWING/DONE/FAILED/SKIPPED',
    `citations`    JSON         DEFAULT NULL COMMENT '引用快照',
    `quality_json` JSON         DEFAULT NULL COMMENT '质检明细',
    `research_ms`  INT          NOT NULL DEFAULT 0 COMMENT '检索+抓取耗时(ms)',
    `token_in`     INT          NOT NULL DEFAULT 0 COMMENT '输入 Token',
    `token_out`    INT          NOT NULL DEFAULT 0 COMMENT '输出 Token',
    `gen_ms`       INT          NOT NULL DEFAULT 0 COMMENT '生成耗时(ms)',
    `retry_count`  INT          NOT NULL DEFAULT 0 COMMENT '重试次数',
    `error`        VARCHAR(512) DEFAULT NULL COMMENT '失败原因',
    `create_time`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_lesson_version_seq` (`lesson_id`, `version`, `seq`),
    KEY `idx_lesson_status` (`lesson_id`, `version`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '讲解文档章节表';

-- =====================================================================
-- 5. 来源与引用（研究库按租户共享）
-- =====================================================================
CREATE TABLE IF NOT EXISTS `teach_source` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `tenant_id`       BIGINT       NOT NULL COMMENT '租户ID（研究库按租户共享）',
    `source_type`     VARCHAR(16)  NOT NULL COMMENT 'KB_CHUNK/WEB/UPLOAD/MANUAL',
    `source_key`      VARCHAR(128) NOT NULL COMMENT '去重键：chunk-{id} / web-{sha1(url)} / doc-{id}',
    `kb_id`           BIGINT       DEFAULT NULL COMMENT '知识库ID',
    `doc_id`          BIGINT       DEFAULT NULL COMMENT '文档ID',
    `chunk_id`        BIGINT       DEFAULT NULL COMMENT '切片ID',
    `url`             VARCHAR(1024) DEFAULT NULL COMMENT '原始链接',
    `canonical_url`   VARCHAR(1024) DEFAULT NULL COMMENT '规范化链接',
    `domain`          VARCHAR(128) DEFAULT NULL COMMENT '域名',
    `authority_level` TINYINT      NOT NULL DEFAULT 4 COMMENT '1官方/2权威机构/3社区/4一般',
    `unverified`      TINYINT      NOT NULL DEFAULT 0 COMMENT '1=未经权威验证',
    `title`           VARCHAR(512) DEFAULT NULL COMMENT '来源标题',
    `snippet`         TEXT         DEFAULT NULL COMMENT '摘要片段',
    `content_hash`    CHAR(64)     DEFAULT NULL COMMENT '正文 SHA-256',
    `snapshot_key`    VARCHAR(255) DEFAULT NULL COMMENT '正文快照 MinIO Key',
    `published_at`    DATE         DEFAULT NULL COMMENT '发布时间',
    `fetched_at`      DATETIME     DEFAULT NULL COMMENT '抓取时间',
    `status`          VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT 'PENDING/ACTIVE/EXPIRED/FAILED',
    `create_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`         TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_source_key` (`tenant_id`, `source_key`, `deleted`),
    KEY `idx_domain` (`domain`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '教学来源表（租户级共享研究库）';

CREATE TABLE IF NOT EXISTS `teach_goal_source` (
    `id`            BIGINT   NOT NULL AUTO_INCREMENT COMMENT '主键',
    `tenant_id`     BIGINT   NOT NULL COMMENT '租户ID',
    `goal_id`       BIGINT   NOT NULL COMMENT '学习目标ID',
    `source_id`     BIGINT   NOT NULL COMMENT '来源ID',
    `first_used_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '首次使用时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_goal_source` (`goal_id`, `source_id`),
    KEY `idx_source` (`source_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '学习目标与共享来源关系表';

CREATE TABLE IF NOT EXISTS `teach_lesson_citation` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `tenant_id`   BIGINT       NOT NULL COMMENT '租户ID',
    `lesson_id`   BIGINT       NOT NULL COMMENT '文档ID',
    `section_id`  BIGINT       NOT NULL COMMENT '章节ID',
    `source_id`   BIGINT       NOT NULL COMMENT '来源ID',
    `quote`       VARCHAR(1024) DEFAULT NULL COMMENT '被引用原文片段',
    `locator`     VARCHAR(255) DEFAULT NULL COMMENT '定位（页码/标题/段落）',
    `relevance`   DECIMAL(4,3) DEFAULT NULL COMMENT '相关度 0-1',
    `order_no`    INT          NOT NULL DEFAULT 0 COMMENT '章节内引用序号',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_section_source` (`section_id`, `source_id`),
    KEY `idx_lesson` (`lesson_id`),
    KEY `idx_source` (`source_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '章节引用关系表';

-- =====================================================================
-- 6. 任务与成本
-- =====================================================================
CREATE TABLE IF NOT EXISTS `teach_job` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `tenant_id`       BIGINT       NOT NULL COMMENT '租户ID',
    `user_id`         BIGINT       NOT NULL COMMENT '用户ID',
    `goal_id`         BIGINT       DEFAULT NULL COMMENT '学习目标ID',
    `plan_id`         BIGINT       DEFAULT NULL COMMENT '路线ID',
    `lesson_id`       BIGINT       DEFAULT NULL COMMENT '文档ID',
    `job_type`        VARCHAR(24)  NOT NULL COMMENT 'OUTLINE/PLAN/LESSON/SECTION_REGENERATE/LESSON_REGENERATE/EXPORT',
    `idempotency_key` VARCHAR(128) NOT NULL COMMENT '请求幂等键',
    `status`          VARCHAR(16)  NOT NULL DEFAULT 'QUEUED'
                      COMMENT 'QUEUED/RUNNING/DONE/PARTIAL/FAILED/CANCELED',
    `phase`           VARCHAR(16)  DEFAULT NULL COMMENT 'OUTLINE/PLAN/RESEARCH/GENERATE/REVIEW/RENDER/EXPORT',
    `progress`        TINYINT      NOT NULL DEFAULT 0 COMMENT '进度 0-100',
    `total_steps`     INT          NOT NULL DEFAULT 0 COMMENT '总步骤数',
    `done_steps`      INT          NOT NULL DEFAULT 0 COMMENT '已完成步骤数',
    `failed_steps`    INT          NOT NULL DEFAULT 0 COMMENT '失败步骤数',
    `token_budget`    BIGINT       NOT NULL DEFAULT 0 COMMENT 'Token 预算',
    `token_used`      BIGINT       NOT NULL DEFAULT 0 COMMENT '已消耗 Token',
    `error`           VARCHAR(1024) DEFAULT NULL COMMENT '失败原因',
    `started_at`      DATETIME     DEFAULT NULL COMMENT '开始时间',
    `finished_at`     DATETIME     DEFAULT NULL COMMENT '结束时间',
    `create_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_idem` (`tenant_id`, `idempotency_key`),
    KEY `idx_lesson` (`lesson_id`),
    KEY `idx_goal` (`goal_id`),
    KEY `idx_status` (`status`, `create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '教学生成任务表';

CREATE TABLE IF NOT EXISTS `teach_job_step` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `tenant_id`   BIGINT       NOT NULL COMMENT '租户ID',
    `job_id`      BIGINT       NOT NULL COMMENT '任务ID',
    `seq`         INT          NOT NULL COMMENT '步骤序号（从1开始）',
    `step_type`   VARCHAR(24)  NOT NULL COMMENT 'OUTLINE/SECTION/REVIEW/RENDER/EXPORT',
    `ref_id`      BIGINT       DEFAULT NULL COMMENT '关联章节/文档ID',
    `title`       VARCHAR(255) DEFAULT NULL COMMENT '步骤展示名',
    `status`      VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/RUNNING/DONE/FAILED/SKIPPED',
    `retry_count` INT          NOT NULL DEFAULT 0 COMMENT '重试次数',
    `token_used`  BIGINT       NOT NULL DEFAULT 0 COMMENT '本步骤 Token',
    `cost_ms`     INT          NOT NULL DEFAULT 0 COMMENT '本步骤耗时(ms)',
    `error`       VARCHAR(1024) DEFAULT NULL COMMENT '失败原因',
    `started_at`  DATETIME     DEFAULT NULL COMMENT '开始时间',
    `finished_at` DATETIME     DEFAULT NULL COMMENT '结束时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_job_seq` (`job_id`, `seq`),
    KEY `idx_status` (`job_id`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '教学生成任务步骤表';

CREATE TABLE IF NOT EXISTS `teach_ai_call` (
    `id`                BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `tenant_id`         BIGINT      NOT NULL COMMENT '租户ID',
    `job_id`            BIGINT      DEFAULT NULL COMMENT '任务ID',
    `step_id`           BIGINT      DEFAULT NULL COMMENT '步骤ID',
    `lesson_id`         BIGINT      DEFAULT NULL COMMENT '文档ID',
    `scene`             VARCHAR(32) NOT NULL COMMENT 'INTENT/CLARIFY/OUTLINE/SECTION/REVIEW/QA/QUERY_PLAN',
    `model`             VARCHAR(64) NOT NULL COMMENT '模型名',
    `prompt_tokens`     INT         NOT NULL DEFAULT 0 COMMENT '输入 Token',
    `completion_tokens` INT         NOT NULL DEFAULT 0 COMMENT '输出 Token',
    `cost_ms`           INT         NOT NULL DEFAULT 0 COMMENT '耗时(ms)',
    `success`           TINYINT     NOT NULL DEFAULT 1 COMMENT '1成功 0失败',
    `error`             VARCHAR(512) DEFAULT NULL COMMENT '错误信息',
    `create_time`       DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_job` (`job_id`),
    KEY `idx_scene_time` (`scene`, `create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '教学模型调用明细表';

-- =====================================================================
-- 7. 技能图谱模板
-- =====================================================================
CREATE TABLE IF NOT EXISTS `teach_template` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `tenant_id`   BIGINT       NOT NULL DEFAULT 0 COMMENT '0=平台内置，其余为租户自定义',
    `subject`     VARCHAR(64)  NOT NULL COMMENT '学科标识，如 computer-ai',
    `name`        VARCHAR(128) NOT NULL COMMENT '模板名称',
    `definition`  JSON         NOT NULL COMMENT '阶段/技能点/前置依赖/推荐资源类型',
    `status`      TINYINT      NOT NULL DEFAULT 1 COMMENT '1启用 0停用',
    `version`     INT          NOT NULL DEFAULT 1 COMMENT '版本号',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_tenant_subject_version` (`tenant_id`, `subject`, `version`),
    KEY `idx_subject` (`subject`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '技能图谱模板表';

-- =====================================================================
-- 8. 课中问答
-- =====================================================================
CREATE TABLE IF NOT EXISTS `teach_lesson_message` (
    `id`          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `tenant_id`   BIGINT      NOT NULL COMMENT '租户ID',
    `lesson_id`   BIGINT      NOT NULL COMMENT '文档ID',
    `section_id`  BIGINT      DEFAULT NULL COMMENT '提问时所在章节',
    `role`        VARCHAR(16) NOT NULL COMMENT 'USER/ASSISTANT',
    `content`     MEDIUMTEXT  NOT NULL COMMENT '消息内容',
    `refs`        JSON        DEFAULT NULL COMMENT '引用 [{sourceId,title,url,authorityLevel}]',
    `model`       VARCHAR(64) DEFAULT NULL COMMENT '回答模型',
    `token_in`    INT         NOT NULL DEFAULT 0 COMMENT '输入 Token',
    `token_out`   INT         NOT NULL DEFAULT 0 COMMENT '输出 Token',
    `latency_ms`  INT         DEFAULT NULL COMMENT '总延迟(ms)',
    `feedback`    TINYINT     DEFAULT NULL COMMENT '反馈：1赞 -1踩',
    `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_lesson` (`lesson_id`, `create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '课中问答消息表';

-- =====================================================================
-- 9. 测验（P3 预留）
-- =====================================================================
CREATE TABLE IF NOT EXISTS `teach_quiz` (
    `id`          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `tenant_id`   BIGINT      NOT NULL COMMENT '租户ID',
    `lesson_id`   BIGINT      NOT NULL COMMENT '文档ID',
    `section_id`  BIGINT      DEFAULT NULL COMMENT '章节ID',
    `status`      VARCHAR(16) NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/PUBLISHED',
    `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_lesson` (`lesson_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '章节测验表';

CREATE TABLE IF NOT EXISTS `teach_quiz_question` (
    `id`            BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `quiz_id`       BIGINT      NOT NULL COMMENT '测验ID',
    `seq`           INT         NOT NULL COMMENT '题号',
    `question_type` VARCHAR(16) NOT NULL COMMENT 'SINGLE/MULTI/SHORT/CODE',
    `stem`          TEXT        NOT NULL COMMENT '题干',
    `options`       JSON        DEFAULT NULL COMMENT '选项',
    `answer`        TEXT        NOT NULL COMMENT '参考答案',
    `explain`       TEXT        DEFAULT NULL COMMENT '解析',
    `create_time`   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_quiz_seq` (`quiz_id`, `seq`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '测验题目表';
