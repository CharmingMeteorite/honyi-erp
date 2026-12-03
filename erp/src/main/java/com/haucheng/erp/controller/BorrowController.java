package com.haucheng.erp.controller;

import com.haucheng.erp.auth.RequirePermission;
import com.haucheng.erp.common.ApiResponse;
import com.haucheng.erp.common.PageResult;
import com.haucheng.erp.dto.BorrowCreateRequest;
import com.haucheng.erp.dto.BorrowReturnRequest;
import com.haucheng.erp.dto.InventoryOrderActionRequest;
import com.haucheng.erp.service.BorrowService;
import com.haucheng.erp.vo.BorrowDeviceOptionView;
import com.haucheng.erp.vo.BorrowOrderView;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/assets/borrows")
@RequiredArgsConstructor
@RequirePermission("asset.borrow.view")
public class BorrowController {
    private final BorrowService borrows;

    @GetMapping
    public ApiResponse<PageResult<BorrowOrderView>> getPage(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Boolean overdue,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ApiResponse.success(borrows.getPage(status, keyword, overdue, page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<BorrowOrderView> getById(@PathVariable Long id) {
        return ApiResponse.success(borrows.getById(id));
    }

    @GetMapping("/options/devices")
    @RequirePermission("asset.borrow.create")
    public ApiResponse<List<BorrowDeviceOptionView>> deviceOptions(@RequestParam(required = false) String keyword) {
        return ApiResponse.success(borrows.getDeviceOptions(keyword));
    }

    @PostMapping
    @RequirePermission("asset.borrow.create")
    public ApiResponse<BorrowOrderView> create(@Valid @RequestBody BorrowCreateRequest request) {
        return ApiResponse.success(borrows.create(request));
    }

    @PostMapping("/{id}/approve")
    @RequirePermission("asset.borrow.approve")
    public ApiResponse<BorrowOrderView> approve(@PathVariable Long id, @Valid @RequestBody InventoryOrderActionRequest request) {
        return ApiResponse.success(borrows.approve(id, request));
    }

    @PostMapping("/{id}/reject")
    @RequirePermission("asset.borrow.approve")
    public ApiResponse<BorrowOrderView> reject(@PathVariable Long id, @Valid @RequestBody InventoryOrderActionRequest request) {
        return ApiResponse.success(borrows.reject(id, request));
    }

    @PostMapping("/{id}/execute")
    @RequirePermission("asset.borrow.execute")
    public ApiResponse<BorrowOrderView> execute(@PathVariable Long id, @Valid @RequestBody InventoryOrderActionRequest request) {
        return ApiResponse.success(borrows.execute(id, request));
    }

    @PostMapping("/{id}/return")
    @RequirePermission("asset.borrow.return")
    public ApiResponse<BorrowOrderView> returnDevices(@PathVariable Long id, @Valid @RequestBody BorrowReturnRequest request) {
        return ApiResponse.success(borrows.returnDevices(id, request));
    }

    @PostMapping("/{id}/cancel")
    @RequirePermission("asset.borrow.cancel")
    public ApiResponse<BorrowOrderView> cancel(@PathVariable Long id, @Valid @RequestBody InventoryOrderActionRequest request) {
        return ApiResponse.success(borrows.cancel(id, request));
    }
}
