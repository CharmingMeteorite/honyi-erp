package com.haucheng.erp.controller;

import com.haucheng.erp.dto.DeviceCodeConfirmationRequest;
import com.haucheng.erp.service.AssetDeviceService;
import com.haucheng.erp.service.DeviceLocationImportService;
import com.haucheng.erp.service.DeviceLocationPreviewService;
import com.haucheng.erp.vo.DeviceLocationPreviewView;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AssetDeviceLocationImportControllerTest {
    private DeviceLocationImportService importService;
    private MockMvc mockMvc;
    private final MockMultipartFile file = new MockMultipartFile("file", "sample.xlsx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[] {1});
    private final MockMultipartFile confirmations = new MockMultipartFile("confirmations", "confirmations.json",
            "application/json", "[{\"excelRow\":18,\"rawCode\":\"A 01\",\"storedCode\":\"A 01\","
                    .concat("\"codeCellType\":\"STRING\",\"status\":\"CONFIRMED_CORRECTED\","
                            + "\"confirmedCode\":\"A01\",\"evidence\":\"label check\"}]")
                    .getBytes(StandardCharsets.UTF_8));

    @BeforeEach
    void setUp() {
        importService = mock(DeviceLocationImportService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new AssetDeviceController(
                mock(AssetDeviceService.class), mock(DeviceLocationPreviewService.class), importService)).build();
    }

    @Test
    void bindsProductConfirmationAndRowDecisionForReconcile() throws Exception {
        when(importService.reconcile(any(), eq(9L), eq("approval-1"), anyList(), eq(false)))
                .thenReturn(new DeviceLocationPreviewView());

        mockMvc.perform(multipart("/api/assets/devices/location-workbook-reconcile")
                        .file(file).file(confirmations).param("productId", "9")
                        .param("productConfirmationRef", "approval-1"))
                .andExpect(status().isOk());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DeviceCodeConfirmationRequest>> rows = ArgumentCaptor.forClass(List.class);
        verify(importService).reconcile(any(), eq(9L), eq("approval-1"), rows.capture(), eq(false));
        assertEquals(18, rows.getValue().get(0).getExcelRow());
        assertEquals("A 01", rows.getValue().get(0).getStoredCode());
        assertEquals("A01", rows.getValue().get(0).getConfirmedCode());
    }

    @Test
    void bindsSameDecisionForImport() throws Exception {
        when(importService.apply(any(), eq(9L), eq(LocalDate.of(2026, 10, 23)),
                eq("hash"), eq("request-key"), eq("approval-1"), anyList(), eq(false)))
                .thenReturn(new DeviceLocationPreviewView());

        mockMvc.perform(multipart("/api/assets/devices/location-workbook-import")
                        .file(file).file(confirmations).param("productId", "9")
                        .param("snapshotDate", "2026-10-23").param("expectedSha256", "hash")
                        .param("requestKey", "request-key").param("productConfirmationRef", "approval-1"))
                .andExpect(status().isOk());

        verify(importService).apply(any(), eq(9L), eq(LocalDate.of(2026, 10, 23)),
                eq("hash"), eq("request-key"), eq("approval-1"), argThat(rows -> rows.size() == 1
                        && "CONFIRMED_CORRECTED".equals(rows.get(0).getStatus())), eq(false));
    }
}
