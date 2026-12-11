-- 集成测试用最小表结构：与 sql/01_schema.sql 中 model_config 保持一致（仅保留被测字段）
CREATE TABLE model_config (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    model_name  VARCHAR(64)  NOT NULL,
    provider    VARCHAR(32)  NOT NULL,
    priority    INT          NOT NULL,
    base_url    VARCHAR(255) NOT NULL,
    api_key     VARCHAR(255) NOT NULL,
    max_tokens  INT          NOT NULL DEFAULT 4096,
    status      TINYINT      NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_provider_priority (provider, priority),
    KEY idx_status_priority (status, priority)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
