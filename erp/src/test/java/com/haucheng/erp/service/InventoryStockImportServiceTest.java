package com.haucheng.erp.service;

import com.haucheng.erp.auth.CurrentUserContext;
import com.haucheng.erp.entity.AssetDevice;
import com.haucheng.erp.entity.InvOpeningBalance;
import com.haucheng.erp.entity.MdProduct;
import com.haucheng.erp.entity.MdUnit;
import com.haucheng.erp.entity.WhWarehouse;
import com.haucheng.erp.mapper.AssetDeviceMapper;
import com.haucheng.erp.mapper.OpeningBalanceMapper;
import com.haucheng.erp.mapper.ProductMapper;
import com.haucheng.erp.mapper.UnitMapper;
import com.haucheng.erp.mapper.UserMapper;
import com.haucheng.erp.mapper.WarehouseMapper;
import com.haucheng.erp.vo.CurrentUserView;
import com.haucheng.erp.vo.OpeningBalanceView;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.List;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InventoryStockImportServiceTest {
    private final WarehouseMapper warehouses = mock(WarehouseMapper.class);
    private final ProductMapper products = mock(ProductMapper.class);
    private final UnitMapper units = mock(UnitMapper.class);
    private final AssetDeviceMapper devices = mock(AssetDeviceMapper.class);
    private final OpeningBalanceMapper openings = mock(OpeningBalanceMapper.class);
    private final OpeningBalanceService openingService = mock(OpeningBalanceService.class);
    private final InventoryStockImportService service = new InventoryStockImportService(warehouses, products, units,
            devices, openings, openingService, new InventoryScopeService(mock(UserMapper.class)));

    @BeforeEach
    void setOperator() {
        CurrentUserView user = new CurrentUserView();
        user.setUserId(9L);
        user.setDataScope("ALL");
        CurrentUserContext.set(user);
    }

    @AfterEach
    void clearOperator() {
        CurrentUserContext.clear();
    }

    @Test
    void templateContainsExpectedSheetsHeadersAndValidation() throws Exception {
        byte[] bytes = service.createTemplate();
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertEquals("库存数据", workbook.getSheetAt(0).getSheetName());
            assertEquals("填写说明", workbook.getSheetAt(1).getSheetName());
            assertEquals("仓库编码", workbook.getSheetAt(0).getRow(0).getCell(0).getStringCellValue());
            assertEquals("物资编码", workbook.getSheetAt(0).getRow(0).getCell(1).getStringCellValue());
            assertEquals("期初数量", workbook.getSheetAt(0).getRow(0).getCell(2).getStringCellValue());
            assertEquals("设备编号（多个用分号分隔）", workbook.getSheetAt(0).getRow(0).getCell(3).getStringCellValue());
            assertEquals(1, workbook.getSheetAt(0).getDataValidations().size());
        }
    }

    @Test
    void previewResolvesQuantityProductAndCountsBlankRowsWithoutWriting() throws Exception {
        prepareQuantityProduct();

        var preview = service.preview(workbook(row("WH-01", "PR-01", 12.5, ""), null));

        assertTrue(preview.isImportable());
        assertEquals("WH-01", preview.getWarehouseCode());
        assertEquals(1, preview.getRowCount());
        assertEquals(1, preview.getSkippedBlankRows());
        assertEquals(0, preview.getErrorCount());
        assertEquals(new BigDecimal("12.5"), preview.getRows().get(0).getQuantity());
        verifyNoInteractions(openingService, openings);
    }

    @Test
    void previewReportsUnknownWarehouseAndProductAndPreventsImport() throws Exception {
        when(warehouses.selectByCode("BAD", null)).thenReturn(null);
        when(products.selectByCodeExact("MISSING")).thenReturn(null);

        var preview = service.preview(workbook(row("BAD", "MISSING", -2, "")));

        assertFalse(preview.isImportable());
        assertTrue(preview.getErrorCount() >= 3);
        assertTrue(preview.getErrors().stream().anyMatch(error -> error.getMessage().contains("仓库编码不存在")));
        assertTrue(preview.getErrors().stream().anyMatch(error -> error.getMessage().contains("物资编码不存在")));
        verifyNoInteractions(openingService);
    }

    @Test
    void importCreatesAndCompletesExistingOpeningFlow() throws Exception {
        prepareQuantityProduct();
        MockMultipartFile file = workbook(row("WH-01", "PR-01", 12.5, ""));
        OpeningBalanceView draft = new OpeningBalanceView();
        draft.setId(55L);
        draft.setStatus("DRAFT");
        draft.setOpeningNo("OB-55");
        OpeningBalanceView completed = new OpeningBalanceView();
        completed.setId(55L);
        completed.setStatus("COMPLETED");
        completed.setOpeningNo("OB-55");
        when(openings.selectByClientRequestId(any())).thenReturn(null);
        when(openingService.create(any())).thenReturn(draft);
        when(openingService.complete(55L)).thenReturn(completed);
        String sha = service.preview(file).getFileSha256();

        OpeningBalanceView result = service.importWorkbook(file,
                "a0c40a20-e59d-4a19-a05b-0a1085b8a812", sha);

        assertEquals("COMPLETED", result.getStatus());
        verify(openingService).create(any());
        verify(openingService).complete(55L);
    }

    @Test
    void completedRequestWithSameWorkbookIsReturnedWithoutApplyingAgain() throws Exception {
        prepareQuantityProduct();
        MockMultipartFile file = workbook(row("WH-01", "PR-01", 12.5, ""));
        String requestId = "a0c40a20-e59d-4a19-a05b-0a1085b8a812";
        String orderRequestId = "XLSX-A0C40A20E59D4A19A05B0A1085B8A812";
        String sha = service.preview(file).getFileSha256();
        InvOpeningBalance existing = new InvOpeningBalance();
        existing.setId(55L);
        existing.setWarehouseId(1L);
        existing.setStatus("COMPLETED");
        existing.setRemark("Excel库存导入 SHA256:" + sha);
        OpeningBalanceView saved = new OpeningBalanceView();
        saved.setId(55L);
        OpeningBalanceView.OpeningBalanceItemView item = new OpeningBalanceView.OpeningBalanceItemView();
        item.setProductId(2L);
        item.setQuantity(new BigDecimal("12.5000"));
        saved.setItems(List.of(item));
        when(openings.selectByClientRequestId(orderRequestId)).thenReturn(existing);
        when(openingService.getById(55L)).thenReturn(saved);

        OpeningBalanceView result = service.importWorkbook(file, requestId, sha);

        assertEquals(55L, result.getId());
        verify(openingService, never()).create(any());
        verify(openingService, never()).complete(any());
    }

    @Test
    void previewAcceptsEligibleDeviceAndReportsClaimedDevice() throws Exception {
        prepareDeviceProduct();
        AssetDevice device = eligibleDevice();
        when(devices.selectByCodes(List.of("DV-01"))).thenReturn(List.of(device));
        when(devices.countInventoryClaim(88L)).thenReturn(0, 1);

        var eligible = service.preview(workbook(row("WH-01", "PR-01", 1, "DV-01")));
        var claimed = service.preview(workbook(row("WH-01", "PR-01", 1, "DV-01")));

        assertTrue(eligible.isImportable());
        assertEquals(1, eligible.getRows().get(0).getDeviceCount());
        assertFalse(claimed.isImportable());
        assertTrue(claimed.getErrors().stream().anyMatch(error -> error.getMessage().contains("正式库存单据占用")));
    }

    @Test
    void completedDeviceImportCanBeReplayedAfterDeviceWasAssignedToWarehouse() throws Exception {
        prepareDeviceProduct();
        AssetDevice device = eligibleDevice();
        when(devices.selectByCodes(List.of("DV-01"))).thenReturn(List.of(device));
        when(devices.countInventoryClaim(88L)).thenReturn(0);
        MockMultipartFile file = workbook(row("WH-01", "PR-01", 1, "DV-01"));
        String requestId = "a0c40a20-e59d-4a19-a05b-0a1085b8a812";
        String orderRequestId = "XLSX-A0C40A20E59D4A19A05B0A1085B8A812";
        String sha = service.preview(file).getFileSha256();
        InvOpeningBalance existing = new InvOpeningBalance();
        existing.setId(55L);
        existing.setStatus("COMPLETED");
        existing.setRemark("Excel库存导入 SHA256:" + sha);
        OpeningBalanceView completed = new OpeningBalanceView();
        completed.setId(55L);
        completed.setStatus("COMPLETED");
        when(openings.selectByClientRequestId(orderRequestId)).thenReturn(null, existing);
        when(openingService.create(any())).thenReturn(completed);
        when(openingService.complete(55L)).thenReturn(completed);
        when(openingService.getById(55L)).thenReturn(completed);

        service.importWorkbook(file, requestId, sha);
        device.setWarehouseId(1L);
        OpeningBalanceView replay = service.importWorkbook(file, requestId, sha);

        assertEquals(55L, replay.getId());
        verify(openingService).create(any());
        verify(openingService).complete(55L);
        verify(openingService).getById(55L);
    }

    private void prepareQuantityProduct() {
        WhWarehouse warehouse = new WhWarehouse();
        warehouse.setId(1L);
        warehouse.setWarehouseCode("WH-01");
        warehouse.setWarehouseName("一号仓");
        warehouse.setStatus(true);
        when(warehouses.selectByCode("WH-01", null)).thenReturn(warehouse);

        MdProduct product = new MdProduct();
        product.setId(2L);
        product.setProductCode("PR-01");
        product.setProductName("演示物资");
        product.setProductType("QUANTITY");
        product.setUnitId(3L);
        product.setStatus(true);
        when(products.selectByCodeExact("PR-01")).thenReturn(product);
        MdUnit unit = new MdUnit();
        unit.setId(3L);
        unit.setUnitName("个");
        unit.setPrecisionScale(2);
        unit.setStatus(true);
        when(units.selectById(3L)).thenReturn(unit);
        when(devices.countByProduct(2L)).thenReturn(0);
    }

    private void prepareDeviceProduct() {
        WhWarehouse warehouse = new WhWarehouse();
        warehouse.setId(1L);
        warehouse.setWarehouseCode("WH-01");
        warehouse.setWarehouseName("一号仓");
        warehouse.setStatus(true);
        when(warehouses.selectByCode("WH-01", null)).thenReturn(warehouse);

        MdProduct product = new MdProduct();
        product.setId(2L);
        product.setProductCode("PR-01");
        product.setProductName("设备物资");
        product.setProductType("DEVICE");
        product.setUnitId(3L);
        product.setStatus(true);
        when(products.selectByCodeExact("PR-01")).thenReturn(product);
        MdUnit unit = new MdUnit();
        unit.setId(3L);
        unit.setUnitName("台");
        unit.setPrecisionScale(0);
        unit.setStatus(true);
        when(units.selectById(3L)).thenReturn(unit);
    }

    private AssetDevice eligibleDevice() {
        AssetDevice device = new AssetDevice();
        device.setId(88L);
        device.setDeviceCode("DV-01");
        device.setProductId(2L);
        device.setStatus("IN_STOCK");
        device.setDepartmentId(1L);
        return device;
    }

    private String[] row(String warehouse, String product, double quantity, String deviceCodes) {
        return new String[] {warehouse, product, String.valueOf(quantity), deviceCodes};
    }

    private MockMultipartFile workbook(String[]... sourceRows) throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("库存数据");
            var header = sheet.createRow(0);
            String[] headers = {"仓库编码", "物资编码", "期初数量", "设备编号（多个用分号分隔）"};
            for (int i = 0; i < headers.length; i++) header.createCell(i).setCellValue(headers[i]);
            for (int i = 0; i < sourceRows.length; i++) {
                var row = sheet.createRow(i + 1);
                if (sourceRows[i] == null) continue;
                row.createCell(0).setCellValue(sourceRows[i][0]);
                row.createCell(1).setCellValue(sourceRows[i][1]);
                if (!sourceRows[i][2].isBlank()) row.createCell(2).setCellValue(Double.parseDouble(sourceRows[i][2]));
                row.createCell(3).setCellValue(sourceRows[i][3]);
            }
            workbook.write(output);
            return new MockMultipartFile("file", "stock.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", output.toByteArray());
        }
    }
}
