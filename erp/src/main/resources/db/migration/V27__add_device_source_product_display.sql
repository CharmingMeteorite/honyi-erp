ALTER TABLE asset_devices
    ADD COLUMN source_product_name VARCHAR(150) NULL AFTER reported_location_name,
    ADD COLUMN source_model_name VARCHAR(150) NULL AFTER source_product_name;

UPDATE asset_devices d
JOIN (
    SELECT row_device.device_id, row_device.source_product_name
    FROM imp_teaching_aid_row row_device
    JOIN (
        SELECT device_id, MAX(id) AS latest_id
        FROM imp_teaching_aid_row
        WHERE device_id IS NOT NULL
          AND source_product_name IS NOT NULL
        GROUP BY device_id
    ) latest ON latest.latest_id = row_device.id
) source_value ON source_value.device_id = d.id
SET d.source_product_name = TRIM(source_value.source_product_name)
WHERE d.product_id IS NULL
  AND d.source_product_name IS NULL
  AND TRIM(source_value.source_product_name) <> '';

UPDATE asset_devices
SET source_product_name = '机器狗可旺'
WHERE product_id IS NULL
  AND source_product_name IS NULL
  AND device_code IN (
      '2902', 'bd81', '327c', '1211', 'BE10', '5204', 'A786',
      'C4A3', '0DE6', 'G8BA', 'OB17', '39A1', 'BA8F', '3153'
  );

UPDATE asset_devices
SET source_model_name = '机器狗'
WHERE product_id IS NULL
  AND source_model_name IS NULL
  AND source_product_name IN ('可旺', '机器狗可旺');
