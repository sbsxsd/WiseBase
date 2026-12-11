-- 集成测试用最小表结构：与 sql/01_schema.sql 中 kb_document 保持一致（仅保留被测字段）
CREATE TABLE kb_document (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    kb_id       BIGINT       NOT NULL,
    tenant_id   BIGINT       NOT NULL,
    doc_name    VARCHAR(255) NOT NULL,
    doc_type    VARCHAR(16)  NOT NULL,
    object_key  VARCHAR(255) NOT NULL,
    source_url  VARCHAR(1024) DEFAULT NULL,
    source_key  VARCHAR(128)  DEFAULT NULL,
    file_size   BIGINT       NOT NULL DEFAULT 0,
    status      VARCHAR(20)  NOT NULL DEFAULT 'UPLOADED',
    fail_reason VARCHAR(512) DEFAULT NULL,
    chunk_count INT          NOT NULL DEFAULT 0,
    retry_count INT          NOT NULL DEFAULT 0,
    version     INT          NOT NULL DEFAULT 1,
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted     TINYINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_kb (kb_id, deleted),
    KEY idx_status (status),
    KEY idx_tenant (tenant_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
