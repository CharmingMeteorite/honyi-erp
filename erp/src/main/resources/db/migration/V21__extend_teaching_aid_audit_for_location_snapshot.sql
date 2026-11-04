-- Preserve the source workbook values independently from the editable device position.
ALTER TABLE imp_teaching_aid_batch
    MODIFY COLUMN mode VARCHAR(32) NOT NULL,
    ADD COLUMN request_key CHAR(36) NULL,
    ADD COLUMN snapshot_date DATE NULL,
    ADD COLUMN snapshot_scope VARCHAR(32) NULL,
    ADD COLUMN product_id BIGINT NULL,
    ADD COLUMN product_confirmation_ref VARCHAR(500) NULL,
    ADD COLUMN authorized_source_display_values TINYINT(1) NOT NULL DEFAULT 0,
    ADD UNIQUE KEY uk_imp_ta_request_key (request_key);

ALTER TABLE imp_teaching_aid_row
    MODIFY COLUMN seq_no MEDIUMTEXT NULL,
    MODIFY COLUMN school_name MEDIUMTEXT NULL,
    MODIFY COLUMN manager_name MEDIUMTEXT NULL,
    MODIFY COLUMN source_code MEDIUMTEXT NULL,
    ADD COLUMN source_product_name MEDIUMTEXT NULL,
    ADD COLUMN stored_code MEDIUMTEXT NULL,
    ADD COLUMN code_cell_type VARCHAR(16) NULL,
    ADD COLUMN resolved_code VARCHAR(64) NULL,
    ADD COLUMN confirmation_status VARCHAR(32) NULL,
    ADD COLUMN confirmation_evidence VARCHAR(500) NULL,
    ADD COLUMN confirmation_operator_user_id BIGINT NULL,
    ADD COLUMN confirmation_at DATETIME NULL,
    ADD COLUMN before_manager_name VARCHAR(150) NULL,
    ADD COLUMN before_location_name VARCHAR(255) NULL;
