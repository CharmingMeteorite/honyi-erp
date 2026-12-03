-- 弘毅教具导入：业务数据回滚模板（仅限干净试点）
--
-- 首选回滚：恢复 apply 前生成并核验的整库备份。见
--   F:\codexerp\docs\TEACHING_AID_IMPORT_RUNBOOK.md
-- 以及 F:\codexerp\docs\database-backup-restore.md。
--
-- 本文件是“外科回滚”模板，不是自动执行程序，也未在目标库执行过。
-- 需要 V19 已迁移，且目标批次存在。
-- 仅当以下条件全部满足时才可考虑：
--   1. 只回滚一次干净的试点 apply；
--   2. 批次中没有 EXISTING_AND_OPENED（复用后完成期初）设备；
--   3. 所有新建设备仍为 IN_STOCK，且仍在批次记录的学校仓库；
--   4. 没有入库、出库、领用、盘点、维修、保修、调换等后续业务引用；
--   5. 批次期初单之外没有同仓库/物资的库存流水，库存未被锁定；
--   6. 已导出审计批次/行和报告 JSON，并取得 DBA/业务负责人书面批准。
-- 任何一条不满足，停止外科回滚，改用整库备份恢复。
--
-- 先执行只读诊断：
--   docs/sql/diagnose-teaching-aid-import.sql
-- 将下面的 @batch_no 改为实际批次号。

SET @batch_no = 'REPLACE_WITH_BATCH_NO';
SET @batch_id = (SELECT id FROM imp_teaching_aid_batch WHERE batch_no = @batch_no);

SELECT @batch_no AS batch_no, @batch_id AS batch_id,
       (SELECT status FROM imp_teaching_aid_batch WHERE id = @batch_id) AS batch_status,
       (SELECT created_devices FROM imp_teaching_aid_batch WHERE id = @batch_id) AS created_devices,
       (SELECT completed_openings FROM imp_teaching_aid_batch WHERE id = @batch_id) AS completed_openings;

-- 必须为 0：复用后完成期初的设备。
SELECT COUNT(*) AS reused_opened_must_be_zero
FROM imp_teaching_aid_row
WHERE batch_id = @batch_id AND result_status = 'EXISTING_AND_OPENED';

-- 必须为 0：新建设备缺失、状态不是 IN_STOCK、或已离开目标仓库。
SELECT COUNT(*) AS bad_created_devices_must_be_zero
FROM imp_teaching_aid_row r
LEFT JOIN asset_devices d ON d.id = r.device_id
WHERE r.batch_id = @batch_id
  AND r.result_status IN ('IMPORTED', 'IMPORTED_AND_OPENED')
  AND (d.id IS NULL OR d.status <> 'IN_STOCK' OR d.warehouse_id <> r.warehouse_id);

-- 必须为 0：新建设备出现导入之外的设备历史事件。
SELECT COUNT(*) AS non_import_history_must_be_zero
FROM asset_device_history h
WHERE h.device_id IN (
    SELECT device_id FROM imp_teaching_aid_row
    WHERE batch_id = @batch_id AND result_status IN ('IMPORTED', 'IMPORTED_AND_OPENED')
)
AND h.event_type NOT IN ('CREATE', 'OPENING_BALANCE');

-- 必须为 0：批次期初单之外的同仓库/物资库存流水。
SELECT COUNT(*) AS non_opening_ledger_must_be_zero
FROM inv_stock_ledgers l
WHERE (l.warehouse_id, l.product_id) IN (
    SELECT o.warehouse_id, i.product_id
    FROM inv_opening_balances o
    JOIN inv_opening_balance_items i ON i.opening_id = o.id
    WHERE o.id IN (SELECT opening_id FROM imp_teaching_aid_row
                   WHERE batch_id = @batch_id AND opening_id IS NOT NULL)
)
AND l.business_type <> 'OPENING_BALANCE';

-- 必须为 0：批次期初单对应的库存被锁定。
SELECT COUNT(*) AS locked_stock_must_be_zero
FROM inv_stocks s
WHERE (s.warehouse_id, s.product_id) IN (
    SELECT o.warehouse_id, i.product_id
    FROM inv_opening_balances o
    JOIN inv_opening_balance_items i ON i.opening_id = o.id
    WHERE o.id IN (SELECT opening_id FROM imp_teaching_aid_row
                   WHERE batch_id = @batch_id AND opening_id IS NOT NULL)
)
AND s.locked_quantity <> 0;

-- 必须全部为 0：后续业务引用。
SELECT 'inv_inbound_devices' AS dependency, COUNT(*) AS refs
FROM inv_inbound_devices
WHERE device_id IN (SELECT device_id FROM imp_teaching_aid_row
                    WHERE batch_id = @batch_id AND device_id IS NOT NULL);
SELECT 'inv_outbound_devices' AS dependency, COUNT(*) AS refs
FROM inv_outbound_devices
WHERE device_id IN (SELECT device_id FROM imp_teaching_aid_row
                    WHERE batch_id = @batch_id AND device_id IS NOT NULL);
SELECT 'inv_order_device_claims' AS dependency, COUNT(*) AS refs
FROM inv_order_device_claims
WHERE device_id IN (SELECT device_id FROM imp_teaching_aid_row
                    WHERE batch_id = @batch_id AND device_id IS NOT NULL);
SELECT 'apply_requisition_devices' AS dependency, COUNT(*) AS refs
FROM apply_requisition_devices
WHERE device_id IN (SELECT device_id FROM imp_teaching_aid_row
                    WHERE batch_id = @batch_id AND device_id IS NOT NULL);
SELECT 'inv_stocktake_device_checks' AS dependency, COUNT(*) AS refs
FROM inv_stocktake_device_checks
WHERE device_id IN (SELECT device_id FROM imp_teaching_aid_row
                    WHERE batch_id = @batch_id AND device_id IS NOT NULL);
SELECT 'asset_warranty_orders' AS dependency, COUNT(*) AS refs
FROM asset_warranty_orders
WHERE device_id IN (SELECT device_id FROM imp_teaching_aid_row
                    WHERE batch_id = @batch_id AND device_id IS NOT NULL);
SELECT 'asset_repair_orders' AS dependency, COUNT(*) AS refs
FROM asset_repair_orders
WHERE device_id IN (SELECT device_id FROM imp_teaching_aid_row
                    WHERE batch_id = @batch_id AND device_id IS NOT NULL);
SELECT 'asset_exchange_orders.device_id' AS dependency, COUNT(*) AS refs
FROM asset_exchange_orders
WHERE device_id IN (SELECT device_id FROM imp_teaching_aid_row
                    WHERE batch_id = @batch_id AND device_id IS NOT NULL);
SELECT 'asset_exchange_orders.new_device_id' AS dependency, COUNT(*) AS refs
FROM asset_exchange_orders
WHERE new_device_id IN (SELECT device_id FROM imp_teaching_aid_row
                        WHERE batch_id = @batch_id AND device_id IS NOT NULL);
SELECT 'asset_exchange_devices' AS dependency, COUNT(*) AS refs
FROM asset_exchange_devices
WHERE device_id IN (SELECT device_id FROM imp_teaching_aid_row
                    WHERE batch_id = @batch_id AND device_id IS NOT NULL);

-- 期初单与库存对照，必须一致。
SELECT o.id AS opening_id, o.opening_no, o.status, o.warehouse_id,
       i.product_id, i.quantity AS opening_quantity,
       (SELECT COUNT(*) FROM inv_opening_balance_devices od WHERE od.opening_id = o.id) AS opening_devices,
       (SELECT COUNT(*) FROM asset_devices d
         WHERE d.warehouse_id = o.warehouse_id AND d.product_id = i.product_id
           AND d.status = 'IN_STOCK') AS stock_devices,
       (SELECT s.quantity FROM inv_stocks s
         WHERE s.warehouse_id = o.warehouse_id AND s.product_id = i.product_id) AS stock_quantity
FROM inv_opening_balances o
JOIN inv_opening_balance_items i ON i.opening_id = o.id
WHERE o.id IN (SELECT opening_id FROM imp_teaching_aid_row
               WHERE batch_id = @batch_id AND opening_id IS NOT NULL)
ORDER BY o.id;

-- ============================================================================
-- 以下为破坏性模板。默认全部注释。只有在诊断全部通过、备份已核验、审批完成后，
-- 才由 DBA 复制到受控会话，去掉注释并逐条执行。不要直接整文件运行。
-- ============================================================================
--
-- START TRANSACTION;
--
-- CREATE TEMPORARY TABLE tmp_ta_devices AS
-- SELECT DISTINCT r.device_id
-- FROM imp_teaching_aid_row r
-- WHERE r.batch_id = @batch_id
--   AND r.result_status IN ('IMPORTED', 'IMPORTED_AND_OPENED')
--   AND r.device_id IS NOT NULL;
--
-- CREATE TEMPORARY TABLE tmp_ta_openings AS
-- SELECT DISTINCT r.opening_id
-- FROM imp_teaching_aid_row r
-- WHERE r.batch_id = @batch_id AND r.opening_id IS NOT NULL;
--
-- CREATE TEMPORARY TABLE tmp_ta_stock_keys AS
-- SELECT DISTINCT o.warehouse_id, i.product_id
-- FROM inv_opening_balances o
-- JOIN inv_opening_balance_items i ON i.opening_id = o.id
-- JOIN tmp_ta_openings t ON t.opening_id = o.id;
--
-- -- 先断开审计行对设备/期初单的外键；保留源行号、编号、状态和报告 JSON。
-- UPDATE imp_teaching_aid_row
-- SET device_id = NULL, opening_id = NULL
-- WHERE batch_id = @batch_id;
--
-- -- 删除新建设备的全部历史（诊断已确认没有导入外事件）。
-- DELETE h FROM asset_device_history h
-- JOIN tmp_ta_devices t ON t.device_id = h.device_id;
--
-- -- 删除期初单子表。
-- DELETE od FROM inv_opening_balance_devices od
-- JOIN tmp_ta_openings t ON t.opening_id = od.opening_id;
--
-- DELETE oi FROM inv_opening_balance_items oi
-- JOIN tmp_ta_openings t ON t.opening_id = oi.opening_id;
--
-- -- 删除期初库存流水，然后删除期初单。
-- DELETE l FROM inv_stock_ledgers l
-- JOIN inv_opening_balances o ON o.opening_no = l.business_no
-- JOIN tmp_ta_openings t ON t.opening_id = o.id
-- WHERE l.business_type = 'OPENING_BALANCE';
--
-- DELETE o FROM inv_opening_balances o
-- JOIN tmp_ta_openings t ON t.opening_id = o.id;
--
-- -- 删除新建设备。
-- DELETE d FROM asset_devices d
-- JOIN tmp_ta_devices t ON t.device_id = d.id;
--
-- -- 重算受影响仓库/物资的库存数量；库存行保留，避免误删其他业务引用。
-- UPDATE inv_stocks s
-- LEFT JOIN (
--     SELECT warehouse_id, product_id, COUNT(*) AS cnt
--     FROM asset_devices
--     WHERE status = 'IN_STOCK' AND warehouse_id IS NOT NULL
--     GROUP BY warehouse_id, product_id
-- ) x ON x.warehouse_id = s.warehouse_id AND x.product_id = s.product_id
-- SET s.quantity = COALESCE(x.cnt, 0)
-- WHERE EXISTS (
--     SELECT 1 FROM tmp_ta_stock_keys k
--     WHERE k.warehouse_id = s.warehouse_id AND k.product_id = s.product_id
-- );
--
-- UPDATE imp_teaching_aid_batch
-- SET status = 'ROLLED_BACK',
--     completed_at = NOW(),
--     error_message = 'Surgical pilot rollback; audit rows retained with device/opening FKs cleared'
-- WHERE id = @batch_id;
--
-- COMMIT;
--
-- 回滚后检查：
--   SELECT * FROM imp_teaching_aid_batch WHERE id = @batch_id;
--   SELECT id, device_code FROM asset_devices WHERE device_code IN (...);
--   SELECT * FROM inv_stocks WHERE ...;
--   SELECT * FROM inv_opening_balances WHERE id IN (...);
-- 并重新运行 dry-run，确认批次/设备/期初不再被匹配。
--
-- 说明：
--   - 不删除部门、物资、品牌、单位、学校仓库和用户；它们可被后续重试复用。
--   - 不删除 sys_operation_log；操作日志保留为审计证据。
--   - 审计行保留，但 device_id/opening_id 置空；原 ID 仍在批次 report_json 中。
