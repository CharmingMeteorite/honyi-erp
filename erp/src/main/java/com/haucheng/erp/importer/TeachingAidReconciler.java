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
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 只读对账：把清单行与现有设备、学校仓库、管理员、物资和库存逐项比对。
 * 不进行任何模糊匹配；同名多人、名称与编号冲突都按阻塞处理。
 */
@Component
public class TeachingAidReconciler {
    private static final String FOUND = "FOUND";
    private static final String FOUND_BY_NAME = "FOUND_BY_NAME";
    private static final String CREATE = "CREATE";
    private static final String CONFLICT = "CONFLICT";

    public TeachingAidImportPlan reconcile(TeachingAidImportManifest manifest, TeachingAidSnapshot snapshot) {
        TeachingAidImportPlan plan = new TeachingAidImportPlan();
        resolveMasterData(plan, manifest, snapshot);
        Map<String, TeachingAidImportPlan.SchoolPlan> schools = resolveSchools(plan, manifest, snapshot);
        Set<String> missingManagers = new LinkedHashSet<>();
        boolean masterBlocked = masterBlocked(plan.getMasterData());

        for (TeachingAidImportManifest.Device device : manifest.getDevices()) {
            TeachingAidImportPlan.SchoolPlan school = schools.get(device.getSchoolCode().toUpperCase(Locale.ROOT));
            TeachingAidImportPlan.RowPlan row = new TeachingAidImportPlan.RowPlan();
            row.setSourceRow(device.getRow());
            row.setSeq(device.getSeq());
            row.setSchoolCode(device.getSchoolCode());
            row.setSchoolName(device.getSchool());
            row.setManagerName(device.getManager());
            row.setSourceCode(device.getCodeRaw());
            row.setNormalizedCode(device.getCode());
            row.setBatch(device.getBatch());
            row.setImportable(device.isImportable());
            row.setFinalStatus(device.isImportable() ? null : "HELD");
            plan.getRows().add(row);
            plan.getSummary().setTotalRows(plan.getSummary().getTotalRows() + 1);
            if ("PILOT".equalsIgnoreCase(device.getBatch())) plan.getSummary().setPilotRows(plan.getSummary().getPilotRows() + 1);

            if (!device.isImportable()) {
                row.setStatus("HELD");
                row.setMessage(blank(device.getNote()) ? "编号异常，暂不导入" : device.getNote());
                plan.getSummary().setHeldRows(plan.getSummary().getHeldRows() + 1);
                if (school != null) school.setHeldCount(school.getHeldCount() + 1);
                continue;
            }
            plan.getSummary().setImportableRows(plan.getSummary().getImportableRows() + 1);
            if (school != null) school.setImportableCount(school.getImportableCount() + 1);

            AssetDevice existing = snapshot.getDevicesByCode().get(device.getCode().toUpperCase(Locale.ROOT));
            if (existing != null) {
                plan.getSummary().setExistingDeviceMatches(plan.getSummary().getExistingDeviceMatches() + 1);
                row.setDeviceId(existing.getId());
                if (existing.getWarehouseId() == null) {
                    plan.getSummary().setExistingUnassigned(plan.getSummary().getExistingUnassigned() + 1);
                    if (school != null) school.setExistingUnassignedCount(school.getExistingUnassignedCount() + 1);
                } else if (school != null && Objects.equals(existing.getWarehouseId(), school.getWarehouseId())) {
                    plan.getSummary().setExistingInTarget(plan.getSummary().getExistingInTarget() + 1);
                    if (school != null) school.setExistingInTargetCount(school.getExistingInTargetCount() + 1);
                }
            } else {
                plan.getSummary().setNewCandidates(plan.getSummary().getNewCandidates() + 1);
                if (school != null) school.setNewCount(school.getNewCount() + 1);
            }

            if (masterBlocked) {
                conflict(plan, row, school, "主数据存在阻塞冲突，未继续匹配该设备");
                continue;
            }
            if (school == null) {
                conflict(plan, row, null, "设备引用了不存在的学校编码");
                continue;
            }
            if (CONFLICT.equals(school.getWarehouseStatus())) {
                conflict(plan, row, school, "学校仓库冲突: " + school.getMessage());
                continue;
            }
            row.setProductId(plan.getMasterData().getProductId());
            row.setWarehouseId(school.getWarehouseId());

            if (existing != null) {
                reconcileExisting(plan, row, school, existing, snapshot);
            } else {
                reconcileNew(plan, row, school, manifest, snapshot, missingManagers);
            }
        }

        plan.getSummary().setMissingManagerAccounts(missingManagers.size());
        if (plan.getSummary().getConflictRows() > 0) {
            plan.getBlockers().add("存在 " + plan.getSummary().getConflictRows() + " 行设备冲突，拒绝导入");
        }
        for (TeachingAidImportPlan.SchoolPlan school : plan.getSchools()) {
            List<TeachingAidImportPlan.RowPlan> included = plan.getRows().stream()
                    .filter(row -> row.isIncludeInOpening() && !row.isConflict()
                            && school.getSchoolCode().equalsIgnoreCase(row.getSchoolCode()))
                    .toList();
            if (!included.isEmpty()) {
                school.setClientRequestId(openingRequestId(manifest.getSource().getSha256(), school.getSchoolCode(), included));
                school.setOpeningStatus("NEW");
            }
            checkStock(plan, school, included, snapshot);
        }
        if (plan.getSummary().getNewCandidates() > 0) {
            plan.getWarnings().add("新增候选 " + plan.getSummary().getNewCandidates() + " 台；待核对 " + plan.getSummary().getHeldRows() + " 台不进入导入。");
        }
        if (plan.getSummary().getUnresolvedCustodianRows() > 0) {
            plan.getWarnings().add("有 " + plan.getSummary().getUnresolvedCustodianRows()
                    + " 台新设备的保管人未能精确匹配；默认 apply 会拒绝，需显式允许 custodian 留空。");
        }
        if (!missingManagers.isEmpty()) {
            plan.getWarnings().add("缺少同名管理员账号: " + String.join("、", missingManagers));
        }
        return plan;
    }

    private void resolveMasterData(TeachingAidImportPlan plan, TeachingAidImportManifest manifest, TeachingAidSnapshot snapshot) {
        TeachingAidImportPlan.MasterDataPlan md = plan.getMasterData();
        TeachingAidImportManifest.Plan spec = manifest.getPlan();
        md.setDepartmentCode(spec.getDepartment().getCode());
        md.setDepartmentName(spec.getDepartment().getName());
        md.setCategoryCode(spec.getCategory().getCode());
        md.setCategoryName(spec.getCategory().getName());
        md.setBrandCode(spec.getBrand().getCode());
        md.setBrandName(spec.getBrand().getName());
        md.setUnitCode(spec.getUnit().getCode());
        md.setUnitName(spec.getUnit().getName());
        md.setProductCode(spec.getProduct().getCode());
        md.setProductName(spec.getProduct().getName());

        if (snapshot.isDepartmentNameAmbiguous()) {
            plan.getBlockers().add("部门名称命中多条现有记录，拒绝猜测: " + md.getDepartmentName());
            md.setDepartmentStatus(CONFLICT);
        } else {
            SysDepartment dc = snapshot.getDepartmentByCode();
            SysDepartment dn = snapshot.getDepartmentByName();
            md.setDepartmentStatus(resolveStrict("部门", dc == null ? null : dc.getId(), dc == null ? null : dc.getDepartmentName(),
                    dn == null ? null : dn.getId(), dn == null ? null : dn.getDepartmentCode(),
                    md.getDepartmentCode(), md.getDepartmentName(), plan.getBlockers()));
            if (FOUND.equals(md.getDepartmentStatus())) md.setDepartmentId(dc != null ? dc.getId() : dn.getId());
        }

        if (snapshot.isCategoryNameAmbiguous()) {
            plan.getBlockers().add("分类名称命中多条现有记录，拒绝猜测: " + md.getCategoryName());
            md.setCategoryStatus(CONFLICT);
        } else {
            MdCategory cc = snapshot.getCategoryByCode();
            MdCategory cn = snapshot.getCategoryByName();
            md.setCategoryStatus(resolveStrict("分类", cc == null ? null : cc.getId(), cc == null ? null : cc.getCategoryName(),
                    cn == null ? null : cn.getId(), cn == null ? null : cn.getCategoryCode(),
                    md.getCategoryCode(), md.getCategoryName(), plan.getBlockers()));
            if (FOUND.equals(md.getCategoryStatus())) md.setCategoryId(cc != null ? cc.getId() : cn.getId());
        }

        if (snapshot.isBrandNameAmbiguous()) {
            plan.getBlockers().add("品牌名称命中多条现有记录，拒绝猜测: " + md.getBrandName());
            md.setBrandStatus(CONFLICT);
        } else {
            MdBrand bc = snapshot.getBrandByCode();
            MdBrand bn = snapshot.getBrandByName();
            md.setBrandStatus(resolveStrict("品牌", bc == null ? null : bc.getId(), bc == null ? null : bc.getBrandName(),
                    bn == null ? null : bn.getId(), bn == null ? null : bn.getBrandCode(),
                    md.getBrandCode(), md.getBrandName(), plan.getBlockers()));
            if (FOUND.equals(md.getBrandStatus())) md.setBrandId(bc != null ? bc.getId() : bn.getId());
        }

        if (snapshot.isUnitNameAmbiguous()) {
            plan.getBlockers().add("计量单位名称命中多条现有记录，拒绝猜测: " + md.getUnitName());
            md.setUnitStatus(CONFLICT);
        } else {
            MdUnit uc = snapshot.getUnitByCode();
            MdUnit un = snapshot.getUnitByName();
            md.setUnitStatus(resolveStrict("计量单位", uc == null ? null : uc.getId(), uc == null ? null : uc.getUnitName(),
                    un == null ? null : un.getId(), un == null ? null : un.getUnitCode(),
                    md.getUnitCode(), md.getUnitName(), plan.getBlockers()));
            if (FOUND.equals(md.getUnitStatus())) md.setUnitId(uc != null ? uc.getId() : un.getId());
        }

        resolveProduct(plan, snapshot, spec);
        if (CREATE.equals(md.getDepartmentStatus())) plan.getWarnings().add("将创建部门: " + md.getDepartmentCode() + " " + md.getDepartmentName());
        if (CREATE.equals(md.getCategoryStatus())) plan.getWarnings().add("将创建分类: " + md.getCategoryCode() + " " + md.getCategoryName());
        if (CREATE.equals(md.getBrandStatus())) plan.getWarnings().add("将创建品牌: " + md.getBrandCode() + " " + md.getBrandName());
        if (CREATE.equals(md.getUnitStatus())) plan.getWarnings().add("将创建计量单位: " + md.getUnitCode() + " " + md.getUnitName());
        if (CREATE.equals(md.getProductStatus())) plan.getWarnings().add("将创建物资: " + md.getProductCode() + " " + md.getProductName());
    }

    private void resolveProduct(TeachingAidImportPlan plan, TeachingAidSnapshot snapshot, TeachingAidImportManifest.Plan spec) {
        TeachingAidImportPlan.MasterDataPlan md = plan.getMasterData();
        MdProduct byCode = snapshot.getProductByCode();
        List<MdProduct> byName = snapshot.getProductsByName();
        if (byCode != null) {
            if (!spec.getProduct().getName().equals(byCode.getProductName())) {
                plan.getBlockers().add("物资编号已存在但名称不同: " + spec.getProduct().getCode());
                md.setProductStatus(CONFLICT);
            } else if (!"DEVICE".equals(byCode.getProductType())) {
                plan.getBlockers().add("物资编号已存在但不是设备型物资: " + spec.getProduct().getCode());
                md.setProductStatus(CONFLICT);
            } else if (!Boolean.TRUE.equals(byCode.getStatus())) {
                plan.getBlockers().add("物资已停用: " + spec.getProduct().getCode());
                md.setProductStatus(CONFLICT);
            } else if (!Objects.equals(md.getBrandId(), byCode.getBrandId())
                    || !Objects.equals(spec.getProduct().getModel(), byCode.getModel())) {
                plan.getBlockers().add("物资编号已存在但品牌或型号不同: " + spec.getProduct().getCode());
                md.setProductStatus(CONFLICT);
            } else if (byName.size() > 1) {
                plan.getBlockers().add("物资名称命中多条现有记录，拒绝猜测: " + spec.getProduct().getName());
                md.setProductStatus(CONFLICT);
            } else if (byName.size() == 1 && !byName.get(0).getId().equals(byCode.getId())) {
                plan.getBlockers().add("物资编号和名称分别命中不同记录: " + spec.getProduct().getCode());
                md.setProductStatus(CONFLICT);
            } else {
                md.setProductStatus(FOUND);
                md.setProductId(byCode.getId());
            }
        } else if (byName.size() > 1) {
            plan.getBlockers().add("物资名称命中多条现有记录，拒绝猜测: " + spec.getProduct().getName());
            md.setProductStatus(CONFLICT);
        } else if (byName.size() == 1) {
            MdProduct product = byName.get(0);
            if (!"DEVICE".equals(product.getProductType())) {
                plan.getBlockers().add("同名物资不是设备型物资: " + spec.getProduct().getName());
                md.setProductStatus(CONFLICT);
            } else if (!Boolean.TRUE.equals(product.getStatus())) {
                plan.getBlockers().add("同名物资已停用: " + spec.getProduct().getName());
                md.setProductStatus(CONFLICT);
            } else if (!Objects.equals(md.getBrandId(), product.getBrandId())
                    || !Objects.equals(spec.getProduct().getModel(), product.getModel())) {
                plan.getBlockers().add("同名物资的品牌或型号不同: " + spec.getProduct().getName());
                md.setProductStatus(CONFLICT);
            } else {
                md.setProductStatus(FOUND_BY_NAME);
                md.setProductId(product.getId());
                plan.getWarnings().add("物资按名称精确复用现有记录: " + product.getProductCode() + " " + product.getProductName());
            }
        } else {
            md.setProductStatus(CREATE);
        }
    }

    private Map<String, TeachingAidImportPlan.SchoolPlan> resolveSchools(TeachingAidImportPlan plan,
                                                                          TeachingAidImportManifest manifest,
                                                                          TeachingAidSnapshot snapshot) {
        Map<String, TeachingAidImportPlan.SchoolPlan> result = new LinkedHashMap<>();
        for (TeachingAidImportManifest.School school : manifest.getSchools()) {
            TeachingAidImportPlan.SchoolPlan sp = new TeachingAidImportPlan.SchoolPlan();
            sp.setSchoolCode(school.getCode());
            sp.setSchoolName(school.getSchool());
            sp.setWarehouseCode(school.getCode());
            sp.setWarehouseName(school.getWarehouseName());
            WhWarehouse byCode = snapshot.getWarehouseByCode().get(school.getCode().toUpperCase(Locale.ROOT));
            WhWarehouse byName = snapshot.getWarehouseByName().get(school.getWarehouseName());
            String status = resolveStrict("学校仓库 " + school.getSchool(),
                    byCode == null ? null : byCode.getId(), byCode == null ? null : byCode.getWarehouseName(),
                    byName == null ? null : byName.getId(), byName == null ? null : byName.getWarehouseCode(),
                    school.getCode(), school.getWarehouseName(), plan.getBlockers());
            sp.setWarehouseStatus(status);
            if (FOUND.equals(status)) {
                sp.setWarehouseId(byCode != null ? byCode.getId() : byName.getId());
                plan.getSummary().setExistingWarehouses(plan.getSummary().getExistingWarehouses() + 1);
            } else if (CREATE.equals(status)) {
                plan.getSummary().setNewWarehouses(plan.getSummary().getNewWarehouses() + 1);
                sp.setMessage("将创建学校仓库 " + school.getWarehouseName());
            } else {
                plan.getSummary().setWarehouseConflicts(plan.getSummary().getWarehouseConflicts() + 1);
                sp.setMessage("学校仓库编号或名称冲突");
            }
            result.put(school.getCode().toUpperCase(Locale.ROOT), sp);
            plan.getSchools().add(sp);
        }
        if (plan.getSummary().getNewWarehouses() > 0) {
            plan.getWarnings().add("将创建 " + plan.getSummary().getNewWarehouses() + " 个学校仓库。");
        }
        return result;
    }

    private void reconcileExisting(TeachingAidImportPlan plan, TeachingAidImportPlan.RowPlan row,
                                   TeachingAidImportPlan.SchoolPlan school, AssetDevice existing,
                                   TeachingAidSnapshot snapshot) {
        if (!"IN_STOCK".equals(existing.getStatus())) {
            conflict(plan, row, school, "设备已存在但状态不是 IN_STOCK: " + existing.getStatus());
            return;
        }
        if (plan.getMasterData().getDepartmentId() == null
                || !plan.getMasterData().getDepartmentId().equals(existing.getDepartmentId())) {
            conflict(plan, row, school, "设备已存在但归属部门不是教具管理部");
            return;
        }
        Long expectedProductId = plan.getMasterData().getProductId();
        if (expectedProductId == null) {
            MdProduct existingProduct = snapshot.getProductsById().get(existing.getProductId());
            if (existingProduct == null
                    || !plan.getMasterData().getProductName().equals(existingProduct.getProductName())
                    || !"DEVICE".equals(existingProduct.getProductType())) {
                conflict(plan, row, school, "设备已存在但物资与清单不一致");
                return;
            }
        } else if (!expectedProductId.equals(existing.getProductId())) {
            conflict(plan, row, school, "设备已存在但物资不一致");
            return;
        }
        if (existing.getWarehouseId() == null) {
            row.setStatus("EXISTING_UNASSIGNED");
            row.setIncludeInOpening(true);
            row.setMessage("设备已存在且尚未归属仓库；将纳入本次期初单");
            row.setFinalStatus("EXISTING_UNASSIGNED");
        } else if (school.getWarehouseId() != null && school.getWarehouseId().equals(existing.getWarehouseId())) {
            row.setStatus("EXISTING_IN_TARGET");
            row.setIncludeInOpening(false);
            row.setMessage("设备已存在且已在目标学校仓库；跳过，不重复导入");
            row.setFinalStatus("EXISTING_IN_TARGET");
        } else {
            WhWarehouse existingWarehouse = snapshot.getWarehousesById().get(existing.getWarehouseId());
            conflict(plan, row, school, "设备已存在但归属其他仓库: "
                    + (existingWarehouse == null ? existing.getWarehouseId() : existingWarehouse.getWarehouseName()));
            return;
        }
        if (!blank(row.getManagerName()) && plan.getMasterData().getDepartmentId() != null) {
            List<SysUser> sameName = snapshot.getUsersByName().get(row.getManagerName());
            List<SysUser> candidates = sameName == null ? List.of() : sameName.stream()
                    .filter(user -> plan.getMasterData().getDepartmentId().equals(user.getDepartmentId()))
                    .toList();
            if (candidates.size() == 1 && !Objects.equals(candidates.get(0).getId(), existing.getCustodianId())) {
                row.setMessage(row.getMessage() + "；现有保管人与清单不一致，导入不会静默改写");
                plan.getWarnings().add("源行 " + row.getSourceRow() + " 现有保管人与清单不一致，未改写");
            }
        }
    }

    private void reconcileNew(TeachingAidImportPlan plan, TeachingAidImportPlan.RowPlan row,
                              TeachingAidImportPlan.SchoolPlan school, TeachingAidImportManifest manifest,
                              TeachingAidSnapshot snapshot, Set<String> missingManagers) {
        row.setIncludeInOpening(true);
        if (blank(row.getManagerName())) {
            row.setStatus("NEW_NO_CUSTODIAN");
            row.setMessage("保管人为（兼职）占位；按空保管人导入");
            row.setFinalStatus("NEW_NO_CUSTODIAN");
            plan.getSummary().setBlankManagerRows(plan.getSummary().getBlankManagerRows() + 1);
            return;
        }
        if (plan.getMasterData().getDepartmentId() == null) {
            unresolvedCustodian(plan, row, school, missingManagers, "NEW_CUSTODIAN_UNRESOLVED",
                    "教具管理部尚未创建，无法校验管理员归属；custodian 留空");
            return;
        }
        List<SysUser> sameName = snapshot.getUsersByName().get(row.getManagerName());
        List<SysUser> candidates = sameName == null ? List.of() : sameName.stream()
                .filter(user -> plan.getMasterData().getDepartmentId().equals(user.getDepartmentId()))
                .toList();
        if (candidates.isEmpty()) {
            unresolvedCustodian(plan, row, school, missingManagers, "NEW_CUSTODIAN_UNRESOLVED",
                    "教具管理部内未找到同名管理员账号；custodian 留空");
            return;
        }
        if (candidates.size() > 1) {
            unresolvedCustodian(plan, row, school, missingManagers, "NEW_CUSTODIAN_AMBIGUOUS",
                    "教具管理部内存在多个同名管理员账号；拒绝猜测，custodian 留空");
            return;
        }
        SysUser user = candidates.get(0);
        if (!Boolean.TRUE.equals(user.getStatus())) {
            unresolvedCustodian(plan, row, school, missingManagers, "NEW_CUSTODIAN_UNRESOLVED",
                    "同名管理员账号已停用；custodian 留空");
            return;
        }
        row.setStatus("NEW");
        row.setCustodianId(user.getId());
        row.setMessage("新设备；保管人按姓名+部门精确匹配");
        row.setFinalStatus("NEW");
        plan.getSummary().setResolvedCustodianRows(plan.getSummary().getResolvedCustodianRows() + 1);
    }

    private void unresolvedCustodian(TeachingAidImportPlan plan, TeachingAidImportPlan.RowPlan row,
                                     TeachingAidImportPlan.SchoolPlan school, Set<String> missingManagers,
                                     String status, String message) {
        row.setStatus(status);
        row.setMessage(message);
        row.setFinalStatus(status);
        plan.getSummary().setUnresolvedCustodianRows(plan.getSummary().getUnresolvedCustodianRows() + 1);
        school.setUnresolvedCustodianCount(school.getUnresolvedCustodianCount() + 1);
        missingManagers.add(row.getManagerName());
    }

    private void checkStock(TeachingAidImportPlan plan, TeachingAidImportPlan.SchoolPlan school,
                            List<TeachingAidImportPlan.RowPlan> included, TeachingAidSnapshot snapshot) {
        if (school.getImportableCount() == 0 || school.getWarehouseId() == null
                || plan.getMasterData().getProductId() == null) return;
        String key = TeachingAidSnapshot.stockKey(school.getWarehouseId(), plan.getMasterData().getProductId());
        InvStock stock = snapshot.getStocksByWarehouseProduct().get(key);
        int existingDevices = snapshot.getStockDeviceCounts().getOrDefault(key, 0);
        if (stock == null && existingDevices > 0) {
            String message = "仓库已有 " + existingDevices + " 台该物资设备，但没有库存行；请先核查";
            school.setMessage(append(school.getMessage(), message));
            plan.getBlockers().add(school.getSchoolName() + ": " + message);
        } else if (stock != null && stock.getQuantity().compareTo(BigDecimal.valueOf(existingDevices)) != 0) {
            String message = "库存数量 " + stock.getQuantity().stripTrailingZeros().toPlainString()
                    + " 与设备数量 " + existingDevices + " 不一致；请先核查，系统不会自动修复";
            school.setMessage(append(school.getMessage(), message));
            plan.getBlockers().add(school.getSchoolName() + ": " + message);
        }
        if (!included.isEmpty() && stock == null && existingDevices == 0) {
            school.setMessage(append(school.getMessage(), "将新建期初库存 " + included.size() + " 台"));
        }
    }

    private void conflict(TeachingAidImportPlan plan, TeachingAidImportPlan.RowPlan row,
                          TeachingAidImportPlan.SchoolPlan school, String message) {
        row.setStatus(CONFLICT);
        row.setConflict(true);
        row.setIncludeInOpening(false);
        row.setMessage(message);
        row.setFinalStatus(CONFLICT);
        plan.getSummary().setConflictRows(plan.getSummary().getConflictRows() + 1);
        if (school != null) school.setConflictCount(school.getConflictCount() + 1);
    }

    private String resolveStrict(String label, Long codeId, String codeName, Long nameId, String nameCode,
                                 String expectedCode, String expectedName, List<String> blockers) {
        if (codeId != null && nameId != null) {
            if (!codeId.equals(nameId)) {
                blockers.add(label + "编号和名称分别命中不同记录，拒绝猜测");
                return CONFLICT;
            }
            if (!expectedName.equals(codeName) || !expectedCode.equals(nameCode)) {
                blockers.add(label + "现有编号或名称与计划不一致");
                return CONFLICT;
            }
            return FOUND;
        }
        if (codeId != null) {
            if (!expectedName.equals(codeName)) {
                blockers.add(label + "编号已存在但名称不同: " + expectedCode);
                return CONFLICT;
            }
            return FOUND;
        }
        if (nameId != null) {
            if (!expectedCode.equals(nameCode)) {
                blockers.add(label + "名称已存在但编号不同: " + expectedName);
                return CONFLICT;
            }
            return FOUND;
        }
        return CREATE;
    }

    private boolean masterBlocked(TeachingAidImportPlan.MasterDataPlan md) {
        return CONFLICT.equals(md.getDepartmentStatus()) || CONFLICT.equals(md.getCategoryStatus())
                || CONFLICT.equals(md.getBrandStatus()) || CONFLICT.equals(md.getUnitStatus())
                || CONFLICT.equals(md.getProductStatus());
    }

    private String openingRequestId(String sourceSha256, String schoolCode, List<TeachingAidImportPlan.RowPlan> included) {
        String codes = included.stream()
                .map(row -> row.getNormalizedCode().toUpperCase(Locale.ROOT))
                .sorted()
                .reduce((a, b) -> a + "," + b)
                .orElse("");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest((sourceSha256 + "|" + schoolCode + "|" + codes).getBytes(StandardCharsets.UTF_8));
            return "HY-" + HexFormat.of().formatHex(hash).substring(0, 12).toUpperCase(Locale.ROOT);
        } catch (Exception ex) {
            throw new IllegalStateException("无法生成期初单请求标识", ex);
        }
    }

    private String append(String current, String message) {
        return blank(current) ? message : current + "；" + message;
    }

    private boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
