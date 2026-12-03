-- 弘毅教具导入：业务数据只读诊断
-- 用途：在执行任何回滚前，确认批次、设备、期初单、库存和后续业务引用。
-- 本文件只包含 SELECT；可以安全地在只读会话中执行。
-- 需要 V19 已迁移（否则 imp_teaching_aid_* 表不存在）。
-- 不要在此文件中加入 DELETE/UPDATE/DDL。
--
-- 使用前把 @batch_no 改为实际批次号（例如 apply 报告中的 batchNo）。

SET @batch_no = 'REPLACE_WITH_BATCH_NO';

SELECT id, batch_no, mode, status, total_rows, importable_rows, held_rows,
       existing_rows, new_rows, conflict_rows, created_devices, reused_devices,
       created_openings, completed_openings, started_at, completed_at, error_message
FROM imp_teaching_aid_batch
WHERE batch_no = @batch_no;

SELECT result_status, COUNT(*) AS rows_count,
       COUNT(DISTINCT device_id) AS distinct_devices,
       COUNT(DISTINCT opening_id) AS distinct_openings
FROM imp_teaching_aid_row
WHERE batch_id = (SELECT id FROM imp_teaching_aid_batch WHERE batch_no = @batch_no)
GROUP BY result_status
ORDER BY result_status;

SELECT school_code, school_name,
       COUNT(*) AS rows_count,
       SUM(result_status IN ('IMPORTED', 'IMPORTED_AND_OPENED')) AS created_rows,
       SUM(result_status = 'EXISTING_AND_OPENED') AS reused_opened_rows,
       SUM(result_status = 'EXISTING_IN_TARGET') AS existing_target_rows,
       COUNT(DISTINCT opening_id) AS openings
FROM imp_teaching_aid_row
WHERE batch_id = (SELECT id FROM imp_teaching_aid_batch WHERE batch_no = @batch_no)
GROUP BY school_code, school_name
ORDER BY school_code;

-- 新建设备的当前状态；正常情况下应为 IN_STOCK，且仓库等于批次记录的目标仓库。
SELECT r.source_row_no, r.normalized_code, r.result_status, d.id AS device_id,
       d.device_code, d.status, d.warehouse_id, w.warehouse_code,
       d.department_id, d.custodian_id, d.product_id
FROM imp_teaching_aid_row r
JOIN asset_devices d ON d.id = r.device_id
LEFT JOIN wh_warehouses w ON w.id = d.warehouse_id
WHERE r.batch_id = (SELECT id FROM imp_teaching_aid_batch WHERE batch_no = @batch_no)
  AND r.result_status IN ('IMPORTED', 'IMPORTED_AND_OPENED')
ORDER BY r.source_row_no;

-- 复用但本次完成期初的设备；回滚时只应清空仓库，不应删除设备。
SELECT r.source_row_no, r.normalized_code, r.result_status, d.id AS device_id,
       d.device_code, d.status, d.warehouse_id, d.custodian_id
FROM imp_teaching_aid_row r
JOIN asset_devices d ON d.id = r.device_id
WHERE r.batch_id = (SELECT id FROM imp_teaching_aid_batch WHERE batch_no = @batch_no)
  AND r.result_status = 'EXISTING_AND_OPENED'
ORDER BY r.source_row_no;

-- 期初单与库存对照。stock_devices 应等于 opening_devices；quantity 应等于 stock_devices。
SELECT o.id AS opening_id, o.opening_no, o.status, o.warehouse_id,
       w.warehouse_code, i.product_id, i.quantity AS opening_quantity,
       (SELECT COUNT(*) FROM inv_opening_balance_devices od WHERE od.opening_id = o.id) AS opening_devices,
       (SELECT COUNT(*) FROM asset_devices d
         WHERE d.warehouse_id = o.warehouse_id AND d.product_id = i.product_id
           AND d.status = 'IN_STOCK') AS stock_devices,
       (SELECT s.quantity FROM inv_stocks s
         WHERE s.warehouse_id = o.warehouse_id AND s.product_id = i.product_id) AS stock_quantity,
       (SELECT s.locked_quantity FROM inv_stocks s
         WHERE s.warehouse_id = o.warehouse_id AND s.product_id = i.product_id) AS locked_quantity
FROM inv_opening_balances o
JOIN inv_opening_balance_items i ON i.opening_id = o.id
LEFT JOIN wh_warehouses w ON w.id = o.warehouse_id
WHERE o.id IN (SELECT opening_id FROM imp_teaching_aid_row
               WHERE batch_id = (SELECT id FROM imp_teaching_aid_batch WHERE batch_no = @batch_no)
                 AND opening_id IS NOT NULL)
ORDER BY o.id;

-- 批次期初单产生的库存流水；回滚只应删除 business_type='OPENING_BALANCE' 的这些行。
SELECT l.id, l.warehouse_id, l.product_id, l.business_type, l.business_no,
       l.direction, l.quantity, l.before_quantity, l.after_quantity, l.operated_at
FROM inv_stock_ledgers l
WHERE l.business_no IN (
    SELECT o.opening_no
    FROM inv_opening_balances o
    JOIN imp_teaching_aid_row r ON r.opening_id = o.id
    WHERE r.batch_id = (SELECT id FROM imp_teaching_aid_batch WHERE batch_no = @batch_no)
)
ORDER BY l.id;

-- 设备历史：新建设备应只有 CREATE / OPENING_BALANCE；若出现其他事件，禁止外科回滚。
SELECT h.device_id, h.event_type, h.from_status, h.to_status, h.request_id,
       h.detail, h.created_at
FROM asset_device_history h
WHERE h.device_id IN (
    SELECT device_id FROM imp_teaching_aid_row
    WHERE batch_id = (SELECT id FROM imp_teaching_aid_batch WHERE batch_no = @batch_no)
      AND device_id IS NOT NULL
)
ORDER BY h.device_id, h.id;

-- 后续业务引用检查：任何一项大于 0，都应改用整库备份恢复，而不是删除设备。
SELECT 'inv_inbound_devices' AS dependency, COUNT(*) AS refs
FROM inv_inbound_devices
WHERE device_id IN (SELECT device_id FROM imp_teaching_aid_row
                    WHERE batch_id = (SELECT id FROM imp_teaching_aid_batch WHERE batch_no = @batch_no)
                      AND device_id IS NOT NULL);
SELECT 'inv_outbound_devices' AS dependency, COUNT(*) AS refs
FROM inv_outbound_devices
WHERE device_id IN (SELECT device_id FROM imp_teaching_aid_row
                    WHERE batch_id = (SELECT id FROM imp_teaching_aid_batch WHERE batch_no = @batch_no)
                      AND device_id IS NOT NULL);
SELECT 'inv_order_device_claims' AS dependency, COUNT(*) AS refs
FROM inv_order_device_claims
WHERE device_id IN (SELECT device_id FROM imp_teaching_aid_row
                    WHERE batch_id = (SELECT id FROM imp_teaching_aid_batch WHERE batch_no = @batch_no)
                      AND device_id IS NOT NULL);
SELECT 'apply_requisition_devices' AS dependency, COUNT(*) AS refs
FROM apply_requisition_devices
WHERE device_id IN (SELECT device_id FROM imp_teaching_aid_row
                    WHERE batch_id = (SELECT id FROM imp_teaching_aid_batch WHERE batch_no = @batch_no)
                      AND device_id IS NOT NULL);
SELECT 'inv_stocktake_device_checks' AS dependency, COUNT(*) AS refs
FROM inv_stocktake_device_checks
WHERE device_id IN (SELECT device_id FROM imp_teaching_aid_row
                    WHERE batch_id = (SELECT id FROM imp_teaching_aid_batch WHERE batch_no = @batch_no)
                      AND device_id IS NOT NULL);
SELECT 'asset_warranty_orders' AS dependency, COUNT(*) AS refs
FROM asset_warranty_orders
WHERE device_id IN (SELECT device_id FROM imp_teaching_aid_row
                    WHERE batch_id = (SELECT id FROM imp_teaching_aid_batch WHERE batch_no = @batch_no)
                      AND device_id IS NOT NULL);
SELECT 'asset_repair_orders' AS dependency, COUNT(*) AS refs
FROM asset_repair_orders
WHERE device_id IN (SELECT device_id FROM imp_teaching_aid_row
                    WHERE batch_id = (SELECT id FROM imp_teaching_aid_batch WHERE batch_no = @batch_no)
                      AND device_id IS NOT NULL);
SELECT 'asset_exchange_orders.device_id' AS dependency, COUNT(*) AS refs
FROM asset_exchange_orders
WHERE device_id IN (SELECT device_id FROM imp_teaching_aid_row
                    WHERE batch_id = (SELECT id FROM imp_teaching_aid_batch WHERE batch_no = @batch_no)
                      AND device_id IS NOT NULL);
SELECT 'asset_exchange_orders.new_device_id' AS dependency, COUNT(*) AS refs
FROM asset_exchange_orders
WHERE new_device_id IN (SELECT device_id FROM imp_teaching_aid_row
                        WHERE batch_id = (SELECT id FROM imp_teaching_aid_batch WHERE batch_no = @batch_no)
                          AND device_id IS NOT NULL);
SELECT 'asset_exchange_devices' AS dependency, COUNT(*) AS refs
FROM asset_exchange_devices
WHERE device_id IN (SELECT device_id FROM imp_teaching_aid_row
                    WHERE batch_id = (SELECT id FROM imp_teaching_aid_batch WHERE batch_no = @batch_no)
                      AND device_id IS NOT NULL);

-- 同仓库/物资的非期初库存流水；若存在，说明导入后已发生其他库存业务，禁止外科回滚。
SELECT l.warehouse_id, l.product_id, l.business_type, l.business_no, l.quantity, l.operated_at
FROM inv_stock_ledgers l
WHERE (l.warehouse_id, l.product_id) IN (
    SELECT o.warehouse_id, i.product_id
    FROM inv_opening_balance_items i
    JOIN inv_opening_balances o ON o.id = i.opening_id
    WHERE i.opening_id IN (SELECT opening_id FROM imp_teaching_aid_row
                           WHERE batch_id = (SELECT id FROM imp_teaching_aid_batch WHERE batch_no = @batch_no)
                             AND opening_id IS NOT NULL)
)
AND l.business_type <> 'OPENING_BALANCE'
ORDER BY l.operated_at;
