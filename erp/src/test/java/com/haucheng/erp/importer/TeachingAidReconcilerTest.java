package com.haucheng.erp.importer;

import com.haucheng.erp.entity.AssetDevice;
import com.haucheng.erp.entity.InvStock;
import com.haucheng.erp.entity.MdBrand;
import com.haucheng.erp.entity.MdCategory;
import com.haucheng.erp.entity.MdProduct;
import com.haucheng.erp.entity.MdUnit;
import com.haucheng.erp.entity.SysDepartment;
import com.haucheng.erp.entity.SysUser;
import com.haucheng.erp.entity.WhWarehouse;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TeachingAidReconcilerTest {
    private final TeachingAidReconciler reconciler = new TeachingAidReconciler();

    @Test
    void missingMasterDataAndManagerAccountsAreReportedButNotFatal() {
        TeachingAidImportManifest manifest = manifest(3, 2, 1, List.of(
                device(3, "A001", true, "顾以诗", "PILOT"),
                device(4, "A002", true, "顾以诗", "SAFE"),
                device(5, "BAD", false, "顾以诗", "HOLD")));

        TeachingAidImportPlan plan = reconciler.reconcile(manifest, new TeachingAidSnapshot());

        assertTrue(plan.getBlockers().isEmpty());
        assertEquals(3, plan.getSummary().getTotalRows());
        assertEquals(2, plan.getSummary().getImportableRows());
        assertEquals(1, plan.getSummary().getHeldRows());
        assertEquals(2, plan.getSummary().getNewCandidates());
        assertEquals(2, plan.getSummary().getUnresolvedCustodianRows());
        assertEquals(1, plan.getSummary().getMissingManagerAccounts());
        assertEquals(1, plan.getSummary().getNewWarehouses());
        assertEquals("CREATE", plan.getMasterData().getDepartmentStatus());
        assertEquals("CREATE", plan.getMasterData().getProductStatus());
        assertEquals("NEW_CUSTODIAN_UNRESOLVED", plan.getRows().get(0).getStatus());
        assertEquals("HELD", plan.getRows().get(2).getStatus());
        assertNotNull(plan.getSchools().get(0).getClientRequestId());
        assertTrue(plan.getWarnings().stream().anyMatch(w -> w.contains("缺少同名管理员账号")));
    }

    @Test
    void existingDeviceInTargetIsSkippedAndNewDeviceCanBePlanned() {
        TeachingAidSnapshot snapshot = snapshotWithExistingDevice(BigDecimal.ONE);
        TeachingAidImportManifest manifest = manifest(2, 2, 0, List.of(
                device(3, "A001", true, "顾以诗", "PILOT"),
                device(4, "A002", true, "顾以诗", "SAFE")));

        TeachingAidImportPlan plan = reconciler.reconcile(manifest, snapshot);

        assertTrue(plan.getBlockers().isEmpty());
        assertEquals(1, plan.getSummary().getExistingDeviceMatches());
        assertEquals(1, plan.getSummary().getExistingInTarget());
        assertEquals(0, plan.getSummary().getExistingUnassigned());
        assertEquals(1, plan.getSummary().getNewCandidates());
        assertEquals(1, plan.getSummary().getResolvedCustodianRows());
        assertEquals("EXISTING_IN_TARGET", plan.getRows().get(0).getStatus());
        assertFalse(plan.getRows().get(0).isIncludeInOpening());
        assertEquals("NEW", plan.getRows().get(1).getStatus());
        assertEquals(70L, plan.getRows().get(1).getCustodianId());
        assertNotNull(plan.getSchools().get(0).getClientRequestId());
    }

    @Test
    void stockAndDeviceCountMismatchBlocksApply() {
        TeachingAidSnapshot snapshot = snapshotWithExistingDevice(BigDecimal.ZERO);
        TeachingAidImportManifest manifest = manifest(1, 1, 0,
                List.of(device(3, "A001", true, "顾以诗", "PILOT")));

        TeachingAidImportPlan plan = reconciler.reconcile(manifest, snapshot);

        assertFalse(plan.getBlockers().isEmpty());
        assertTrue(plan.getBlockers().stream().anyMatch(b -> b.contains("库存数量")));
    }

    @Test
    void existingDeviceWithDifferentProductIsARowConflict() {
        TeachingAidSnapshot snapshot = snapshotWithExistingDevice(BigDecimal.ONE);
        AssetDevice device = snapshot.getDevicesByCode().get("A001");
        device.setProductId(999L);
        MdProduct other = new MdProduct();
        other.setId(999L);
        other.setProductCode("OTHER");
        other.setProductName("其他物资");
        other.setProductType("DEVICE");
        other.setStatus(true);
        snapshot.getProductsById().put(999L, other);
        String key = TeachingAidSnapshot.stockKey(60L, 50L);
        snapshot.getStocksByWarehouseProduct().get(key).setQuantity(BigDecimal.ZERO);
        snapshot.getStockDeviceCounts().put(key, 0);

        TeachingAidImportPlan plan = reconciler.reconcile(manifest(1, 1, 0,
                List.of(device(3, "A001", true, "顾以诗", "PILOT"))), snapshot);

        assertEquals(1, plan.getSummary().getConflictRows());
        assertEquals("CONFLICT", plan.getRows().get(0).getStatus());
        assertTrue(plan.getBlockers().stream().anyMatch(b -> b.contains("设备冲突")));
    }

    @Test
    void sameProductCodeWithDifferentModelBlocksReuse() {
        TeachingAidSnapshot snapshot = fullMasterDataSnapshot();
        snapshot.getProductByCode().setModel("其他型号");

        TeachingAidImportPlan plan = reconciler.reconcile(manifest(1, 1, 0,
                List.of(device(3, "A002", true, "顾以诗", "SAFE"))), snapshot);

        assertEquals("CONFLICT", plan.getMasterData().getProductStatus());
        assertTrue(plan.getBlockers().stream().anyMatch(b -> b.contains("品牌或型号不同")));
    }

    @Test
    void sameProductNameWithDifferentBrandBlocksReuse() {
        TeachingAidSnapshot snapshot = fullMasterDataSnapshot();
        MdProduct byName = snapshot.getProductByCode();
        snapshot.setProductByCode(null);
        byName.setBrandId(999L);

        TeachingAidImportPlan plan = reconciler.reconcile(manifest(1, 1, 0,
                List.of(device(3, "A002", true, "顾以诗", "SAFE"))), snapshot);

        assertEquals("CONFLICT", plan.getMasterData().getProductStatus());
        assertTrue(plan.getBlockers().stream().anyMatch(b -> b.contains("品牌或型号不同")));
    }

    @Test
    void ambiguousManagerLeavesCustodianEmptyWithoutGuessing() {
        TeachingAidSnapshot snapshot = fullMasterDataSnapshot();
        SysUser first = user(70L, "顾以诗");
        SysUser second = user(71L, "顾以诗");
        snapshot.getUsersByName().put("顾以诗", List.of(first, second));

        TeachingAidImportPlan plan = reconciler.reconcile(manifest(1, 1, 0,
                List.of(device(3, "A002", true, "顾以诗", "SAFE"))), snapshot);

        assertEquals("NEW_CUSTODIAN_AMBIGUOUS", plan.getRows().get(0).getStatus());
        assertNull(plan.getRows().get(0).getCustodianId());
        assertEquals(1, plan.getSummary().getUnresolvedCustodianRows());
        assertTrue(plan.getWarnings().stream().anyMatch(w -> w.contains("同名多人") || w.contains("缺少同名")));
    }

    @Test
    void sameNameInAnotherDepartmentDoesNotBlockTargetDepartmentMatch() {
        TeachingAidSnapshot snapshot = fullMasterDataSnapshot();
        SysUser target = user(70L, "顾以诗");
        SysUser otherDepartment = user(71L, "顾以诗");
        otherDepartment.setDepartmentId(99L);
        snapshot.getUsersByName().put("顾以诗", List.of(otherDepartment, target));

        TeachingAidImportPlan plan = reconciler.reconcile(manifest(1, 1, 0,
                List.of(device(3, "A002", true, "顾以诗", "SAFE"))), snapshot);

        assertEquals("NEW", plan.getRows().get(0).getStatus());
        assertEquals(70L, plan.getRows().get(0).getCustodianId());
        assertEquals(1, plan.getSummary().getResolvedCustodianRows());
        assertEquals(0, plan.getSummary().getUnresolvedCustodianRows());
    }

    private TeachingAidSnapshot snapshotWithExistingDevice(BigDecimal stockQuantity) {
        TeachingAidSnapshot snapshot = fullMasterDataSnapshot();
        snapshot.getUsersByName().put("顾以诗", List.of(user(70L, "顾以诗")));
        WhWarehouse warehouse = snapshot.getWarehouseByName().get("学校-高桥金帆");

        AssetDevice device = new AssetDevice();
        device.setId(100L);
        device.setDeviceCode("A001");
        device.setProductId(50L);
        device.setDepartmentId(10L);
        device.setCustodianId(70L);
        device.setWarehouseId(warehouse.getId());
        device.setStatus("IN_STOCK");
        snapshot.getDevicesByCode().put("A001", device);
        snapshot.getProductsById().put(50L, snapshot.getProductByCode());
        snapshot.getWarehousesById().put(warehouse.getId(), warehouse);

        String key = TeachingAidSnapshot.stockKey(warehouse.getId(), 50L);
        InvStock stock = new InvStock();
        stock.setWarehouseId(warehouse.getId());
        stock.setProductId(50L);
        stock.setQuantity(stockQuantity);
        snapshot.getStocksByWarehouseProduct().put(key, stock);
        snapshot.getStockDeviceCounts().put(key, 1);
        return snapshot;
    }

    private TeachingAidSnapshot fullMasterDataSnapshot() {
        TeachingAidSnapshot snapshot = new TeachingAidSnapshot();
        SysDepartment department = new SysDepartment();
        department.setId(10L);
        department.setDepartmentCode("DEPT-JG");
        department.setDepartmentName("教具管理部");
        department.setStatus(true);
        snapshot.setDepartmentByCode(department);
        snapshot.setDepartmentByName(department);

        MdCategory category = new MdCategory();
        category.setId(20L);
        category.setCategoryCode("CAT-JG");
        category.setCategoryName("教具");
        category.setStatus(true);
        snapshot.setCategoryByCode(category);
        snapshot.setCategoryByName(category);

        MdBrand brand = new MdBrand();
        brand.setId(30L);
        brand.setBrandCode("BRAND-KW");
        brand.setBrandName("可旺");
        brand.setStatus(true);
        snapshot.setBrandByCode(brand);
        snapshot.setBrandByName(brand);

        MdUnit unit = new MdUnit();
        unit.setId(40L);
        unit.setUnitCode("UNIT-TAI");
        unit.setUnitName("台");
        unit.setStatus(true);
        snapshot.setUnitByCode(unit);
        snapshot.setUnitByName(unit);

        MdProduct product = new MdProduct();
        product.setId(50L);
        product.setProductCode("JG-KW-JQG-001");
        product.setProductName("可旺机器狗");
        product.setBrandId(30L);
        product.setModel("机器狗");
        product.setProductType("DEVICE");
        product.setStatus(true);
        snapshot.setProductByCode(product);
        snapshot.setProductsByName(List.of(product));

        WhWarehouse warehouse = new WhWarehouse();
        warehouse.setId(60L);
        warehouse.setWarehouseCode("SCH-01");
        warehouse.setWarehouseName("学校-高桥金帆");
        warehouse.setDepartmentId(10L);
        warehouse.setStatus(true);
        snapshot.getWarehouseByCode().put("SCH-01", warehouse);
        snapshot.getWarehouseByName().put("学校-高桥金帆", warehouse);
        return snapshot;
    }

    private SysUser user(Long id, String realName) {
        SysUser user = new SysUser();
        user.setId(id);
        user.setUsername("hy_" + id);
        user.setRealName(realName);
        user.setDepartmentId(10L);
        user.setStatus(true);
        return user;
    }

    private TeachingAidImportManifest manifest(int total, int importCount, int holdCount,
                                               List<TeachingAidImportManifest.Device> devices) {
        TeachingAidImportManifest manifest = new TeachingAidImportManifest();
        manifest.getSource().setPath("source.xlsx");
        manifest.getSource().setSha256("a".repeat(64));
        manifest.getSource().setRows(total);
        manifest.getSummary().setTotalDevices(total);
        manifest.getSummary().setSchools(1);
        manifest.getSummary().setImportDevices(importCount);
        manifest.getSummary().setHoldDevices(holdCount);
        manifest.getSummary().setManagers(1);
        manifest.getPlan().getDepartment().setCode("DEPT-JG");
        manifest.getPlan().getDepartment().setName("教具管理部");
        manifest.getPlan().getCategory().setCode("CAT-JG");
        manifest.getPlan().getCategory().setName("教具");
        manifest.getPlan().getBrand().setCode("BRAND-KW");
        manifest.getPlan().getBrand().setName("可旺");
        manifest.getPlan().getUnit().setCode("UNIT-TAI");
        manifest.getPlan().getUnit().setName("台");
        manifest.getPlan().getProduct().setCode("JG-KW-JQG-001");
        manifest.getPlan().getProduct().setName("可旺机器狗");
        manifest.getPlan().getProduct().setModel("机器狗");
        manifest.getPlan().setPilotSchool("高桥金帆");
        manifest.getPlan().setPilotWarehouseCode("SCH-01");

        TeachingAidImportManifest.School school = new TeachingAidImportManifest.School();
        school.setCode("SCH-01");
        school.setSchool("高桥金帆");
        school.setWarehouseName("学校-高桥金帆");
        school.setDeviceCount(total);
        school.setImportCount(importCount);
        school.setHoldCount(holdCount);
        school.setManagers(List.of("顾以诗"));
        manifest.getSchools().add(school);
        manifest.getDevices().addAll(devices);
        return manifest;
    }

    private TeachingAidImportManifest.Device device(int row, String code, boolean importable,
                                                    String manager, String batch) {
        TeachingAidImportManifest.Device device = new TeachingAidImportManifest.Device();
        device.setRow(row);
        device.setSeq(String.valueOf(row - 2));
        device.setSchoolCode("SCH-01");
        device.setSchool("高桥金帆");
        device.setSchoolRaw("学校（高桥金帆）");
        device.setWarehouseName("学校-高桥金帆");
        device.setProduct("可旺");
        device.setManagerRaw(manager);
        device.setManager(manager);
        device.setCodeRaw(code);
        device.setCode(code);
        device.setCodeStatus(importable ? "OK" : "REVIEW");
        device.setImportable(importable);
        device.setBatch(batch);
        device.setNote(importable ? "" : "待核对");
        return device;
    }
}
