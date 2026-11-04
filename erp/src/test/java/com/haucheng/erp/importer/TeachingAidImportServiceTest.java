package com.haucheng.erp.importer;

import com.haucheng.erp.mapper.AssetDeviceMapper;
import com.haucheng.erp.mapper.DepartmentMapper;
import com.haucheng.erp.mapper.OpeningBalanceMapper;
import com.haucheng.erp.mapper.UserMapper;
import com.haucheng.erp.service.AssetDeviceService;
import com.haucheng.erp.service.BrandService;
import com.haucheng.erp.service.CategoryService;
import com.haucheng.erp.service.DepartmentService;
import com.haucheng.erp.service.OpeningBalanceService;
import com.haucheng.erp.service.ProductService;
import com.haucheng.erp.service.UnitService;
import com.haucheng.erp.service.WarehouseService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TeachingAidImportServiceTest {
    private final TeachingAidManifestReader reader = mock(TeachingAidManifestReader.class);
    private final TeachingAidSnapshotLoader snapshotLoader = mock(TeachingAidSnapshotLoader.class);
    private final TeachingAidReconciler reconciler = mock(TeachingAidReconciler.class);
    private final TeachingAidAuditService auditService = mock(TeachingAidAuditService.class);
    private final UserMapper users = mock(UserMapper.class);
    private final DepartmentMapper departments = mock(DepartmentMapper.class);
    private final OpeningBalanceMapper openings = mock(OpeningBalanceMapper.class);
    private final AssetDeviceMapper devices = mock(AssetDeviceMapper.class);
    private final DepartmentService departmentService = mock(DepartmentService.class);
    private final CategoryService categoryService = mock(CategoryService.class);
    private final BrandService brandService = mock(BrandService.class);
    private final UnitService unitService = mock(UnitService.class);
    private final ProductService productService = mock(ProductService.class);
    private final WarehouseService warehouseService = mock(WarehouseService.class);
    private final AssetDeviceService assetDeviceService = mock(AssetDeviceService.class);
    private final OpeningBalanceService openingBalanceService = mock(OpeningBalanceService.class);
    private final TeachingAidImportProperties properties = new TeachingAidImportProperties();

    private final TeachingAidImportService service = new TeachingAidImportService(
            reader, snapshotLoader, reconciler, auditService, properties, new ObjectMapper(),
            users, departments, openings, devices, departmentService, categoryService, brandService,
            unitService, productService, warehouseService, assetDeviceService, openingBalanceService);

    @Test
    void previewReturnsBlockedReportWithoutTouchingWriteServices() {
        TeachingAidImportManifest manifest = manifest();
        TeachingAidImportPlan plan = plan();
        plan.getBlockers().add("测试阻塞");
        when(reader.read(any())).thenReturn(manifest);
        when(snapshotLoader.load(any())).thenReturn(new TeachingAidSnapshot());
        when(reconciler.reconcile(any(), any())).thenReturn(plan);

        TeachingAidImportReport report = service.preview(Path.of("manifest.json"));

        assertEquals("BLOCKED", report.getStatus());
        assertTrue(report.getBlockers().contains("测试阻塞"));
        verifyNoInteractions(auditService, assetDeviceService, openingBalanceService,
                departmentService, categoryService, brandService, unitService, productService, warehouseService);
    }

    @Test
    void applyRejectsBlockersBeforeCreatingAuditBatchOrWriting() {
        TeachingAidImportManifest manifest = manifest();
        TeachingAidImportPlan plan = plan();
        plan.getBlockers().add("测试阻塞");
        when(reader.read(any())).thenReturn(manifest);
        when(snapshotLoader.load(any())).thenReturn(new TeachingAidSnapshot());
        when(reconciler.reconcile(any(), any())).thenReturn(plan);

        TeachingAidImportException ex = assertThrows(TeachingAidImportException.class,
                () -> service.apply(Path.of("manifest.json"), false));

        assertEquals("BLOCKED", ex.getReport().getStatus());
        assertTrue(ex.getReport().getBlockers().contains("测试阻塞"));
        verifyNoInteractions(auditService, assetDeviceService, openingBalanceService,
                departmentService, categoryService, brandService, unitService, productService, warehouseService);
    }

    @Test
    void applyRejectsUnresolvedCustodianUnlessExplicitlyAllowed() {
        TeachingAidImportManifest manifest = manifest();
        TeachingAidImportPlan plan = plan();
        plan.getSummary().setUnresolvedCustodianRows(1);
        when(reader.read(any())).thenReturn(manifest);
        when(snapshotLoader.load(any())).thenReturn(new TeachingAidSnapshot());
        when(reconciler.reconcile(any(), any())).thenReturn(plan);

        TeachingAidImportException ex = assertThrows(TeachingAidImportException.class,
                () -> service.apply(Path.of("manifest.json"), false));

        assertEquals("BLOCKED", ex.getReport().getStatus());
        assertTrue(ex.getReport().getBlockers().stream().anyMatch(b -> b.contains("保管人")));
        verifyNoInteractions(auditService, assetDeviceService, openingBalanceService);
    }

    @Test
    void applyRequiresV19AuditTablesBeforeWriting() {
        TeachingAidImportManifest manifest = manifest();
        TeachingAidImportPlan plan = plan();
        plan.getSummary().setUnresolvedCustodianRows(1);
        when(reader.read(any())).thenReturn(manifest);
        when(snapshotLoader.load(any())).thenReturn(new TeachingAidSnapshot());
        when(reconciler.reconcile(any(), any())).thenReturn(plan);
        when(auditService.schemaReady()).thenReturn(false);

        TeachingAidImportException ex = assertThrows(TeachingAidImportException.class,
                () -> service.apply(Path.of("manifest.json"), true));

        assertEquals("BLOCKED", ex.getReport().getStatus());
        assertTrue(ex.getReport().getBlockers().stream().anyMatch(b -> b.contains("V19")));
        verifyNoInteractions(assetDeviceService, openingBalanceService, departmentService,
                categoryService, brandService, unitService, productService, warehouseService);
    }

    @Test
    void applyCannotCreateWarehousesOrOpeningBalancesAfterReconciliation() {
        TeachingAidImportManifest manifest = manifest();
        TeachingAidImportPlan plan = plan();
        when(reader.read(any())).thenReturn(manifest);
        when(snapshotLoader.load(any())).thenReturn(new TeachingAidSnapshot());
        when(reconciler.reconcile(any(), any())).thenReturn(plan);
        when(auditService.schemaReady()).thenReturn(true);

        TeachingAidImportException ex = assertThrows(TeachingAidImportException.class,
                () -> service.apply(Path.of("manifest.json"), false));

        assertEquals("BLOCKED", ex.getReport().getStatus());
        assertTrue(ex.getReport().getBlockers().stream().anyMatch(b -> b.contains("旧仓库期初导入流程已停用")));
        verifyNoInteractions(assetDeviceService, openingBalanceService, departmentService,
                categoryService, brandService, unitService, productService, warehouseService);
    }

    private TeachingAidImportManifest manifest() {
        TeachingAidImportManifest manifest = new TeachingAidImportManifest();
        manifest.getSource().setPath("source.xlsx");
        manifest.getSource().setSha256("a".repeat(64));
        manifest.getSource().setRows(0);
        return manifest;
    }

    private TeachingAidImportPlan plan() {
        TeachingAidImportPlan plan = new TeachingAidImportPlan();
        plan.getMasterData().setDepartmentCode("DEPT-JG");
        plan.getMasterData().setDepartmentName("教具管理部");
        plan.getMasterData().setDepartmentStatus("CREATE");
        plan.getMasterData().setCategoryCode("CAT-JG");
        plan.getMasterData().setCategoryName("教具");
        plan.getMasterData().setCategoryStatus("CREATE");
        plan.getMasterData().setBrandCode("BRAND-KW");
        plan.getMasterData().setBrandName("可旺");
        plan.getMasterData().setBrandStatus("CREATE");
        plan.getMasterData().setUnitCode("UNIT-TAI");
        plan.getMasterData().setUnitName("台");
        plan.getMasterData().setUnitStatus("CREATE");
        plan.getMasterData().setProductCode("JG-KW-JQG-001");
        plan.getMasterData().setProductName("可旺机器狗");
        plan.getMasterData().setProductStatus("CREATE");
        return plan;
    }
}
