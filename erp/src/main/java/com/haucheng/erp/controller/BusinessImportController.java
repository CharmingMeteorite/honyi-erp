package com.haucheng.erp.controller;

import com.haucheng.erp.auth.RequirePermission;
import com.haucheng.erp.common.ApiResponse;
import com.haucheng.erp.common.PageResult;
import com.haucheng.erp.service.BusinessImportService;
import com.haucheng.erp.vo.BusinessImportView;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/data-import/business")
@RequiredArgsConstructor
@RequirePermission({
        "system.department.create", "system.warehouse.create", "system.category.create",
        "system.brand.create", "system.unit.create", "system.product.create",
        "system.device.create", "inventory.stock.opening"
})
public class BusinessImportController {
    private final BusinessImportService service;

    @GetMapping("/template")
    public ResponseEntity<byte[]> template() {
        byte[] bytes = service.createTemplate();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("完整业务数据导入模板.xlsx", StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .contentLength(bytes.length)
                .body(bytes);
    }

    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<BusinessImportView> preview(@RequestPart("file") MultipartFile file,
                                                   @RequestParam LocalDate snapshotDate) {
        return ApiResponse.success(service.preview(file, snapshotDate));
    }

    @PostMapping(value = "/apply", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<BusinessImportView> apply(@RequestPart("file") MultipartFile file,
                                                 @RequestParam LocalDate snapshotDate,
                                                 @RequestParam String expectedSha256,
                                                 @RequestParam String clientRequestId) {
        return ApiResponse.success(service.apply(file, snapshotDate, expectedSha256, clientRequestId));
    }

    @GetMapping("/batches")
    public ApiResponse<PageResult<BusinessImportView>> batches(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ApiResponse.success(service.getPage(keyword, page, size));
    }

    @GetMapping("/batches/{id}")
    public ApiResponse<BusinessImportView> batch(@PathVariable Long id) {
        return ApiResponse.success(service.getById(id));
    }

    @GetMapping("/batches/{id}/result")
    public ResponseEntity<byte[]> result(@PathVariable Long id) {
        byte[] bytes = service.createResultWorkbook(id);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("业务数据导入结果-" + id + ".xlsx", StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .contentLength(bytes.length)
                .body(bytes);
    }
}
