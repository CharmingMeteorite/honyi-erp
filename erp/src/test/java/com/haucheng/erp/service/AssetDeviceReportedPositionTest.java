package com.haucheng.erp.service;

import com.haucheng.erp.auth.CurrentUserContext;
import com.haucheng.erp.dto.DeviceCreateRequest;
import com.haucheng.erp.dto.DeviceUpdateRequest;
import com.haucheng.erp.entity.AssetDevice;
import com.haucheng.erp.entity.AssetDeviceHistory;
import com.haucheng.erp.entity.MdProduct;
import com.haucheng.erp.exception.BusinessException;
import com.haucheng.erp.mapper.AssetDeviceMapper;
import com.haucheng.erp.mapper.DepartmentMapper;
import com.haucheng.erp.mapper.ProductMapper;
import com.haucheng.erp.mapper.UserMapper;
import com.haucheng.erp.vo.CurrentUserView;
import com.haucheng.erp.vo.DeviceView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AssetDeviceReportedPositionTest {
    private final AssetDeviceMapper devices = mock(AssetDeviceMapper.class);
    private final ProductMapper products = mock(ProductMapper.class);
    private final AssetDeviceService service = new AssetDeviceService(devices, products,
            mock(DepartmentMapper.class), mock(UserMapper.class), mock(OperationLogService.class),
            mock(DepartmentService.class), mock(UserService.class));

    @BeforeEach
    void setOperator() {
        CurrentUserView operator = new CurrentUserView();
        operator.setUserId(7L);
        operator.setDataScope("ALL");
        CurrentUserContext.set(operator);
    }

    @AfterEach
    void clearOperator() {
        CurrentUserContext.clear();
    }

    @Test
    void createKeepsReportedNamesExactlyAndRecordsThemInHistory() {
        when(products.selectByIdForUpdate(2L)).thenReturn(product());
        when(devices.selectViewById(1L)).thenReturn(view());
        when(devices.selectHistory(1L)).thenReturn(List.of());
        doAnswer(invocation -> {
            invocation.getArgument(0, AssetDevice.class).setId(1L);
            return 1;
        }).when(devices).insert(any());
        DeviceCreateRequest request = new DeviceCreateRequest();
        request.setDeviceCode("KW001");
        request.setProductId(2L);
        request.setReportedManagerName(" 张三 ");
        request.setReportedLocationName("学校（测试） ");

        service.create(request);

        ArgumentCaptor<AssetDevice> saved = ArgumentCaptor.forClass(AssetDevice.class);
        verify(devices).insert(saved.capture());
        assertEquals(" 张三 ", saved.getValue().getReportedManagerName());
        assertEquals("学校（测试） ", saved.getValue().getReportedLocationName());
        ArgumentCaptor<AssetDeviceHistory> history = ArgumentCaptor.forClass(AssetDeviceHistory.class);
        verify(devices).insertHistory(history.capture());
        assertEquals("学校（测试） ", history.getValue().getToReportedLocationName());
        assertEquals(7L, history.getValue().getOperatorUserId());
    }

    @Test
    void snapshotCreationRecordsBorrowedStateWithoutInventoryOrBorrowDocument() {
        when(products.selectByIdForUpdate(2L)).thenReturn(product());
        DeviceView savedView = view();
        savedView.setStatus("BORROWED");
        when(devices.selectViewById(1L)).thenReturn(savedView);
        when(devices.selectHistory(1L)).thenReturn(List.of());
        doAnswer(invocation -> {
            invocation.getArgument(0, AssetDevice.class).setId(1L);
            return 1;
        }).when(devices).insert(any());

        service.createFromLocationSnapshot("KW001", 2L, "可旺", " 张三 ", "学校（测试） ",
                "LOC-test", 18, false);

        ArgumentCaptor<AssetDevice> saved = ArgumentCaptor.forClass(AssetDevice.class);
        verify(devices).insert(saved.capture());
        assertEquals("BORROWED", saved.getValue().getStatus());
        assertEquals(" 张三 ", saved.getValue().getReportedManagerName());
        assertEquals("学校（测试） ", saved.getValue().getReportedLocationName());
        assertEquals("可旺", saved.getValue().getSourceProductName());
        assertEquals(null, saved.getValue().getWarehouseId());
        ArgumentCaptor<AssetDeviceHistory> history = ArgumentCaptor.forClass(AssetDeviceHistory.class);
        verify(devices).insertHistory(history.capture());
        assertEquals("BORROWED", history.getValue().getToStatus());
        assertEquals(null, history.getValue().getBusinessType());
        assertEquals(null, history.getValue().getBusinessNo());
    }

    @Test
    void snapshotCreationAllowsNullProductButOrdinaryCreateStillRequiresOne() {
        DeviceView unlinkedView = new DeviceView();
        unlinkedView.setId(1L);
        unlinkedView.setStatus("BORROWED");
        when(devices.selectViewById(1L)).thenReturn(unlinkedView);
        when(devices.selectHistory(1L)).thenReturn(List.of());
        doAnswer(invocation -> {
            invocation.getArgument(0, AssetDevice.class).setId(1L);
            return 1;
        }).when(devices).insert(any());

        service.createFromLocationSnapshot("KW002", null, "", "", "LOC-test", 19);

        ArgumentCaptor<AssetDevice> snapshot = ArgumentCaptor.forClass(AssetDevice.class);
        verify(devices).insert(snapshot.capture());
        assertEquals(null, snapshot.getValue().getProductId());
        assertEquals(null, snapshot.getValue().getReportedManagerName());
        assertEquals(null, snapshot.getValue().getReportedLocationName());
        verifyNoInteractions(products);

        assertThrows(BusinessException.class, () -> service.create(new DeviceCreateRequest()));
        verify(devices, org.mockito.Mockito.times(1)).insert(any());
    }

    @Test
    void businessSnapshotCanPreserveAuthorizedSourceCodeWhitespace() {
        when(products.selectByIdForUpdate(2L)).thenReturn(product());
        when(devices.selectViewById(1L)).thenReturn(view());
        when(devices.selectHistory(1L)).thenReturn(List.of());
        doAnswer(invocation -> {
            invocation.getArgument(0, AssetDevice.class).setId(1L);
            return 1;
        }).when(devices).insert(any());
        AssetDevice source = new AssetDevice();
        source.setDeviceCode("6B03 ");
        source.setProductId(2L);
        source.setStatus("IN_USE");

        service.createFromBusinessSnapshot(source, "BIZ-test", 42, true);

        ArgumentCaptor<AssetDevice> saved = ArgumentCaptor.forClass(AssetDevice.class);
        verify(devices).insert(saved.capture());
        assertEquals("6B03 ", saved.getValue().getDeviceCode());
    }

    @Test
    void editRecordsBeforeAndAfterReportedPosition() {
        AssetDevice old = existing();
        when(devices.selectByIdForUpdate(1L)).thenReturn(old);
        when(devices.selectInventoryClaim(1L)).thenReturn(null);
        when(products.selectById(2L)).thenReturn(product());
        when(devices.selectViewById(1L)).thenReturn(view());
        when(devices.selectHistory(1L)).thenReturn(List.of());
        DeviceUpdateRequest request = new DeviceUpdateRequest();
        request.setReportedManagerName("李四");
        request.setReportedLocationName("学校（新址）");

        service.update(1L, request);

        ArgumentCaptor<AssetDeviceHistory> history = ArgumentCaptor.forClass(AssetDeviceHistory.class);
        verify(devices).insertHistory(history.capture());
        assertEquals("张三", history.getValue().getFromReportedManagerName());
        assertEquals("李四", history.getValue().getToReportedManagerName());
        assertEquals("学校（原址）", history.getValue().getFromReportedLocationName());
        assertEquals("学校（新址）", history.getValue().getToReportedLocationName());
    }

    @Test
    void omittedFieldsInExistingClientsPreserveReportedPosition() {
        when(devices.selectByIdForUpdate(1L)).thenReturn(existing());
        when(devices.selectInventoryClaim(1L)).thenReturn(null);
        when(products.selectById(2L)).thenReturn(product());
        when(devices.selectViewById(1L)).thenReturn(view());
        when(devices.selectHistory(1L)).thenReturn(List.of());

        service.update(1L, new DeviceUpdateRequest());

        ArgumentCaptor<AssetDevice> saved = ArgumentCaptor.forClass(AssetDevice.class);
        verify(devices).update(saved.capture());
        assertEquals("张三", saved.getValue().getReportedManagerName());
        assertEquals("学校（原址）", saved.getValue().getReportedLocationName());
        verify(devices, never()).insertHistory(any());
    }

    @Test
    void unlinkedSnapshotDeviceCanStillBeQueriedAndEdited() {
        AssetDevice old = existing();
        old.setProductId(null);
        old.setStatus("BORROWED");
        when(devices.selectByIdForUpdate(1L)).thenReturn(old);
        when(devices.selectInventoryClaim(1L)).thenReturn(null);
        DeviceView unlinkedView = new DeviceView();
        unlinkedView.setId(1L);
        unlinkedView.setStatus("BORROWED");
        when(devices.selectViewById(1L)).thenReturn(unlinkedView);
        when(devices.selectHistory(1L)).thenReturn(List.of());
        DeviceUpdateRequest request = new DeviceUpdateRequest();
        request.setReportedManagerName("李四");

        DeviceView result = service.update(1L, request);

        assertEquals(null, result.getProductId());
        ArgumentCaptor<AssetDevice> saved = ArgumentCaptor.forClass(AssetDevice.class);
        verify(devices).update(saved.capture());
        assertEquals(null, saved.getValue().getProductId());
        assertEquals("李四", saved.getValue().getReportedManagerName());
        verifyNoInteractions(products);
    }

    @Test
    void createRejectsReportedPositionTooLongBeforeInsert() {
        when(products.selectByIdForUpdate(2L)).thenReturn(product());
        DeviceCreateRequest request = new DeviceCreateRequest();
        request.setProductId(2L);
        request.setReportedLocationName("地".repeat(256));

        assertThrows(BusinessException.class, () -> service.create(request));

        verify(devices, never()).insert(any());
    }

    private MdProduct product() {
        MdProduct product = new MdProduct();
        product.setId(2L);
        product.setStatus(true);
        product.setProductType("DEVICE");
        return product;
    }

    private AssetDevice existing() {
        AssetDevice device = new AssetDevice();
        device.setId(1L);
        device.setProductId(2L);
        device.setStatus("IN_STOCK");
        device.setReportedManagerName("张三");
        device.setReportedLocationName("学校（原址）");
        return device;
    }

    private DeviceView view() {
        DeviceView view = new DeviceView();
        view.setId(1L);
        view.setStatus("IN_STOCK");
        return view;
    }
}
