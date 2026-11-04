package com.haucheng.erp;

import com.haucheng.erp.mapper.AssetDeviceMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "ERP_MYSQL_TEST", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=${DB_URL}", "spring.datasource.username=${DB_USERNAME}",
        "spring.datasource.password=${DB_PASSWORD:}", "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.flyway.enabled=true", "erp.auth.seed-username=", "erp.auth.seed-password=",
        "mybatis.configuration.map-underscore-to-camel-case=true"
})
@Transactional
class DeviceHistoryWarehouseMySqlTests {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AssetDeviceMapper devices;

    @Test
    void returnsWarehouseNamesAndRepairsLegacyOpeningHistoryIdempotently() {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        jdbc.update("""
                INSERT INTO sys_user(username,password_hash,real_name,status)
                VALUES(?,?,?,1)
                """, "WH_USER_" + suffix, "test-hash", "仓库历史测试用户");
        Long userId = jdbc.queryForObject("SELECT id FROM sys_user WHERE username=?",
                Long.class, "WH_USER_" + suffix);
        String warehouseName = "总仓库" + suffix;
        jdbc.update("""
                INSERT INTO wh_warehouses(warehouse_code,warehouse_name,status)
                VALUES(?,?,1)
                """, "WH_" + suffix, warehouseName);
        Long warehouseId = jdbc.queryForObject("SELECT id FROM wh_warehouses WHERE warehouse_code=?",
                Long.class, "WH_" + suffix);
        String openingNo = "OB_" + suffix;
        jdbc.update("""
                INSERT INTO inv_opening_balances(opening_no,client_request_id,warehouse_id,status,completed_at,operator_user_id)
                VALUES(?,?,?,'COMPLETED',CURRENT_TIMESTAMP,?)
                """, openingNo, "WH_CLIENT_" + suffix, warehouseId, userId);
        String deviceCode = "WH_DEVICE_" + suffix;
        jdbc.update("""
                INSERT INTO asset_devices(device_code,product_id,status)
                VALUES(?,NULL,'IN_STOCK')
                """, deviceCode);
        Long deviceId = jdbc.queryForObject("SELECT id FROM asset_devices WHERE device_code=?",
                Long.class, deviceCode);
        jdbc.update("""
                INSERT INTO asset_device_history(device_id,event_type,detail,operator_user_id)
                VALUES(?,'OPENING_BALANCE',?,?)
                """, deviceId, "期初单 " + openingNo + "；仓库：未设置 -> " + warehouseId, userId);

        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM asset_device_history h
                JOIN inv_opening_balances o
                  ON h.detail COLLATE utf8mb4_unicode_ci = CONCAT(
                      '期初单 ', o.opening_no, '；仓库：未设置 -> ', CAST(o.warehouse_id AS CHAR)
                  ) COLLATE utf8mb4_unicode_ci
                WHERE h.device_id=?
                """, Integer.class, deviceId));
        executeMigration();
        var history = devices.selectHistory(deviceId).get(0);
        assertNull(history.getFromWarehouseId());
        assertNull(history.getFromWarehouseName());
        assertEquals(warehouseId, history.getToWarehouseId());
        assertEquals(warehouseName, history.getToWarehouseName());
        assertEquals("期初单 " + openingNo + "；仓库：未设置 -> " + warehouseName, history.getDetail());
        assertEquals("OPENING_BALANCE", history.getBusinessType());
        assertEquals(openingNo, history.getBusinessNo());

        executeMigration();
        assertEquals("期初单 " + openingNo + "；仓库：未设置 -> " + warehouseName,
                devices.selectHistory(deviceId).get(0).getDetail());
    }

    private void executeMigration() {
        jdbc.update("""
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
                WHERE h.event_type = 'OPENING_BALANCE'
                """);
    }
}
