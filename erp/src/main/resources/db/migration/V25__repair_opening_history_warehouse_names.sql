-- Old opening history stored the warehouse primary key in free text and omitted warehouse fields.
-- Backfill only rows whose detail still matches the old, unambiguous opening-number pattern.
UPDATE asset_device_history h
JOIN inv_opening_balances o
  ON h.detail COLLATE utf8mb4_unicode_ci = CONCAT(
      '期初单 ', o.opening_no, '；仓库：未设置 -> ', CAST(o.warehouse_id AS CHAR)
  ) COLLATE utf8mb4_unicode_ci
JOIN wh_warehouses w ON w.id = o.warehouse_id
SET
    h.from_warehouse_id = NULL,
    h.to_warehouse_id = COALESCE(h.to_warehouse_id, o.warehouse_id),
    h.business_type = COALESCE(h.business_type, 'OPENING_BALANCE'),
    h.business_no = COALESCE(h.business_no, o.opening_no),
    h.detail = CONCAT('期初单 ', o.opening_no, '；仓库：未设置 -> ', w.warehouse_name)
WHERE h.event_type = 'OPENING_BALANCE';
