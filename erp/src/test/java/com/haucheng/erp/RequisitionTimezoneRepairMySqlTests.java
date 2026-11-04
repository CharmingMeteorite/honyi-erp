package com.haucheng.erp;

import java.sql.Connection;
import java.time.LocalDateTime;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.init.ScriptUtils;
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
class RequisitionTimezoneRepairMySqlTests {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private DataSource dataSource;

    @Test
    void repairsOnlyEightHourRequisitionTimeSkewAndIsIdempotent() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        jdbc.update("""
                INSERT INTO sys_user(username,password_hash,real_name,status)
                VALUES(?,?,?,1)
                """, "TZ_" + suffix, "test-hash", "时区测试用户");
        Long userId = jdbc.queryForObject("SELECT id FROM sys_user WHERE username=?",
                Long.class, "TZ_" + suffix);
        jdbc.update("""
                INSERT INTO sys_department(department_code,department_name,status)
                VALUES(?,?,1)
                """, "TZ_DEP_" + suffix, "时区测试部门" + suffix);
        Long departmentId = jdbc.queryForObject("SELECT id FROM sys_department WHERE department_code=?",
                Long.class, "TZ_DEP_" + suffix);
        jdbc.update("""
                INSERT INTO wh_warehouses(warehouse_code,warehouse_name,status)
                VALUES(?,?,1)
                """, "TZ_WH_" + suffix, "时区测试仓库" + suffix);
        Long warehouseId = jdbc.queryForObject("SELECT id FROM wh_warehouses WHERE warehouse_code=?",
                Long.class, "TZ_WH_" + suffix);

        String orderNo = "TZ_REQ_" + suffix;
        jdbc.update("""
                INSERT INTO apply_requisitions(
                    order_no,client_request_id,warehouse_id,status,version,creator_user_id,department_id,
                    submitted_at,approver_user_id,approved_at,executor_user_id,executed_at,created_at
                ) VALUES(?,?,?,'COMPLETED',2,?,?,
                    DATE_SUB(CURRENT_TIMESTAMP,INTERVAL 8 HOUR),?,
                    DATE_SUB(CURRENT_TIMESTAMP,INTERVAL 8 HOUR),?,
                    DATE_SUB(CURRENT_TIMESTAMP,INTERVAL 8 HOUR),CURRENT_TIMESTAMP)
                """, orderNo, "TZ_CLIENT_" + suffix, warehouseId, userId, departmentId, userId, userId);
        Long orderId = jdbc.queryForObject("SELECT id FROM apply_requisitions WHERE order_no=?",
                Long.class, orderNo);
        for (String operation : new String[] {"REQUISITION_SUBMIT", "REQUISITION_APPROVE", "REQUISITION_ISSUE"}) {
            jdbc.update("""
                    INSERT INTO sys_operation_log(operator_user_id,operation_type,operation_target)
                    VALUES(?,?,?)
                    """, userId, operation, String.valueOf(orderId));
        }

        LocalDateTime submittedLog = jdbc.queryForObject("""
                SELECT created_at FROM sys_operation_log
                WHERE operation_type='REQUISITION_SUBMIT' AND operation_target=?
                """, LocalDateTime.class, String.valueOf(orderId));
        LocalDateTime approvedLog = jdbc.queryForObject("""
                SELECT created_at FROM sys_operation_log
                WHERE operation_type='REQUISITION_APPROVE' AND operation_target=?
                """, LocalDateTime.class, String.valueOf(orderId));
        LocalDateTime executedLog = jdbc.queryForObject("""
                SELECT created_at FROM sys_operation_log
                WHERE operation_type='REQUISITION_ISSUE' AND operation_target=?
                """, LocalDateTime.class, String.valueOf(orderId));

        executeMigration();
        assertActionTimes(orderId, submittedLog, approvedLog, executedLog);

        executeMigration();
        assertActionTimes(orderId, submittedLog, approvedLog, executedLog);
    }

    private void executeMigration() {
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try {
            ScriptUtils.executeSqlScript(connection,
                    new ClassPathResource("db/migration/V24__repair_requisition_action_timestamps.sql"));
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    private void assertActionTimes(Long orderId, LocalDateTime submitted, LocalDateTime approved, LocalDateTime executed) {
        var row = jdbc.queryForMap("SELECT submitted_at,approved_at,executed_at FROM apply_requisitions WHERE id=?",
                orderId);
        assertEquals(submitted, localDateTime(row.get("submitted_at")));
        assertEquals(approved, localDateTime(row.get("approved_at")));
        assertEquals(executed, localDateTime(row.get("executed_at")));
    }

    private LocalDateTime localDateTime(Object value) {
        return value instanceof LocalDateTime dateTime
                ? dateTime : ((java.sql.Timestamp) value).toLocalDateTime();
    }
}
