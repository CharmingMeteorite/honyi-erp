ALTER TABLE asset_devices
    ADD COLUMN reported_manager_name VARCHAR(150) NULL AFTER location_id,
    ADD COLUMN reported_location_name VARCHAR(255) NULL AFTER reported_manager_name;

ALTER TABLE asset_device_history
    ADD COLUMN from_reported_manager_name VARCHAR(150) NULL AFTER to_warehouse_id,
    ADD COLUMN to_reported_manager_name VARCHAR(150) NULL AFTER from_reported_manager_name,
    ADD COLUMN from_reported_location_name VARCHAR(255) NULL AFTER to_reported_manager_name,
    ADD COLUMN to_reported_location_name VARCHAR(255) NULL AFTER from_reported_location_name;
