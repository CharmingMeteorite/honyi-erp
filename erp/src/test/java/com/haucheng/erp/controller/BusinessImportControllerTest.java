package com.haucheng.erp.controller;

import com.haucheng.erp.auth.AuthInterceptor;
import com.haucheng.erp.auth.CurrentUserContext;
import com.haucheng.erp.service.AuthService;
import com.haucheng.erp.service.BusinessImportService;
import com.haucheng.erp.vo.BusinessImportView;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class BusinessImportControllerTest {
    private final BusinessImportService service = mock(BusinessImportService.class);
    private final MockMultipartFile file = new MockMultipartFile("file", "business.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[] {1});

    @AfterEach
    void clearContext() { CurrentUserContext.clear(); }

    @Test
    void previewAcceptsAnyRelevantCreatePermission() throws Exception {
        when(service.preview(any(), eq(LocalDate.of(2026, 10, 29)))).thenReturn(new BusinessImportView());

        secured(List.of("system.brand.create")).perform(multipart("/api/data-import/business/preview")
                        .file(file).param("snapshotDate", "2026-10-29")
                        .header("Authorization", "Bearer token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(service).preview(any(), eq(LocalDate.of(2026, 10, 29)));
    }

    @Test
    void unrelatedPermissionIsForbidden() throws Exception {
        secured(List.of("notification.view")).perform(multipart("/api/data-import/business/preview")
                        .file(file).param("snapshotDate", "2026-10-29")
                        .header("Authorization", "Bearer token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(40300));
        verifyNoInteractions(service);
    }

    @Test
    void applyBindsIdempotencyParameters() throws Exception {
        when(service.apply(any(), eq(LocalDate.of(2026, 10, 29)), eq("hash"), eq("request-id")))
                .thenReturn(new BusinessImportView());

        secured(List.of("system.device.create")).perform(multipart("/api/data-import/business/apply")
                        .file(file).param("snapshotDate", "2026-10-29")
                        .param("expectedSha256", "hash").param("clientRequestId", "request-id")
                        .header("Authorization", "Bearer token"))
                .andExpect(status().isOk());

        verify(service).apply(any(), eq(LocalDate.of(2026, 10, 29)), eq("hash"), eq("request-id"));
    }

    private MockMvc secured(List<String> permissions) {
        AuthService auth = mock(AuthService.class);
        var user = new com.haucheng.erp.vo.CurrentUserView();
        user.setUserId(1L);
        user.setDataScope("ALL");
        user.setPermissions(permissions);
        when(auth.extractBearerToken("Bearer token")).thenReturn("token");
        when(auth.authenticate("token")).thenReturn(user);
        return MockMvcBuilders.standaloneSetup(new BusinessImportController(service))
                .addInterceptors(new AuthInterceptor(auth, new ObjectMapper())).build();
    }
}
