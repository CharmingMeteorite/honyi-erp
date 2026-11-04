-- Allow explicit deletion of unused accounts; existing business references remain protected.
INSERT INTO sys_permission (parent_id, permission_code, permission_name, permission_type, sort_order)
SELECT id, 'system.user.delete', '删除用户', 'BUTTON', 16
FROM sys_permission WHERE permission_code = 'system.user.view';

INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r JOIN sys_permission p ON p.permission_code = 'system.user.delete'
WHERE r.role_code = 'SYSTEM_ADMIN';
