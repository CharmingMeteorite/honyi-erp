package com.haucheng.erp.service;

import com.haucheng.erp.auth.CurrentUserContext;
import com.haucheng.erp.entity.SysUser;
import com.haucheng.erp.exception.BusinessException;
import com.haucheng.erp.mapper.AuthMapper;
import com.haucheng.erp.mapper.RoleMapper;
import com.haucheng.erp.mapper.UserMapper;
import com.haucheng.erp.vo.CurrentUserView;
import com.haucheng.erp.vo.DepartmentBriefView;
import com.haucheng.erp.vo.RoleBriefView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {
    @Mock UserMapper users;
    @Mock RoleMapper roles;
    @Mock PasswordEncoder encoder;
    @Mock AuthMapper auth;
    @Mock OperationLogService operationLog;
    @InjectMocks UserService service;

    @AfterEach
    void clearContext() { CurrentUserContext.clear(); }

    @Test
    void selfDataScopeRestrictsUserPageToCurrentUser() {
        CurrentUserView current = new CurrentUserView();
        current.setUserId(9L);
        current.setDataScope("SELF");
        CurrentUserContext.set(current);
        when(users.selectPage(any(), any(), any(), any(), any(), anyInt(), anyInt())).thenReturn(List.of());
        when(users.count(any(), any(), any(), any(), any())).thenReturn(0L);

        service.getPage(null, null, null, 1, 20);

        verify(users).selectPage(any(), any(), eq(null), eq(null), eq(9L), eq(20), eq(0));
        verify(users).count(any(), any(), eq(null), eq(null), eq(9L));
    }

    @Test
    void deletesUnusedUserAndCleansRolesAndTokensBeforeRecordingOperatorAudit() {
        adminContext();
        unusedUser();
        when(users.deleteById(7L)).thenReturn(1);

        service.delete(7L);

        var order = inOrder(users, auth, operationLog);
        order.verify(users).selectByIdForUpdate(7L);
        order.verify(users).selectRoles(7L);
        order.verify(users).selectDeletionBlockers(7L);
        order.verify(auth).deleteUserTokens(7L);
        order.verify(users).deleteRoles(7L);
        order.verify(users).deleteById(7L);
        order.verify(operationLog).record("USER_DELETE", "7", "删除用户：mistake（误建账号）");
    }

    @Test
    void refusesToDeleteWithoutPermissionBeforeReadingTarget() {
        CurrentUserView current = new CurrentUserView();
        current.setUserId(9L);
        current.setDataScope("ALL");
        current.setPermissions(List.of("system.user.update", "system.user.disable"));
        CurrentUserContext.set(current);

        BusinessException error = assertThrows(BusinessException.class, () -> service.delete(7L));

        assertEquals(40300, error.getCode());
        verifyNoInteractions(users, auth, operationLog);
    }

    @Test
    void reportsMissingTarget() {
        adminContext();

        BusinessException error = assertThrows(BusinessException.class, () -> service.delete(7L));

        assertEquals(40400, error.getCode());
        assertNoDeletion();
    }

    @Test
    void refusesToDeleteCurrentAccount() {
        adminContext();
        SysUser user = new SysUser();
        user.setId(9L);
        when(users.selectByIdForUpdate(9L)).thenReturn(user);

        BusinessException error = assertThrows(BusinessException.class, () -> service.delete(9L));

        assertEquals("不能删除当前登录账号", error.getMessage());
        verify(users, never()).selectRoles(any());
        verify(users, never()).deleteRoles(any());
        verify(users, never()).deleteById(any());
        verifyNoInteractions(auth, operationLog);
    }

    @Test
    void refusesToDeleteSystemAdminIncludingDisabledAccount() {
        adminContext();
        SysUser user = unusedUser();
        user.setStatus(false);
        RoleBriefView role = new RoleBriefView();
        role.setRoleCode("SYSTEM_ADMIN");
        when(users.selectRoles(7L)).thenReturn(List.of(role));

        BusinessException error = assertThrows(BusinessException.class, () -> service.delete(7L));

        assertEquals("系统管理员账号不能删除", error.getMessage());
        verify(users, never()).selectDeletionBlockers(any());
        assertNoDeletion();
    }

    @Test
    void refusesToDeleteOutsideDepartmentDataScope() {
        CurrentUserView current = adminContext();
        current.setRoles(List.of());
        current.setPermissions(List.of("system.user.delete"));
        current.setDataScope("DEPARTMENT");
        DepartmentBriefView department = new DepartmentBriefView();
        department.setId(10L);
        current.setDepartment(department);
        unusedUser().setDepartmentId(20L);
        when(users.selectDepartmentTreeIds(10L)).thenReturn(List.of(10L, 11L));

        BusinessException error = assertThrows(BusinessException.class, () -> service.delete(7L));

        assertEquals(40300, error.getCode());
        assertNoDeletion();
    }

    @Test
    void reportsSpecificReferencesAndLeavesAccountRelationsUntouched() {
        adminContext();
        unusedUser();
        when(users.selectDeletionBlockers(7L)).thenReturn(List.of("部门负责人", "设备历史", "操作日志"));

        BusinessException error = assertThrows(BusinessException.class, () -> service.delete(7L));

        assertEquals(40900, error.getCode());
        assertTrue(error.getMessage().contains("部门负责人、设备历史、操作日志"));
        assertNoDeletion();
    }

    @Test
    void convertsConcurrentForeignKeyConflictAndDoesNotRecordSuccessfulDeletion() {
        adminContext();
        unusedUser();
        when(users.deleteById(7L)).thenThrow(new DataIntegrityViolationException("foreign key"));

        BusinessException error = assertThrows(BusinessException.class, () -> service.delete(7L));

        assertEquals(40900, error.getCode());
        verifyNoInteractions(operationLog);
    }

    private CurrentUserView adminContext() {
        CurrentUserView current = new CurrentUserView();
        current.setUserId(9L);
        current.setRoles(List.of("SYSTEM_ADMIN"));
        current.setDataScope("ALL");
        CurrentUserContext.set(current);
        return current;
    }

    private SysUser unusedUser() {
        SysUser user = new SysUser();
        user.setId(7L);
        user.setUsername("mistake");
        user.setRealName("误建账号");
        user.setStatus(true);
        when(users.selectByIdForUpdate(7L)).thenReturn(user);
        return user;
    }

    private void assertNoDeletion() {
        verify(users, never()).deleteRoles(any());
        verify(users, never()).deleteById(any());
        verifyNoInteractions(auth, operationLog);
    }
}
