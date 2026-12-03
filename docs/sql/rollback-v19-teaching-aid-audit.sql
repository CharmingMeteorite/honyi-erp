-- 弘毅教具导入：V19 审计表回滚
--
-- 警告：
-- 1. 本脚本只应删除 V19 新增的两张审计表，不删除任何业务设备、库存、期初单。
-- 2. 删除后审计证据不可恢复；执行前必须导出 imp_teaching_aid_batch /
--    imp_teaching_aid_row 或保存完整备份。
-- 3. V19 是纯增量迁移。除非确定不再需要审计表，否则优先保留，不要执行本脚本。
-- 4. 本脚本不删除 flyway_schema_history 的 V19 记录。若要让 Flyway 重新执行
--    V19，必须在变更审批后单独删除版本 19 的历史行；不要盲目执行 flyway repair。
-- 5. 生产执行前先在隔离库演练，并确认没有 RUNNING/COMPLETED 批次仍需审计证据。
--
-- 只读预检：
SELECT COUNT(*) AS batch_rows FROM imp_teaching_aid_batch;
SELECT COUNT(*) AS row_rows FROM imp_teaching_aid_row;
SELECT version, description, success, installed_rank
FROM flyway_schema_history
WHERE version = '19';

-- 删除顺序：先子表，后父表。
DROP TABLE IF EXISTS imp_teaching_aid_row;
DROP TABLE IF EXISTS imp_teaching_aid_batch;

-- 仅在明确需要重新应用 V19 时，由 DBA 在单独变更中执行：
-- DELETE FROM flyway_schema_history WHERE version = '19';
--
-- 然后重新检查：
-- SELECT version, description, success FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 3;
-- 确认 V19 显示 Pending 后，再执行 flyway:migrate。
