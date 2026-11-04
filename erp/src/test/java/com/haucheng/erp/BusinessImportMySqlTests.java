package com.haucheng.erp;

import com.haucheng.erp.auth.CurrentUserContext;
import com.haucheng.erp.entity.SysUser;
import com.haucheng.erp.mapper.AssetDeviceMapper;
import com.haucheng.erp.mapper.UserMapper;
import com.haucheng.erp.service.BusinessImportService;
import com.haucheng.erp.service.BusinessImportWorkbookService;
import com.haucheng.erp.vo.CurrentUserView;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "ERP_MYSQL_TEST", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=${DB_URL}", "spring.datasource.username=${DB_USERNAME}",
        "spring.datasource.password=${DB_PASSWORD:}", "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.flyway.enabled=true", "erp.auth.seed-username=", "erp.auth.seed-password=",
        "mybatis.configuration.map-underscore-to-camel-case=true"
})
@Transactional
class BusinessImportMySqlTests {
    @Autowired private BusinessImportService service;
    @Autowired private BusinessImportWorkbookService workbookService;
    @Autowired private UserMapper users;
    @Autowired private AssetDeviceMapper devices;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        SysUser operator = new SysUser();
        operator.setUsername("BIZ_" + UUID.randomUUID().toString().replace("-", ""));
        operator.setRealName("业务导入测试");
        operator.setPasswordHash("test-hash");
        operator.setStatus(true);
        users.insert(operator);
        CurrentUserView current = new CurrentUserView();
        current.setUserId(operator.getId());
        current.setRoles(List.of("SYSTEM_ADMIN"));
        current.setPermissions(BusinessImportService.IMPORT_PERMISSIONS);
        current.setDataScope("ALL");
        CurrentUserContext.set(current);
    }

    @AfterEach
    void clearContext() {
        CurrentUserContext.clear();
    }

    @Test
    void previewsAndImportsCompleteSnapshotIdempotently() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String department = "部门" + suffix;
        String warehouse = "仓库" + suffix;
        String category = "分类" + suffix;
        String brand = "品牌" + suffix;
        String unit = "单位" + suffix;
        String deviceProduct = "设备物资" + suffix;
        String quantityProduct = "数量物资" + suffix;
        String inStockCode = "BIZ-A-" + suffix;
        String borrowedCode = "BIZ-B-" + suffix;
        MockMultipartFile file = workbook(
                row("部门", "", department, "", "", "", "0", "启用"),
                row("仓库", "", warehouse, "", department, "导入仓库", "启用"),
                row("物资分类", "", category, "", "", "0", "启用"),
                row("品牌", "", brand, "导入品牌", "启用"),
                row("计量单位", "", unit, "0", "启用"),
                row("物资档案", "", deviceProduct, "设备型", "", category, "", brand, "", unit,
                        "型号A", "规格A", "否", "否", "否", "否", "0", "0", "10", "", "启用"),
                row("物资档案", "", quantityProduct, "数量型", "", category, "", brand, "", unit,
                        "", "", "否", "否", "否", "否", "1", "0", "100", "", "启用"),
                row("设备台账", inStockCode, "", deviceProduct, "在库", "", warehouse, "SN-" + suffix, "",
                        "ASSET-" + suffix, department, "使用人原文", "保管人原文",
                        "管理人员原文", "位置原文", "", "", "", "", "", "设备备注", "设备注意"),
                row("设备台账", borrowedCode, "", "", "借出", "", "", "", "", "", department,
                        "借用人原文", "", "", "外借位置", "", "", "", "", "", "", ""),
                row("库存快照", "", warehouse, "", quantityProduct, "5")
        );

        var preview = service.preview(file, LocalDate.now());
        assertEquals(10, preview.getTotalRows());
        assertEquals(10, preview.getCreateRows());
        assertEquals(0, preview.getProblemRows());
        assertEquals(0, count("md_products", "product_name", quantityProduct));

        String requestKey = UUID.randomUUID().toString();
        String sha = preview.getFileSha256();
        var result = service.apply(file, LocalDate.now(), sha, requestKey);
        assertEquals("COMPLETED", result.getStatus(), result.getRows().stream()
                .filter(row -> List.of("物资分类", "品牌", "计量单位", "物资档案", "设备台账", "库存快照")
                        .contains(row.getSheetName()))
                .map(row -> row.getSheetName() + ":" + row.getExcelRow() + " "
                        + row.getResultStatus() + " " + row.getMessage())
                .collect(java.util.stream.Collectors.joining(" | ")));
        assertEquals(10, result.getCreateRows());
        assertEquals(1, count("md_products", "product_name", quantityProduct));
        assertEquals(2, count("asset_devices", "device_code", inStockCode) + count("asset_devices", "device_code", borrowedCode));

        Long warehouseId = jdbc.queryForObject("SELECT id FROM wh_warehouses WHERE warehouse_name=?",
                Long.class, warehouse);
        Long deviceProductId = jdbc.queryForObject("SELECT id FROM md_products WHERE product_name=?",
                Long.class, deviceProduct);
        Long quantityProductId = jdbc.queryForObject("SELECT id FROM md_products WHERE product_name=?",
                Long.class, quantityProduct);
        assertEquals(0, new java.math.BigDecimal("1.0000").compareTo(jdbc.queryForObject(
                "SELECT quantity FROM inv_stocks WHERE warehouse_id=? AND product_id=?",
                java.math.BigDecimal.class, warehouseId, deviceProductId)));
        assertEquals(0, new java.math.BigDecimal("5.0000").compareTo(jdbc.queryForObject(
                "SELECT quantity FROM inv_stocks WHERE warehouse_id=? AND product_id=?",
                java.math.BigDecimal.class, warehouseId, quantityProductId)));
        assertEquals(2, jdbc.queryForObject(
                "SELECT COUNT(*) FROM inv_stock_ledgers WHERE warehouse_id=? AND business_type='OPENING_BALANCE'",
                Integer.class, warehouseId));

        Long inStockId = jdbc.queryForObject("SELECT id FROM asset_devices WHERE device_code=?",
                Long.class, inStockCode);
        assertEquals(warehouseId, jdbc.queryForObject(
                "SELECT warehouse_id FROM asset_devices WHERE id=?", Long.class, inStockId));
        assertEquals("部门" + suffix, jdbc.queryForObject(
                "SELECT source_department_name FROM asset_devices WHERE id=?", String.class, inStockId));
        assertTrue(devices.selectHistory(inStockId).stream()
                .anyMatch(row -> "IMPORT_SNAPSHOT".equals(row.getEventType())));

        var replay = service.apply(file, LocalDate.now(), sha, requestKey);
        assertEquals(result.getBatchNo(), replay.getBatchNo());
        assertEquals(10, jdbc.queryForObject("SELECT COUNT(*) FROM imp_business_row WHERE batch_id=?",
                Integer.class, result.getBatchId()));

        var secondImport = service.apply(file, LocalDate.now(), sha, UUID.randomUUID().toString());
        assertEquals(0, secondImport.getCreateRows());
        assertEquals(10, secondImport.getSkipRows());
        assertEquals(2, jdbc.queryForObject(
                "SELECT COUNT(*) FROM inv_stock_ledgers WHERE warehouse_id=? AND business_type='OPENING_BALANCE'",
                Integer.class, warehouseId));
    }

    @Test
    void importsValidSubsetAndKeepsConflictsOut() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String validBrand = "有效品牌" + suffix;
        MockMultipartFile file = workbook(
                row("品牌", "", validBrand, "", "启用"),
                row("计量单位", "", "错误单位" + suffix, "99", "启用")
        );

        var result = service.apply(file, LocalDate.now(), workbookService.parse(file).sha256(),
                UUID.randomUUID().toString());

        assertEquals(1, result.getCreateRows());
        assertEquals(1, result.getFailedRows());
        assertEquals(1, count("md_brands", "brand_name", validBrand));
    }

    @Test
    void enforcesCreatePermissionPerRow() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        var current = CurrentUserContext.require();
        current.setRoles(List.of());
        current.setPermissions(List.of("system.brand.create"));
        String brand = "单权限品牌" + suffix;
        MockMultipartFile file = workbook(
                row("部门", "", "无权限部门" + suffix, "", "", "", "0", "启用"),
                row("品牌", "", brand, "", "启用")
        );

        var result = service.apply(file, LocalDate.now(), workbookService.parse(file).sha256(),
                UUID.randomUUID().toString());

        assertEquals(1, result.getCreateRows());
        assertEquals(1, result.getPermissionDeniedRows());
        assertEquals(1, count("md_brands", "brand_name", brand));
        assertEquals(0, count("sys_department", "department_name", "无权限部门" + suffix));
    }

    @Test
    void existingDifferenceBecomesConflictAndIsNotOverwritten() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String code = "BR-" + suffix;
        String name = "已有品牌" + suffix;
        jdbc.update("INSERT INTO md_brands(brand_code,brand_name,remark,status) VALUES(?,?,?,1)",
                code, name, "数据库备注");
        MockMultipartFile file = workbook(row("品牌", code, name, "Excel不同备注", "启用"));

        var result = service.apply(file, LocalDate.now(), workbookService.parse(file).sha256(),
                UUID.randomUUID().toString());

        assertEquals(0, result.getCreateRows());
        assertEquals(1, result.getConflictRows());
        assertEquals("数据库备注", jdbc.queryForObject(
                "SELECT remark FROM md_brands WHERE brand_code=?", String.class, code));
    }

    @Test
    void createsDepartmentAndCategoryHierarchiesInDependencyOrder() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String parentDepartmentCode = "DP-" + suffix;
        String childDepartmentCode = "DC-" + suffix;
        String parentCategoryCode = "CP-" + suffix;
        String childCategoryCode = "CC-" + suffix;
        MockMultipartFile file = workbook(
                row("部门", parentDepartmentCode, "父部门" + suffix, "", "", "", "0", "启用"),
                row("部门", childDepartmentCode, "子部门" + suffix, parentDepartmentCode,
                        "父部门" + suffix, "", "1", "启用"),
                row("物资分类", parentCategoryCode, "父分类" + suffix, "", "", "0", "启用"),
                row("物资分类", childCategoryCode, "子分类" + suffix, parentCategoryCode,
                        "父分类" + suffix, "1", "启用")
        );

        var result = service.apply(file, LocalDate.now(), workbookService.parse(file).sha256(),
                UUID.randomUUID().toString());

        assertEquals(4, result.getCreateRows());
        Long parentDepartmentId = jdbc.queryForObject(
                "SELECT id FROM sys_department WHERE department_code=?", Long.class, parentDepartmentCode);
        assertEquals(parentDepartmentId, jdbc.queryForObject(
                "SELECT parent_id FROM sys_department WHERE department_code=?", Long.class, childDepartmentCode));
        Long parentCategoryId = jdbc.queryForObject(
                "SELECT id FROM md_categories WHERE category_code=?", Long.class, parentCategoryCode);
        assertEquals(parentCategoryId, jdbc.queryForObject(
                "SELECT parent_id FROM md_categories WHERE category_code=?", Long.class, childCategoryCode));
    }

    private MockMultipartFile workbook(RowInput... lines) throws Exception {
        byte[] template = workbookService.createTemplate();
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(template));
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            var counts = new java.util.HashMap<String, Integer>();
            for (RowInput input : lines) {
                int rowIndex = counts.merge(input.sheet(), 1, Integer::sum);
                var row = workbook.getSheet(input.sheet()).createRow(rowIndex);
                for (int i = 0; i < input.values().size(); i++) {
                    row.createCell(i).setCellValue(input.values().get(i));
                }
            }
            workbook.write(output);
            return new MockMultipartFile("file", "business.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", output.toByteArray());
        }
    }

    private int count(String table, String column, String value) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE " + column + "=?",
                Integer.class, value);
    }

    private RowInput row(String sheet, String... values) {
        return new RowInput(sheet, List.of(values));
    }

    private record RowInput(String sheet, List<String> values) { }
}
