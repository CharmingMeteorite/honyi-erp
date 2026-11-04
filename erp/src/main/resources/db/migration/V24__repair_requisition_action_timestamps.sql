-- Older containers ran the JVM in UTC while MySQL stored local Asia/Shanghai time.
-- Repair only action times that are demonstrably eight hours behind the audit log.
UPDATE apply_requisitions o
JOIN (
    SELECT operation_target,
           MAX(CASE WHEN operation_type = 'REQUISITION_SUBMIT' THEN created_at END) AS latest_submitted_at,
           MAX(CASE WHEN operation_type IN ('REQUISITION_APPROVE', 'REQUISITION_REJECT') THEN created_at END) AS latest_approved_at,
           MAX(CASE WHEN operation_type = 'REQUISITION_ISSUE' THEN created_at END) AS latest_executed_at
    FROM sys_operation_log
    WHERE operation_type IN (
        'REQUISITION_SUBMIT', 'REQUISITION_APPROVE', 'REQUISITION_REJECT', 'REQUISITION_ISSUE'
    )
    GROUP BY operation_target
) logs ON logs.operation_target = CAST(o.id AS CHAR) COLLATE utf8mb4_unicode_ci
SET
    o.submitted_at = CASE
        WHEN o.submitted_at IS NOT NULL AND logs.latest_submitted_at IS NOT NULL
         AND ABS(TIMESTAMPDIFF(MINUTE, o.submitted_at, logs.latest_submitted_at) - 480) <= 5
        THEN logs.latest_submitted_at ELSE o.submitted_at END,
    o.approved_at = CASE
        WHEN o.approved_at IS NOT NULL AND logs.latest_approved_at IS NOT NULL
         AND ABS(TIMESTAMPDIFF(MINUTE, o.approved_at, logs.latest_approved_at) - 480) <= 5
        THEN logs.latest_approved_at ELSE o.approved_at END,
    o.executed_at = CASE
        WHEN o.executed_at IS NOT NULL AND logs.latest_executed_at IS NOT NULL
         AND ABS(TIMESTAMPDIFF(MINUTE, o.executed_at, logs.latest_executed_at) - 480) <= 5
        THEN logs.latest_executed_at ELSE o.executed_at END;
