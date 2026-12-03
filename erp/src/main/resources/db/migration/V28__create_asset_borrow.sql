-- Borrow orders keep an auditable record of who took which device and when it came back.
CREATE TABLE asset_borrow_orders (
    id BIGINT NOT NULL AUTO_INCREMENT,
    borrow_no VARCHAR(64) NOT NULL,
    client_request_id VARCHAR(64) NULL,
    status VARCHAR(16) NOT NULL,
    borrower_user_id BIGINT NULL,
    borrower_name VARCHAR(100) NOT NULL,
    borrower_org VARCHAR(100) NULL,
    borrower_phone VARCHAR(32) NULL,
    department_id BIGINT NULL,
    creator_user_id BIGINT NOT NULL,
    approver_user_id BIGINT NULL,
    approved_at DATETIME NULL,
    approver_comment VARCHAR(200) NULL,
    executor_user_id BIGINT NULL,
    executed_at DATETIME NULL,
    returned_by_user_id BIGINT NULL,
    borrow_date DATE NOT NULL,
    expected_return_date DATE NOT NULL,
    actual_return_date DATE NULL,
    return_warehouse_id BIGINT NULL,
    return_remark VARCHAR(500) NULL,
    remark VARCHAR(500) NULL,
    reject_reason VARCHAR(200) NULL,
    request_id VARCHAR(64) NULL,
    version INT NOT NULL DEFAULT 0,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_borrow_no (borrow_no),
    UNIQUE KEY uk_borrow_client_request (client_request_id),
    KEY idx_borrow_status (status),
    KEY idx_borrow_borrower (borrower_user_id),
    KEY idx_borrow_department (department_id),
    CONSTRAINT fk_borrow_borrower FOREIGN KEY (borrower_user_id) REFERENCES sys_user (id),
    CONSTRAINT fk_borrow_department FOREIGN KEY (department_id) REFERENCES sys_department (id),
    CONSTRAINT fk_borrow_creator FOREIGN KEY (creator_user_id) REFERENCES sys_user (id),
    CONSTRAINT fk_borrow_approver FOREIGN KEY (approver_user_id) REFERENCES sys_user (id),
    CONSTRAINT fk_borrow_executor FOREIGN KEY (executor_user_id) REFERENCES sys_user (id),
    CONSTRAINT fk_borrow_returner FOREIGN KEY (returned_by_user_id) REFERENCES sys_user (id),
    CONSTRAINT fk_borrow_return_warehouse FOREIGN KEY (return_warehouse_id) REFERENCES wh_warehouses (id),
    CONSTRAINT ck_borrow_status CHECK (status IN ('PENDING','APPROVED','REJECTED','BORROWED','RETURNED','CANCELLED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE asset_borrow_items (
    id BIGINT NOT NULL AUTO_INCREMENT,
    order_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    device_code VARCHAR(64) NOT NULL,
    product_name VARCHAR(150) NULL,
    previous_status VARCHAR(16) NULL,
    previous_warehouse_id BIGINT NULL,
    previous_department_id BIGINT NULL,
    previous_user_id BIGINT NULL,
    previous_custodian_id BIGINT NULL,
    return_condition VARCHAR(16) NULL,
    return_remark VARCHAR(255) NULL,
    returned_at DATETIME NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_borrow_item_device (order_id, device_id),
    KEY idx_borrow_item_device (device_id),
    CONSTRAINT fk_borrow_item_order FOREIGN KEY (order_id) REFERENCES asset_borrow_orders (id),
    CONSTRAINT fk_borrow_item_device FOREIGN KEY (device_id) REFERENCES asset_devices (id),
    CONSTRAINT fk_borrow_item_warehouse FOREIGN KEY (previous_warehouse_id) REFERENCES wh_warehouses (id),
    CONSTRAINT ck_borrow_item_condition CHECK (return_condition IS NULL OR return_condition IN ('NORMAL','DAMAGED','MISSING'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO sys_permission (permission_code, permission_name, permission_type, route_path, sort_order)
VALUES ('asset.borrow.view', '借用管理', 'MENU', '/assets/borrows', 210);

INSERT INTO sys_permission (parent_id, permission_code, permission_name, permission_type, sort_order)
SELECT id, 'asset.borrow.create', '借用创建', 'BUTTON', 211 FROM sys_permission WHERE permission_code = 'asset.borrow.view';
INSERT INTO sys_permission (parent_id, permission_code, permission_name, permission_type, sort_order)
SELECT id, 'asset.borrow.submit', '借用提交', 'BUTTON', 212 FROM sys_permission WHERE permission_code = 'asset.borrow.view';
INSERT INTO sys_permission (parent_id, permission_code, permission_name, permission_type, sort_order)
SELECT id, 'asset.borrow.approve', '借用审批', 'BUTTON', 213 FROM sys_permission WHERE permission_code = 'asset.borrow.view';
INSERT INTO sys_permission (parent_id, permission_code, permission_name, permission_type, sort_order)
SELECT id, 'asset.borrow.execute', '借用发放', 'BUTTON', 214 FROM sys_permission WHERE permission_code = 'asset.borrow.view';
INSERT INTO sys_permission (parent_id, permission_code, permission_name, permission_type, sort_order)
SELECT id, 'asset.borrow.return', '借用归还', 'BUTTON', 215 FROM sys_permission WHERE permission_code = 'asset.borrow.view';
INSERT INTO sys_permission (parent_id, permission_code, permission_name, permission_type, sort_order)
SELECT id, 'asset.borrow.cancel', '借用取消', 'BUTTON', 216 FROM sys_permission WHERE permission_code = 'asset.borrow.view';

INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r JOIN sys_permission p ON p.permission_code LIKE 'asset.borrow.%'
WHERE r.role_code IN ('SYSTEM_ADMIN', 'WAREHOUSE_ADMIN');

INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r JOIN sys_permission p ON p.permission_code LIKE 'asset.borrow.%'
WHERE r.role_code = 'DEPARTMENT_MANAGER';

INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r JOIN sys_permission p ON p.permission_code IN
    ('asset.borrow.view', 'asset.borrow.create', 'asset.borrow.submit', 'asset.borrow.cancel')
WHERE r.role_code = 'EMPLOYEE';

INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r JOIN sys_permission p ON p.permission_code = 'asset.borrow.view'
WHERE r.role_code = 'MANAGEMENT';

-- Custom roles created through the UI (for example the asset administrator) follow the warehouse operator set.
INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r JOIN sys_permission p ON p.permission_code LIKE 'asset.borrow.%'
WHERE r.role_name = '资产管理员';
