ALTER TABLE asset_devices
    ADD COLUMN source_department_name VARCHAR(150) NULL AFTER reported_location_name,
    ADD COLUMN source_user_name VARCHAR(100) NULL AFTER source_department_name,
    ADD COLUMN source_custodian_name VARCHAR(100) NULL AFTER source_user_name;

ALTER TABLE asset_device_history
    ADD COLUMN from_source_department_name VARCHAR(150) NULL AFTER to_reported_location_name,
    ADD COLUMN to_source_department_name VARCHAR(150) NULL AFTER from_source_department_name,
    ADD COLUMN from_source_user_name VARCHAR(100) NULL AFTER to_source_department_name,
    ADD COLUMN to_source_user_name VARCHAR(100) NULL AFTER from_source_user_name,
    ADD COLUMN from_source_custodian_name VARCHAR(100) NULL AFTER to_source_user_name,
    ADD COLUMN to_source_custodian_name VARCHAR(100) NULL AFTER from_source_custodian_name;

CREATE TABLE imp_business_batch (
    id BIGINT NOT NULL AUTO_INCREMENT,
    batch_no VARCHAR(64) NOT NULL,
    request_key CHAR(36) NOT NULL,
    source_sha256 CHAR(64) NOT NULL,
    template_version VARCHAR(16) NOT NULL,
    snapshot_date DATE NOT NULL,
    operator_user_id BIGINT NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'RUNNING',
    total_rows INT NOT NULL DEFAULT 0,
    create_rows INT NOT NULL DEFAULT 0,
    skip_rows INT NOT NULL DEFAULT 0,
    conflict_rows INT NOT NULL DEFAULT 0,
    permission_denied_rows INT NOT NULL DEFAULT 0,
    dependency_blocked_rows INT NOT NULL DEFAULT 0,
    failed_rows INT NOT NULL DEFAULT 0,
    completed_rows INT NOT NULL DEFAULT 0,
    error_message VARCHAR(1000) NULL,
    started_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at DATETIME NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_imp_business_batch_no (batch_no),
    UNIQUE KEY uk_imp_business_request (request_key),
    KEY idx_imp_business_operator_time (operator_user_id,started_at),
    KEY idx_imp_business_source (source_sha256),
    CONSTRAINT fk_imp_business_operator FOREIGN KEY (operator_user_id) REFERENCES sys_user (id),
    CONSTRAINT ck_imp_business_status CHECK (status IN ('RUNNING','COMPLETED','COMPLETED_WITH_ISSUES','FAILED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE imp_business_row (
    id BIGINT NOT NULL AUTO_INCREMENT,
    batch_id BIGINT NOT NULL,
    sheet_name VARCHAR(32) NOT NULL,
    excel_row INT NOT NULL,
    business_type VARCHAR(32) NOT NULL,
    business_key VARCHAR(255) NULL,
    object_name VARCHAR(255) NULL,
    source_data_json LONGTEXT NULL,
    result_status VARCHAR(32) NOT NULL,
    message VARCHAR(1000) NULL,
    target_type VARCHAR(32) NULL,
    target_id BIGINT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_imp_business_row (batch_id,sheet_name,excel_row),
    KEY idx_imp_business_row_status (batch_id,result_status),
    KEY idx_imp_business_row_target (target_type,target_id),
    CONSTRAINT fk_imp_business_row_batch FOREIGN KEY (batch_id) REFERENCES imp_business_batch (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
