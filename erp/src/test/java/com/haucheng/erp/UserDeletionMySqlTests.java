package com.haucheng.erp;

import com.haucheng.erp.auth.CurrentUserContext;
import com.haucheng.erp.entity.SysUser;
import com.haucheng.erp.exception.BusinessException;
import com.haucheng.erp.mapper.AuthMapper;
import com.haucheng.erp.mapper.UserMapper;
import com.haucheng.erp.service.UserService;
import com.haucheng.erp.vo.CurrentUserView;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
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
class UserDeletionMySqlTests {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserMapper users;
    @Autowired private AuthMapper auth;
    @Autowired private UserService service;
    private SysUser operator;
    private SysUser target;

    @BeforeEach
    void setUp() {
        operator = user("operator");
        target = user("unused");
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) SELECT ?,id FROM sys_role WHERE role_code='SYSTEM_ADMIN'", operator.getId());
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) SELECT ?,id FROM sys_role WHERE role_code='EMPLOYEE'", target.getId());
        auth.insertToken(UUID.randomUUID().toString().replace("-", "").repeat(2), target.getId(), LocalDateTime.now().plusHours(1));
        CurrentUserView current = new CurrentUserView();
        current.setUserId(operator.getId());
        current.setRoles(List.of("SYSTEM_ADMIN"));
        current.setDataScope("ALL");
        CurrentUserContext.set(current);
    }

    @AfterEach
    void clearContext() { CurrentUserContext.clear(); }

    @Test
    void deletesUnusedAccountWithRolesAndTokensAndPreservesOperatorAudit() {
        service.delete(target.getId());

        assertNull(users.selectById(target.getId()));
        assertEquals(0, count("sys_user_role", "user_id", target.getId()));
        assertEquals(0, count("sys_access_token", "user_id", target.getId()));
        assertNotNull(users.selectById(operator.getId()));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM sys_operation_log WHERE operator_user_id=? AND operation_type='USER_DELETE' AND operation_target=?",
                Integer.class, operator.getId(), target.getId().toString()));
        assertThrows(BusinessException.class, () -> service.delete(target.getId()));
    }

    @Test
    void keepsAccountAndRelationsWhenDeviceHistoryReferencesIt() {
        String deviceCode = "DEL_DEVICE_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.update("INSERT INTO asset_devices(device_code,product_id,status) VALUES(?,NULL,'IN_STOCK')", deviceCode);
        Long deviceId = jdbc.queryForObject("SELECT id FROM asset_devices WHERE device_code=?", Long.class, deviceCode);
        jdbc.update("INSERT INTO asset_device_history(device_id,event_type,from_custodian_id) VALUES(?,'CREATE',?)",
                deviceId, target.getId());

        BusinessException error = assertThrows(BusinessException.class, () -> service.delete(target.getId()));

        assertTrue(error.getMessage().contains("设备历史"));
        assertTargetIntact();
        assertEquals(1, count("asset_device_history", "from_custodian_id", target.getId()));
    }

    @Test
    void reportsDepartmentAndAuditReferencesWithoutDeletingThem() {
        String code = "DEL_DEP_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.update("INSERT INTO sys_department(department_code,department_name,leader_id) VALUES(?,?,?)", code, code, target.getId());
        jdbc.update("INSERT INTO sys_operation_log(operator_user_id,operation_type) VALUES(?,'TEST_HISTORY')", target.getId());

        BusinessException error = assertThrows(BusinessException.class, () -> service.delete(target.getId()));

        assertTrue(error.getMessage().contains("部门负责人"));
        assertTrue(error.getMessage().contains("操作日志"));
        assertTargetIntact();
        assertEquals(1, count("sys_department", "leader_id", target.getId()));
        assertEquals(1, count("sys_operation_log", "operator_user_id", target.getId()));
    }

    @Test
    void migrationAddsDeletePermissionUnderUserManagementAndOnlyGrantsBuiltInAdmin() {
        assertTrue(auth.selectPermissions(operator.getId()).contains("system.user.delete"));
        assertFalse(auth.selectPermissions(target.getId()).contains("system.user.delete"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM sys_permission p JOIN sys_permission m ON m.id=p.parent_id WHERE p.permission_code='system.user.delete' AND m.permission_code='system.user.view'", Integer.class));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void unknownForeignKeyConflictRollsBackRoleAndTokenCleanup() {
        // 模拟未来新增的引用表，验证预查之外的数据库约束仍能回滚整个删除事务。
        String table = "reg_user_delete_" + UUID.randomUUID().toString().replace("-", "");
        try {
            jdbc.execute("CREATE TABLE " + table + " (user_id BIGINT NOT NULL, FOREIGN KEY(user_id) REFERENCES sys_user(id)) ENGINE=InnoDB");
            jdbc.update("INSERT INTO " + table + "(user_id) VALUES(?)", target.getId());

            BusinessException error = assertThrows(BusinessException.class, () -> service.delete(target.getId()));

            assertTrue(error.getMessage().contains("其他业务引用"));
            assertTargetIntact();
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM sys_operation_log WHERE operator_user_id=? AND operation_type='USER_DELETE'", Integer.class, operator.getId()));
        } finally {
            jdbc.execute("DROP TABLE IF EXISTS " + table);
            jdbc.update("DELETE FROM sys_operation_log WHERE operator_user_id=?", operator.getId());
            for (Long id : List.of(target.getId(), operator.getId())) {
                auth.deleteUserTokens(id);
                users.deleteRoles(id);
                users.deleteById(id);
            }
        }
    }

    private SysUser user(String name) {
        SysUser user = new SysUser();
        user.setUsername("DEL_" + name + "_" + UUID.randomUUID().toString().replace("-", ""));
        user.setRealName(name);
        user.setPasswordHash("test-hash");
        user.setStatus(true);
        users.insert(user);
        return user;
    }

    private void assertTargetIntact() {
        assertNotNull(users.selectById(target.getId()));
        assertEquals(1, count("sys_user_role", "user_id", target.getId()));
        assertEquals(1, count("sys_access_token", "user_id", target.getId()));
    }

    private int count(String table, String column, Long id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE " + column + "=?", Integer.class, id);
    }
}
