package com.haucheng.erp.controller;

import com.haucheng.erp.common.PageResult;
import com.haucheng.erp.auth.AuthInterceptor;
import com.haucheng.erp.auth.CurrentUserContext;
import com.haucheng.erp.exception.BusinessException;
import com.haucheng.erp.exception.GlobalExceptionHandler;
import com.haucheng.erp.service.AuthService;
import com.haucheng.erp.service.UserService;
import com.haucheng.erp.vo.CurrentUserView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class UserControllerTest {
    private UserService service;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        service = mock(UserService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new UserController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @AfterEach
    void clearContext() { CurrentUserContext.clear(); }

    @ParameterizedTest
    @CsvSource({"page,invalid", "size,invalid", "page,1.5", "size,1.5",
            "page,2147483648", "size,2147483648", "departmentId,invalid", "status,invalid"})
    void rejectsInvalidParameterTypes(String name, String value) throws Exception {
        mockMvc.perform(get("/api/system/users").param(name, value))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40002))
                .andExpect(jsonPath("$.message").value("请求参数类型不正确"))
                .andExpect(jsonPath("$.data").doesNotExist());
        verifyNoInteractions(service);
    }

    @Test
    void passesNormalParametersToService() throws Exception {
        when(service.getPage("张", true, 10L, 2, 5))
                .thenReturn(new PageResult<>(List.of(), 2, 5, 0));
        mockMvc.perform(get("/api/system/users").param("keyword", "张").param("status", "true")
                        .param("departmentId", "10").param("page", "2").param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.page").value(2))
                .andExpect(jsonPath("$.data.size").value(5));
        verify(service).getPage("张", true, 10L, 2, 5);
    }

    @Test
    void deletesUserWithDedicatedPermission() throws Exception {
        authenticatedMvc(List.of("system.user.delete"))
                .perform(delete("/api/system/users/7").header("Authorization", "Bearer delete-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").doesNotExist());
        verify(service).delete(7L);
    }

    @Test
    void deleteWithoutTokenIsUnauthorized() throws Exception {
        MockMvc secured = MockMvcBuilders.standaloneSetup(new UserController(service))
                .addInterceptors(new AuthInterceptor(mock(AuthService.class), new ObjectMapper())).build();

        secured.perform(delete("/api/system/users/7"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40100));
        verifyNoInteractions(service);
    }

    @Test
    void editAndDisablePermissionsDoNotPermitDeletion() throws Exception {
        authenticatedMvc(List.of("system.user.view", "system.user.update", "system.user.disable"))
                .perform(delete("/api/system/users/7").header("Authorization", "Bearer delete-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40300));
        verifyNoInteractions(service);
    }

    @Test
    void returnsSpecificDeletionConflictInStandardResponse() throws Exception {
        doThrow(BusinessException.conflict("用户关联了设备历史，不能删除，请使用停用"))
                .when(service).delete(7L);

        authenticatedMvc(List.of("system.user.delete"))
                .perform(delete("/api/system/users/7").header("Authorization", "Bearer delete-token"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(40900))
                .andExpect(jsonPath("$.message").value("用户关联了设备历史，不能删除，请使用停用"));
    }

    private MockMvc authenticatedMvc(List<String> permissions) {
        AuthService authentication = mock(AuthService.class);
        CurrentUserView current = new CurrentUserView();
        current.setUserId(9L);
        current.setDataScope("ALL");
        current.setPermissions(permissions);
        when(authentication.extractBearerToken("Bearer delete-token")).thenReturn("delete-token");
        when(authentication.authenticate("delete-token")).thenReturn(current);
        return MockMvcBuilders.standaloneSetup(new UserController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addInterceptors(new AuthInterceptor(authentication, new ObjectMapper())).build();
    }
}
