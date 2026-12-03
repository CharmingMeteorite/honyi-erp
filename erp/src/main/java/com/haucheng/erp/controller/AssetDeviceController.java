package com.haucheng.erp.controller;

import com.haucheng.erp.auth.RequirePermission;
import com.haucheng.erp.common.ApiResponse;
import com.haucheng.erp.common.PageResult;
import com.haucheng.erp.dto.DeviceCreateRequest;
import com.haucheng.erp.dto.DeviceCodeConfirmationRequest;
import com.haucheng.erp.dto.DeviceStatusRequest;
import com.haucheng.erp.dto.DeviceUpdateRequest;
import com.haucheng.erp.service.AssetDeviceService;
import com.haucheng.erp.service.DeviceLocationPreviewService;
import com.haucheng.erp.service.DeviceLocationImportService;
import com.haucheng.erp.vo.DeviceHistoryView;
import com.haucheng.erp.vo.DeviceView;
import com.haucheng.erp.vo.DepartmentBriefView;
import com.haucheng.erp.vo.UserOptionView;
import com.haucheng.erp.vo.ProductView;
import com.haucheng.erp.vo.DeviceLocationPreviewView;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.time.LocalDate;

@RestController
@RequestMapping("/api/assets/devices")
@RequiredArgsConstructor
@RequirePermission("system.device.view")
public class AssetDeviceController {
    private final AssetDeviceService service;
    private final DeviceLocationPreviewService locationPreview;
    private final DeviceLocationImportService locationImport;

    @GetMapping
    public ApiResponse<PageResult<DeviceView>> getPage(@RequestParam(required = false) String keyword,
                                                    @RequestParam(required = false) String status,
                                                    @RequestParam(required = false) Long productId,
                                                    @RequestParam(required = false) Long departmentId,
                                                    @RequestParam(required = false) Long userId,
                                                    @RequestParam(required = false) Integer page,
                                                    @RequestParam(required = false) Integer size) {
        return ApiResponse.success(service.getPage(keyword, status, productId, departmentId, userId, page, size));
    }

    @GetMapping("/options")
    public ApiResponse<List<ProductView>> getOptions(@RequestParam(required = false) String keyword,
                                                     @RequestParam(defaultValue = "true") boolean activeOnly) {
        return ApiResponse.success(service.getProductOptions(keyword, activeOnly));
    }

    @GetMapping("/options/departments")
    public ApiResponse<List<DepartmentBriefView>> departmentOptions(@RequestParam(defaultValue = "true") boolean activeOnly) {
        return ApiResponse.success(service.getDepartmentOptions(activeOnly));
    }

    @GetMapping("/options/users")
    public ApiResponse<PageResult<UserOptionView>> userOptions(@RequestParam(required = false) String keyword,
                                                              @RequestParam(required = false) Long departmentId,
                                                              @RequestParam(defaultValue = "true") boolean activeOnly,
                                                              @RequestParam(required = false) Integer page,
                                                              @RequestParam(required = false) Integer size) {
        return ApiResponse.success(service.getUserOptions(keyword, departmentId, activeOnly, page, size));
    }

    @GetMapping("/{id}") public ApiResponse<DeviceView> get(@PathVariable Long id) { return ApiResponse.success(service.getById(id)); }
    @GetMapping("/{id}/history") public ApiResponse<List<DeviceHistoryView>> history(@PathVariable Long id) { return ApiResponse.success(service.getHistory(id)); }
    @GetMapping("/location-template")
    @RequirePermission("system.device.create")
    public ResponseEntity<byte[]> locationTemplate() {
        byte[] bytes = locationPreview.createTemplate();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("教具位置台账模板.xlsx", StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .contentLength(bytes.length)
                .body(bytes);
    }
    @PostMapping(value = "/location-workbook-preview", consumes = "multipart/form-data")
    @RequirePermission("system.device.create")
    public ApiResponse<DeviceLocationPreviewView> previewLocationWorkbook(@RequestPart("file") MultipartFile file) {
        return ApiResponse.success(locationPreview.preview(file));
    }
    @PostMapping(value = "/location-workbook-reconcile", consumes = "multipart/form-data")
    @RequirePermission("system.device.create")
    public ApiResponse<DeviceLocationPreviewView> reconcileLocationWorkbook(
            @RequestPart("file") MultipartFile file, @RequestParam(required = false) Long productId,
            @RequestParam(required = false) String productConfirmationRef,
            @RequestPart(value = "confirmations", required = false) DeviceCodeConfirmationRequest[] confirmations,
            @RequestParam(defaultValue = "false") boolean authorizeSourceDisplayValues) {
        return ApiResponse.success(locationImport.reconcile(file, productId, productConfirmationRef,
                confirmations == null ? List.of() : List.of(confirmations), authorizeSourceDisplayValues));
    }
    @PostMapping(value = "/location-workbook-import", consumes = "multipart/form-data")
    @RequirePermission("system.device.create")
    public ApiResponse<DeviceLocationPreviewView> importLocationWorkbook(
            @RequestPart("file") MultipartFile file, @RequestParam(required = false) Long productId,
            @RequestParam LocalDate snapshotDate, @RequestParam String expectedSha256,
            @RequestParam String requestKey, @RequestParam(required = false) String productConfirmationRef,
            @RequestPart(value = "confirmations", required = false) DeviceCodeConfirmationRequest[] confirmations,
            @RequestParam(defaultValue = "false") boolean authorizeSourceDisplayValues) {
        return ApiResponse.success(locationImport.apply(file, productId, snapshotDate, expectedSha256, requestKey,
                productConfirmationRef, confirmations == null ? List.of() : List.of(confirmations),
                authorizeSourceDisplayValues));
    }
    @GetMapping("/location-import-batches/{requestKey}")
    @RequirePermission("system.device.create")
    public ApiResponse<DeviceLocationPreviewView> locationImportBatch(@PathVariable String requestKey) {
        return ApiResponse.success(locationImport.getBatch(requestKey));
    }
    @PostMapping @RequirePermission("system.device.create") public ApiResponse<DeviceView> create(@Valid @RequestBody DeviceCreateRequest request) { return ApiResponse.success(service.create(request)); }
    @PutMapping("/{id}") @RequirePermission("system.device.update") public ApiResponse<DeviceView> update(@PathVariable Long id, @Valid @RequestBody DeviceUpdateRequest request) { return ApiResponse.success(service.update(id, request)); }
    @PatchMapping("/{id}/status") @RequirePermission("system.device.status") public ApiResponse<DeviceView> status(@PathVariable Long id, @Valid @RequestBody DeviceStatusRequest request) { return ApiResponse.success(service.updateStatus(id, request)); }
}
