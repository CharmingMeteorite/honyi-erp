-- Keep the product index and foreign key while allowing source-only device records.
ALTER TABLE asset_devices
    MODIFY COLUMN product_id BIGINT NULL;

ALTER TABLE imp_teaching_aid_batch
    ADD COLUMN failed_rows INT NOT NULL DEFAULT 0 AFTER conflict_rows,
    ADD COLUMN operator_os_user VARCHAR(128) NULL AFTER operator_user_id;
