package com.haucheng.erp.importer;

import com.haucheng.erp.auth.CurrentUserContext;
import com.haucheng.erp.dto.BrandRequest;
import com.haucheng.erp.dto.CategoryRequest;
import com.haucheng.erp.dto.DepartmentRequest;
import com.haucheng.erp.dto.DeviceCreateRequest;
import com.haucheng.erp.dto.OpeningBalanceItemRequest;
import com.haucheng.erp.dto.OpeningBalanceRequest;
import com.haucheng.erp.dto.ProductRequest;
import com.haucheng.erp.dto.UnitRequest;
import com.haucheng.erp.dto.WarehouseRequest;
import com.haucheng.erp.entity.AssetDevice;
import com.haucheng.erp.entity.InvOpeningBalance;
import com.haucheng.erp.entity.MdBrand;
import com.haucheng.erp.entity.MdUnit;
import com.haucheng.erp.entity.SysDepartment;
import com.haucheng.erp.entity.SysUser;
import com.haucheng.erp.exception.BusinessException;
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
import com.haucheng.erp.utils.BusinessTime;
import com.haucheng.erp.vo.CategoryView;
import com.haucheng.erp.vo.CurrentUserView;
import com.haucheng.erp.vo.DepartmentBriefView;
import com.haucheng.erp.vo.DepartmentView;
import com.haucheng.erp.vo.DeviceView;
import com.haucheng.erp.vo.OpeningBalanceView;
import com.haucheng.erp.vo.ProductView;
import com.haucheng.erp.vo.RoleBriefView;
import com.haucheng.erp.vo.WarehouseView;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class TeachingAidImportService {
    private static final Logger log = LoggerFactory.getLogger(TeachingAidImportService.class);

    private final TeachingAidManifestReader manifestReader;
    private final TeachingAidSnapshotLoader snapshotLoader;
    private final TeachingAidReconciler reconciler;
    private final TeachingAidAuditService auditService;
    private final TeachingAidImportProperties properties;
    private final ObjectMapper objectMapper;
    private final UserMapper users;
    private final DepartmentMapper departments;
    private final OpeningBalanceMapper openings;
    private final AssetDeviceMapper devices;
    private final DepartmentService departmentService;
    private final CategoryService categoryService;
    private final BrandService brandService;
    private final UnitService unitService;
    private final ProductService productService;
    private final WarehouseService warehouseService;
    private final AssetDeviceService assetDeviceService;
    private final OpeningBalanceService openingBalanceService;

    public TeachingAidImportReport preview(Path manifestPath) {
        TeachingAidImportManifest manifest = manifestReader.read(manifestPath);
        TeachingAidSnapshot snapshot = snapshotLoader.load(manifest);
        TeachingAidImportPlan plan = reconciler.reconcile(manifest, snapshot);
        TeachingAidImportReport report = toReport(manifest, plan, manifestPath, "DRY_RUN");
        report.setStartedAt(now());
        report.setCompletedAt(now());
        report.setStatus(plan.getBlockers().isEmpty() ? "VALIDATED" : "BLOCKED");
        return report;
    }

    @Transactional
    public TeachingAidImportReport apply(Path manifestPath, boolean allowUnresolvedCustodian) {
        TeachingAidImportManifest manifest = manifestReader.read(manifestPath);
        TeachingAidSnapshot snapshot = snapshotLoader.load(manifest);
        TeachingAidImportPlan plan = reconciler.reconcile(manifest, snapshot);
        TeachingAidImportReport report = toReport(manifest, plan, manifestPath, "APPLY");
        report.setStartedAt(now());
        if (!plan.getBlockers().isEmpty()) {
            report.setStatus("BLOCKED");
            report.setCompletedAt(now());
            throw new TeachingAidImportException("存在阻塞冲突，未执行导入", report);
        }
        if (plan.getSummary().getUnresolvedCustodianRows() > 0 && !allowUnresolvedCustodian) {
            report.getBlockers().add("有 " + plan.getSummary().getUnresolvedCustodianRows()
                    + " 台新设备的保管人未精确匹配；如确认允许留空，请显式传入 allow-unresolved-custodian=true");
            report.setStatus("BLOCKED");
            report.setCompletedAt(now());
            throw new TeachingAidImportException("保管人未全部解析，未执行导入", report);
        }
        if (!auditService.schemaReady()) {
            report.getBlockers().add("缺少 V19 审计表；请先在维护窗口执行 Flyway 迁移 V19");
            report.setStatus("BLOCKED");
            report.setCompletedAt(now());
            throw new TeachingAidImportException("审计表未就绪，未执行导入", report);
        }

        // 旧 apply 会创建学校仓库和期初库存；当前台账仅记录设备位置快照。
        report.getBlockers().add("旧仓库期初导入流程已停用；请使用位置快照导入流程");
        report.setStatus("BLOCKED");
        report.setCompletedAt(now());
        rejectRetiredApply(report);

        CurrentUserView operator;
        try {
            operator = buildOperatorContext();
        } catch (RuntimeException ex) {
            report.getBlockers().add("无法建立导入操作员上下文: " + ex.getMessage());
            report.setStatus("BLOCKED");
            report.setCompletedAt(now());
            throw new TeachingAidImportException("操作员上下文不可用", report, ex);
        }
        CurrentUserContext.set(operator);
        String batchNo = newBatchNo(manifest);
        Long batchId;
        try {
            batchId = auditService.start(batchNo, "APPLY", manifest, plan, operator.getUserId());
        } catch (RuntimeException ex) {
            CurrentUserContext.clear();
            report.getBlockers().add("创建审计批次失败: " + ex.getMessage());
            report.setStatus("BLOCKED");
            report.setCompletedAt(now());
            throw new TeachingAidImportException("创建审计批次失败", report, ex);
        }
        report.setBatchNo(batchNo);
        report.setAuditBatchId(batchId);
        try {
            applyPlan(manifest, plan);
            refreshReport(report, manifest, plan, manifestPath);
            report.setStatus("APPLIED");
            report.setCompletedAt(now());
            String reportJson = toJson(report);
            auditService.insertRows(batchId, report.getRows());
            auditService.complete(batchId, report, reportJson);
            return report;
        } catch (RuntimeException ex) {
            refreshReport(report, manifest, plan, manifestPath);
            report.setStatus("FAILED");
            report.setRolledBack(Boolean.TRUE);
            report.setCompletedAt(now());
            report.getBlockers().add("执行失败，事务已回滚: " + ex.getMessage());
            String reportJson = safeJson(report);
            try {
                auditService.fail(batchId, ex.getMessage(), reportJson);
            } catch (RuntimeException auditEx) {
                ex.addSuppressed(auditEx);
                log.error("更新导入失败审计状态失败", auditEx);
            }
            throw new TeachingAidImportException("导入执行失败: " + ex.getMessage(), report, ex);
        } finally {
            CurrentUserContext.clear();
        }
    }

    private void rejectRetiredApply(TeachingAidImportReport report) {
        throw new TeachingAidImportException("旧仓库期初导入流程已停用", report);
    }

    private void applyPlan(TeachingAidImportManifest manifest, TeachingAidImportPlan plan) {
        Long departmentId = ensureDepartment(plan);
        Long categoryId = ensureCategory(plan);
        Long brandId = ensureBrand(plan);
        Long unitId = ensureUnit(plan);
        Long productId = ensureProduct(plan, manifest);
        plan.getMasterData().setDepartmentId(departmentId);
        plan.getMasterData().setCategoryId(categoryId);
        plan.getMasterData().setBrandId(brandId);
        plan.getMasterData().setUnitId(unitId);
        plan.getMasterData().setProductId(productId);

        for (TeachingAidImportPlan.RowPlan row : plan.getRows()) {
            if (row.getProductId() == null) row.setProductId(productId);
        }
        for (TeachingAidImportPlan.SchoolPlan school : plan.getSchools()) {
            ensureWarehouse(plan, school);
            for (TeachingAidImportPlan.RowPlan row : plan.getRows()) {
                if (school.getSchoolCode().equalsIgnoreCase(row.getSchoolCode())) {
                    row.setWarehouseId(school.getWarehouseId());
                }
            }
        }

        for (TeachingAidImportPlan.RowPlan row : plan.getRows()) {
            if (row.isImportable() && !row.isConflict() && row.getDeviceId() != null) {
                plan.getSummary().setReusedDevices(plan.getSummary().getReusedDevices() + 1);
            }
        }
        for (TeachingAidImportPlan.RowPlan row : plan.getRows()) {
            if (!row.isImportable() || row.isConflict() || row.getDeviceId() != null) continue;
            DeviceCreateRequest request = new DeviceCreateRequest();
            request.setDeviceCode(row.getNormalizedCode());
            request.setProductId(productId);
            request.setDepartmentId(departmentId);
            request.setCustodianId(row.getCustodianId());
            request.setRemark(deviceRemark(manifest, row));
            DeviceView created = assetDeviceService.create(request);
            row.setDeviceId(created.getId());
            row.setFinalStatus("IMPORTED");
            plan.getSummary().setCreatedDevices(plan.getSummary().getCreatedDevices() + 1);
        }

        for (TeachingAidImportPlan.SchoolPlan school : plan.getSchools()) {
            List<TeachingAidImportPlan.RowPlan> included = plan.getRows().stream()
                    .filter(row -> row.isIncludeInOpening() && !row.isConflict()
                            && school.getSchoolCode().equalsIgnoreCase(row.getSchoolCode())
                            && row.getDeviceId() != null)
                    .toList();
            if (included.isEmpty()) {
                school.setOpeningStatus("NONE");
                continue;
            }
            String clientRequestId = school.getClientRequestId();
            if (clientRequestId == null) throw new IllegalStateException("期初请求标识为空: " + school.getSchoolCode());
            InvOpeningBalance existing = openings.selectByClientRequestId(clientRequestId);
            if (existing != null) {
                OpeningBalanceView view = openingBalanceService.getById(existing.getId());
                verifyExistingOpening(view, school, included, productId);
                if ("COMPLETED".equals(existing.getStatus())) {
                    verifyCompletedDevices(school, included, productId);
                    school.setOpeningStatus("ALREADY_COMPLETED");
                    school.setOpeningId(existing.getId());
                    for (TeachingAidImportPlan.RowPlan row : included) {
                        row.setOpeningId(existing.getId());
                        row.setFinalStatus("EXISTING_AND_OPENED");
                    }
                } else {
                    openingBalanceService.complete(existing.getId());
                    school.setOpeningStatus("COMPLETED");
                    school.setOpeningId(existing.getId());
                    plan.getSummary().setCompletedOpenings(plan.getSummary().getCompletedOpenings() + 1);
                    for (TeachingAidImportPlan.RowPlan row : included) {
                        row.setOpeningId(existing.getId());
                        row.setFinalStatus("EXISTING_AND_OPENED");
                    }
                }
                continue;
            }
            OpeningBalanceRequest request = new OpeningBalanceRequest();
            request.setClientRequestId(clientRequestId);
            request.setWarehouseId(school.getWarehouseId());
            request.setRemark("弘毅教具期初导入；学校 " + school.getSchoolName() + "；源哈希 "
                    + shortHash(manifest.getSource().getSha256()));
            OpeningBalanceItemRequest item = new OpeningBalanceItemRequest();
            item.setProductId(productId);
            item.setQuantity(BigDecimal.valueOf(included.size()));
            item.setDeviceIds(included.stream().map(TeachingAidImportPlan.RowPlan::getDeviceId).sorted().toList());
            request.setItems(List.of(item));
            OpeningBalanceView created = openingBalanceService.create(request);
            openingBalanceService.complete(created.getId());
            school.setOpeningStatus("COMPLETED");
            school.setOpeningId(created.getId());
            plan.getSummary().setCreatedOpenings(plan.getSummary().getCreatedOpenings() + 1);
            plan.getSummary().setCompletedOpenings(plan.getSummary().getCompletedOpenings() + 1);
            for (TeachingAidImportPlan.RowPlan row : included) {
                row.setOpeningId(created.getId());
                row.setFinalStatus("EXISTING_UNASSIGNED".equals(row.getStatus())
                        ? "EXISTING_AND_OPENED" : "IMPORTED_AND_OPENED");
            }
        }
    }

    private Long ensureDepartment(TeachingAidImportPlan plan) {
        TeachingAidImportPlan.MasterDataPlan md = plan.getMasterData();
        if (md.getDepartmentId() != null) return md.getDepartmentId();
        if ("CONFLICT".equals(md.getDepartmentStatus())) throw new IllegalStateException("部门冲突");
        DepartmentRequest request = new DepartmentRequest();
        request.setDepartmentCode(md.getDepartmentCode());
        request.setDepartmentName(md.getDepartmentName());
        request.setSortOrder(0);
        request.setStatus(true);
        DepartmentView created = departmentService.create(request);
        md.setDepartmentStatus("FOUND");
        return created.getId();
    }

    private Long ensureCategory(TeachingAidImportPlan plan) {
        TeachingAidImportPlan.MasterDataPlan md = plan.getMasterData();
        if (md.getCategoryId() != null) return md.getCategoryId();
        if ("CONFLICT".equals(md.getCategoryStatus())) throw new IllegalStateException("分类冲突");
        CategoryRequest request = new CategoryRequest();
        request.setCategoryCode(md.getCategoryCode());
        request.setCategoryName(md.getCategoryName());
        request.setSortOrder(0);
        request.setStatus(true);
        CategoryView created = categoryService.create(request);
        md.setCategoryStatus("FOUND");
        return created.getId();
    }

    private Long ensureBrand(TeachingAidImportPlan plan) {
        TeachingAidImportPlan.MasterDataPlan md = plan.getMasterData();
        if (md.getBrandId() != null) return md.getBrandId();
        if ("CONFLICT".equals(md.getBrandStatus())) throw new IllegalStateException("品牌冲突");
        BrandRequest request = new BrandRequest();
        request.setBrandCode(md.getBrandCode());
        request.setBrandName(md.getBrandName());
        request.setStatus(true);
        MdBrand created = brandService.create(request);
        md.setBrandStatus("FOUND");
        return created.getId();
    }

    private Long ensureUnit(TeachingAidImportPlan plan) {
        TeachingAidImportPlan.MasterDataPlan md = plan.getMasterData();
        if (md.getUnitId() != null) return md.getUnitId();
        if ("CONFLICT".equals(md.getUnitStatus())) throw new IllegalStateException("计量单位冲突");
        UnitRequest request = new UnitRequest();
        request.setUnitCode(md.getUnitCode());
        request.setUnitName(md.getUnitName());
        request.setPrecisionScale(0);
        request.setStatus(true);
        MdUnit created = unitService.create(request);
        md.setUnitStatus("FOUND");
        return created.getId();
    }

    private Long ensureProduct(TeachingAidImportPlan plan, TeachingAidImportManifest manifest) {
        TeachingAidImportPlan.MasterDataPlan md = plan.getMasterData();
        if (md.getProductId() != null) return md.getProductId();
        if ("CONFLICT".equals(md.getProductStatus())) throw new IllegalStateException("物资冲突");
        TeachingAidImportManifest.ProductSpec spec = manifest.getPlan().getProduct();
        ProductRequest request = new ProductRequest();
        request.setProductCode(md.getProductCode());
        request.setProductName(md.getProductName());
        request.setCategoryId(md.getCategoryId());
        request.setBrandId(md.getBrandId());
        request.setModel(spec.getModel());
        request.setSpecification(spec.getSpecification());
        request.setUnitId(md.getUnitId());
        request.setProductType("DEVICE");
        request.setTrackSn(false);
        request.setTrackMac(false);
        request.setIsFixedAsset(true);
        request.setEnableQrcode(Boolean.TRUE.equals(spec.getEnableQrcode()));
        request.setSafetyStock(BigDecimal.ZERO);
        request.setMinStock(BigDecimal.ZERO);
        request.setMaxStock(BigDecimal.ZERO);
        request.setRemark(spec.getRemark());
        request.setStatus(true);
        ProductView created = productService.create(request);
        md.setProductStatus("FOUND");
        return created.getId();
    }

    private void ensureWarehouse(TeachingAidImportPlan plan, TeachingAidImportPlan.SchoolPlan school) {
        if (school.getWarehouseId() != null) return;
        if ("CONFLICT".equals(school.getWarehouseStatus())) throw new IllegalStateException("学校仓库冲突");
        WarehouseRequest request = new WarehouseRequest();
        request.setWarehouseCode(school.getWarehouseCode());
        request.setWarehouseName(school.getWarehouseName());
        request.setDepartmentId(plan.getMasterData().getDepartmentId());
        request.setRemark("弘毅教具导入");
        WarehouseView created = warehouseService.create(request);
        school.setWarehouseId(created.getId());
        school.setWarehouseStatus("FOUND");
        school.setMessage(append(school.getMessage(), "已创建仓库"));
    }

    private void verifyExistingOpening(OpeningBalanceView view, TeachingAidImportPlan.SchoolPlan school,
                                       List<TeachingAidImportPlan.RowPlan> included, Long productId) {
        if (!Objects.equals(view.getWarehouseId(), school.getWarehouseId())) {
            throw BusinessException.conflict("已有期初单 " + view.getOpeningNo() + " 的仓库与清单不一致");
        }
        Set<Long> expected = included.stream().map(TeachingAidImportPlan.RowPlan::getDeviceId)
                .collect(Collectors.toCollection(HashSet::new));
        Set<Long> actual = new HashSet<>();
        for (OpeningBalanceView.OpeningBalanceItemView item : view.getItems()) {
            if (!Objects.equals(item.getProductId(), productId)) {
                throw BusinessException.conflict("已有期初单 " + view.getOpeningNo() + " 的物资与清单不一致");
            }
            if (item.getDeviceIds() != null) actual.addAll(item.getDeviceIds());
        }
        if (!expected.equals(actual)) {
            throw BusinessException.conflict("已有期初单 " + view.getOpeningNo() + " 的设备集合与当前清单不一致");
        }
    }

    private void verifyCompletedDevices(TeachingAidImportPlan.SchoolPlan school,
                                        List<TeachingAidImportPlan.RowPlan> included, Long productId) {
        for (TeachingAidImportPlan.RowPlan row : included) {
            AssetDevice device = devices.selectById(row.getDeviceId());
            if (device == null || !Objects.equals(device.getWarehouseId(), school.getWarehouseId())
                    || !Objects.equals(device.getProductId(), productId) || !"IN_STOCK".equals(device.getStatus())) {
                throw BusinessException.conflict("已完成期初单的设备状态与清单不一致: 源行 " + row.getSourceRow());
            }
        }
    }

    private CurrentUserView buildOperatorContext() {
        String username = properties.getOperatorUsername() == null || properties.getOperatorUsername().isBlank()
                ? "admin" : properties.getOperatorUsername().trim();
        SysUser user = users.selectByUsername(username);
        if (user == null || !Boolean.TRUE.equals(user.getStatus())) {
            throw BusinessException.badRequest("导入操作员不存在或已停用: " + username);
        }
        String dataScope = users.selectDataScope(user.getId());
        if (!"ALL".equals(dataScope)) {
            throw BusinessException.forbidden("导入操作员必须具有 ALL 数据范围");
        }
        CurrentUserView view = new CurrentUserView();
        view.setUserId(user.getId());
        view.setUsername(user.getUsername());
        view.setRealName(user.getRealName());
        view.setEmployeeNo(user.getEmployeeNo());
        view.setStatus(user.getStatus());
        if (user.getDepartmentId() != null) {
            SysDepartment department = departments.selectById(user.getDepartmentId());
            if (department != null) {
                DepartmentBriefView brief = new DepartmentBriefView();
                brief.setId(department.getId());
                brief.setDepartmentCode(department.getDepartmentCode());
                brief.setDepartmentName(department.getDepartmentName());
                view.setDepartment(brief);
            }
        }
        view.setRoles(users.selectRoles(user.getId()).stream().map(RoleBriefView::getRoleCode).toList());
        view.setPermissions(users.selectPermissions(user.getId()));
        view.setDataScope(dataScope);
        return view;
    }

    private TeachingAidImportReport toReport(TeachingAidImportManifest manifest, TeachingAidImportPlan plan,
                                             Path manifestPath, String mode) {
        TeachingAidImportReport report = new TeachingAidImportReport();
        report.setMode(mode);
        report.setSourcePath(manifest.getSource().getPath());
        report.setSourceSha256(manifest.getSource().getSha256());
        report.setManifestPath(manifestPath == null ? null : manifestPath.toAbsolutePath().normalize().toString());
        refreshReport(report, manifest, plan, manifestPath);
        return report;
    }

    private void refreshReport(TeachingAidImportReport report, TeachingAidImportManifest manifest,
                               TeachingAidImportPlan plan, Path manifestPath) {
        report.setSourcePath(manifest.getSource().getPath());
        report.setSourceSha256(manifest.getSource().getSha256());
        report.setManifestPath(manifestPath == null ? null : manifestPath.toAbsolutePath().normalize().toString());
        report.setMasterData(copyMasterData(plan.getMasterData()));
        report.setSchools(copySchools(plan.getSchools()));
        report.setRows(copyRows(plan.getRows()));
        TeachingAidImportPlan.Summary summary = plan.getSummary();
        report.setTotalRows(summary.getTotalRows());
        report.setImportableRows(summary.getImportableRows());
        report.setHeldRows(summary.getHeldRows());
        report.setPilotRows(summary.getPilotRows());
        report.setExistingDeviceMatches(summary.getExistingDeviceMatches());
        report.setExistingInTargetWarehouse(summary.getExistingInTarget());
        report.setExistingUnassigned(summary.getExistingUnassigned());
        report.setNewCandidates(summary.getNewCandidates());
        report.setConflictRows(summary.getConflictRows());
        report.setUnresolvedCustodianRows(summary.getUnresolvedCustodianRows());
        report.setResolvedCustodianRows(summary.getResolvedCustodianRows());
        report.setBlankManagerRows(summary.getBlankManagerRows());
        report.setMissingManagerAccounts(summary.getMissingManagerAccounts());
        report.setNewWarehouses(summary.getNewWarehouses());
        report.setExistingWarehouses(summary.getExistingWarehouses());
        report.setWarehouseConflicts(summary.getWarehouseConflicts());
        report.setCreatedDevices(summary.getCreatedDevices());
        report.setReusedDevices(summary.getReusedDevices());
        report.setCreatedOpenings(summary.getCreatedOpenings());
        report.setCompletedOpenings(summary.getCompletedOpenings());
        report.setBlockers(new ArrayList<>(plan.getBlockers()));
        report.setWarnings(new ArrayList<>(plan.getWarnings()));
    }

    private TeachingAidImportReport.MasterDataReport copyMasterData(TeachingAidImportPlan.MasterDataPlan md) {
        TeachingAidImportReport.MasterDataReport report = new TeachingAidImportReport.MasterDataReport();
        report.setDepartmentStatus(md.getDepartmentStatus());
        report.setDepartmentId(md.getDepartmentId());
        report.setDepartmentCode(md.getDepartmentCode());
        report.setDepartmentName(md.getDepartmentName());
        report.setCategoryStatus(md.getCategoryStatus());
        report.setCategoryId(md.getCategoryId());
        report.setCategoryCode(md.getCategoryCode());
        report.setCategoryName(md.getCategoryName());
        report.setBrandStatus(md.getBrandStatus());
        report.setBrandId(md.getBrandId());
        report.setBrandCode(md.getBrandCode());
        report.setBrandName(md.getBrandName());
        report.setUnitStatus(md.getUnitStatus());
        report.setUnitId(md.getUnitId());
        report.setUnitCode(md.getUnitCode());
        report.setUnitName(md.getUnitName());
        report.setProductStatus(md.getProductStatus());
        report.setProductId(md.getProductId());
        report.setProductCode(md.getProductCode());
        report.setProductName(md.getProductName());
        report.setProductMessage(md.getProductMessage());
        return report;
    }

    private List<TeachingAidImportReport.SchoolReport> copySchools(List<TeachingAidImportPlan.SchoolPlan> schools) {
        List<TeachingAidImportReport.SchoolReport> result = new ArrayList<>();
        for (TeachingAidImportPlan.SchoolPlan school : schools) {
            TeachingAidImportReport.SchoolReport report = new TeachingAidImportReport.SchoolReport();
            report.setSchoolCode(school.getSchoolCode());
            report.setSchoolName(school.getSchoolName());
            report.setWarehouseCode(school.getWarehouseCode());
            report.setWarehouseName(school.getWarehouseName());
            report.setWarehouseStatus(school.getWarehouseStatus());
            report.setWarehouseId(school.getWarehouseId());
            report.setImportableCount(school.getImportableCount());
            report.setHeldCount(school.getHeldCount());
            report.setNewCount(school.getNewCount());
            report.setExistingInTargetCount(school.getExistingInTargetCount());
            report.setExistingUnassignedCount(school.getExistingUnassignedCount());
            report.setConflictCount(school.getConflictCount());
            report.setUnresolvedCustodianCount(school.getUnresolvedCustodianCount());
            report.setClientRequestId(school.getClientRequestId());
            report.setOpeningStatus(school.getOpeningStatus());
            report.setOpeningId(school.getOpeningId());
            report.setMessage(school.getMessage());
            result.add(report);
        }
        return result;
    }

    private List<TeachingAidImportReport.RowResult> copyRows(List<TeachingAidImportPlan.RowPlan> rows) {
        List<TeachingAidImportReport.RowResult> result = new ArrayList<>();
        for (TeachingAidImportPlan.RowPlan row : rows) {
            TeachingAidImportReport.RowResult report = new TeachingAidImportReport.RowResult();
            report.setSourceRow(row.getSourceRow());
            report.setSeq(row.getSeq());
            report.setSchoolCode(row.getSchoolCode());
            report.setSchoolName(row.getSchoolName());
            report.setManagerName(row.getManagerName());
            report.setSourceCode(row.getSourceCode());
            report.setNormalizedCode(row.getNormalizedCode());
            report.setBatch(row.getBatch());
            report.setStatus(row.getStatus());
            report.setFinalStatus(row.getFinalStatus());
            report.setMessage(row.getMessage());
            report.setImportable(row.isImportable());
            report.setIncludeInOpening(row.isIncludeInOpening());
            report.setConflict(row.isConflict());
            report.setDeviceId(row.getDeviceId());
            report.setWarehouseId(row.getWarehouseId());
            report.setOpeningId(row.getOpeningId());
            report.setCustodianId(row.getCustodianId());
            report.setProductId(row.getProductId());
            result.add(report);
        }
        return result;
    }

    private String deviceRemark(TeachingAidImportManifest manifest, TeachingAidImportPlan.RowPlan row) {
        return "弘毅教具导入；源表行 " + row.getSourceRow()
                + "；原始编号[" + row.getSourceCode() + "]"
                + "；清单 " + shortHash(manifest.getSource().getSha256());
    }

    private String newBatchNo(TeachingAidImportManifest manifest) {
        String timestamp = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").format(BusinessTime.now());
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        return "HY-" + timestamp + "-" + shortHash(manifest.getSource().getSha256()) + "-" + suffix;
    }

    private String shortHash(String hash) {
        return hash == null ? "unknown" : hash.substring(0, Math.min(8, hash.length()));
    }

    private String now() {
        return BusinessTime.now().toString();
    }

    private String toJson(TeachingAidImportReport report) {
        try {
            return objectMapper.writeValueAsString(report);
        } catch (Exception ex) {
            log.error("导入报告序列化失败", ex);
            throw new IllegalStateException("导入报告序列化失败", ex);
        }
    }

    private String safeJson(TeachingAidImportReport report) {
        try {
            return objectMapper.writeValueAsString(report);
        } catch (Exception ex) {
            log.error("失败报告序列化失败", ex);
            return "{\"status\":\"" + report.getStatus() + "\",\"reportSerializationError\":true}";
        }
    }

    private String append(String current, String message) {
        return current == null || current.isBlank() ? message : current + "；" + message;
    }
}
