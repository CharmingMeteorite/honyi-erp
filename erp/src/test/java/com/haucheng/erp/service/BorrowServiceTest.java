package com.haucheng.erp.service;

import com.haucheng.erp.auth.CurrentUserContext;
import com.haucheng.erp.dto.BorrowCreateRequest;
import com.haucheng.erp.dto.InventoryOrderActionRequest;
import com.haucheng.erp.entity.AssetBorrowItem;
import com.haucheng.erp.entity.AssetBorrowOrder;
import com.haucheng.erp.entity.AssetDevice;
import com.haucheng.erp.entity.AssetDeviceHistory;
import com.haucheng.erp.mapper.AssetDeviceMapper;
import com.haucheng.erp.mapper.BorrowMapper;
import com.haucheng.erp.mapper.DepartmentMapper;
import com.haucheng.erp.mapper.ProductMapper;
import com.haucheng.erp.mapper.UserMapper;
import com.haucheng.erp.mapper.WarehouseMapper;
import com.haucheng.erp.vo.BorrowOrderView;
import com.haucheng.erp.vo.CurrentUserView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

class BorrowServiceTest {
    private final BorrowMapper borrows = mock(BorrowMapper.class);
    private final AssetDeviceMapper devices = mock(AssetDeviceMapper.class);
    private final DepartmentMapper departments = mock(DepartmentMapper.class);
    private final UserMapper users = mock(UserMapper.class);
    private final WarehouseMapper warehouses = mock(WarehouseMapper.class);
    private final ProductMapper products = mock(ProductMapper.class);
    private final InventoryScopeService scope = mock(InventoryScopeService.class);
    private final OperationLogService operationLog = mock(OperationLogService.class);
    private final BorrowService service = new BorrowService(borrows, devices, departments, users,
            warehouses, products, scope, operationLog);

    @BeforeEach
    void setUp() {
        CurrentUserView user = new CurrentUserView();
        user.setUserId(7L);
        user.setDataScope("ALL");
        user.setRoles(List.of());
        user.setPermissions(List.of("asset.borrow.create", "asset.borrow.submit"));
        CurrentUserContext.set(user);
    }

    @AfterEach
    void tearDown() {
        CurrentUserContext.clear();
    }

    @Test
    void employeeCreateWithoutApprovePermissionStaysPending() {
        AssetDevice device = device(11L, "AELOS-001");
        when(devices.selectById(11L)).thenReturn(device);
        when(borrows.countOpenBorrow(11L)).thenReturn(0);
        doAnswer(invocation -> {
            AssetBorrowOrder order = invocation.getArgument(0);
            order.setId(100L);
            return 1;
        }).when(borrows).insert(any());
        BorrowOrderView view = new BorrowOrderView();
        view.setId(100L);
        view.setStatus("PENDING");
        view.setCreatorUserId(7L);
        view.setVersion(0L);
        view.setExpectedReturnDate(LocalDate.now().plusDays(7));
        when(borrows.selectViewById(100L)).thenReturn(view);
        when(borrows.selectItems(100L)).thenReturn(List.of());

        BorrowOrderView result = service.create(request(11L));

        assertEquals("PENDING", result.getStatus());
        ArgumentCaptor<AssetBorrowItem> item = ArgumentCaptor.forClass(AssetBorrowItem.class);
        verify(borrows).insertItem(item.capture());
        assertEquals("AELOS-001", item.getValue().getDeviceCode());
        assertEquals("Aelos", item.getValue().getProductName());
    }

    @Test
    void managerCreateIsAutoApprovedAndRecorded() {
        CurrentUserContext.require().setPermissions(List.of("asset.borrow.create", "asset.borrow.approve"));
        AssetDevice device = device(12L, "AELOS-002");
        when(devices.selectById(12L)).thenReturn(device);
        when(borrows.countOpenBorrow(12L)).thenReturn(0);
        doAnswer(invocation -> {
            AssetBorrowOrder order = invocation.getArgument(0);
            order.setId(101L);
            return 1;
        }).when(borrows).insert(any());
        BorrowOrderView view = new BorrowOrderView();
        view.setId(101L);
        view.setStatus("APPROVED");
        view.setCreatorUserId(7L);
        view.setVersion(0L);
        view.setExpectedReturnDate(LocalDate.now().plusDays(7));
        when(borrows.selectViewById(101L)).thenReturn(view);
        when(borrows.selectItems(101L)).thenReturn(List.of());

        BorrowOrderView result = service.create(request(12L));

        assertEquals("APPROVED", result.getStatus());
        ArgumentCaptor<AssetBorrowOrder> order = ArgumentCaptor.forClass(AssetBorrowOrder.class);
        verify(borrows).insert(order.capture());
        assertEquals(7L, order.getValue().getApproverUserId());
        assertEquals("创建人具备借用审批权限，系统自动通过", order.getValue().getApproverComment());
    }

    @Test
    void executeMarksDevicesBorrowedAndWritesHistory() {
        AssetBorrowOrder order = order(200L, "APPROVED", 3L, "BRW-TEST");
        when(borrows.selectForUpdate(200L)).thenReturn(order);
        BorrowOrderView view = view(200L, "APPROVED", 3L);
        when(borrows.selectViewById(200L)).thenReturn(view);
        AssetBorrowItem item = new AssetBorrowItem();
        item.setDeviceId(11L);
        item.setDeviceCode("AELOS-001");
        when(borrows.selectItems(200L)).thenReturn(List.of(item));
        when(devices.selectById(11L)).thenReturn(device(11L, "AELOS-001"));
        when(borrows.borrowDevice(11L)).thenReturn(1);
        when(borrows.update(any())).thenReturn(1);

        service.execute(200L, action(3L));

        verify(borrows).borrowDevice(11L);
        ArgumentCaptor<AssetDeviceHistory> history = ArgumentCaptor.forClass(AssetDeviceHistory.class);
        verify(devices).insertHistory(history.capture());
        assertEquals("BORROW", history.getValue().getBusinessType());
        assertEquals("BRW-TEST", history.getValue().getBusinessNo());
        assertEquals("BORROWED", history.getValue().getToStatus());
        ArgumentCaptor<AssetBorrowOrder> updated = ArgumentCaptor.forClass(AssetBorrowOrder.class);
        verify(borrows).update(updated.capture());
        assertEquals("BORROWED", updated.getValue().getStatus());
    }

    @Test
    void executeRejectsWhenDeviceLeftStock() {
        AssetBorrowOrder order = order(201L, "APPROVED", 1L, "BRW-TEST2");
        when(borrows.selectForUpdate(201L)).thenReturn(order);
        when(borrows.selectViewById(201L)).thenReturn(view(201L, "APPROVED", 1L));
        AssetBorrowItem item = new AssetBorrowItem();
        item.setDeviceId(11L);
        item.setDeviceCode("AELOS-001");
        when(borrows.selectItems(201L)).thenReturn(List.of(item));
        AssetDevice borrowed = device(11L, "AELOS-001");
        borrowed.setStatus("BORROWED");
        when(devices.selectById(11L)).thenReturn(borrowed);

        org.junit.jupiter.api.Assertions.assertThrows(com.haucheng.erp.exception.BusinessException.class,
                () -> service.execute(201L, action(1L)));
        verify(borrows, never()).borrowDevice(anyLong());
    }

    private BorrowCreateRequest request(Long deviceId) {
        BorrowCreateRequest request = new BorrowCreateRequest();
        request.setBorrowDate(LocalDate.now());
        request.setExpectedReturnDate(LocalDate.now().plusDays(7));
        request.setBorrowerOrg("高桥金帆小学");
        request.setBorrowerName("张老师");
        request.setDeviceIds(List.of(deviceId));
        return request;
    }

    private InventoryOrderActionRequest action(Long version) {
        InventoryOrderActionRequest request = new InventoryOrderActionRequest();
        request.setVersion(version);
        return request;
    }

    private AssetBorrowOrder order(Long id, String status, Long version, String no) {
        AssetBorrowOrder order = new AssetBorrowOrder();
        order.setId(id);
        order.setStatus(status);
        order.setVersion(version == null ? 0 : version.intValue());
        order.setBorrowNo(no);
        order.setBorrowerName("张老师");
        order.setCreatorUserId(7L);
        return order;
    }

    private BorrowOrderView view(Long id, String status, Long version) {
        BorrowOrderView view = new BorrowOrderView();
        view.setId(id);
        view.setStatus(status);
        view.setVersion(version);
        view.setCreatorUserId(7L);
        view.setExpectedReturnDate(LocalDate.now().plusDays(7));
        return view;
    }

    private AssetDevice device(Long id, String code) {
        AssetDevice device = new AssetDevice();
        device.setId(id);
        device.setDeviceCode(code);
        device.setStatus("IN_STOCK");
        device.setSourceProductName("Aelos");
        return device;
    }
}
