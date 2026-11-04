package com.haucheng.erp.service;

import com.haucheng.erp.auth.CurrentUserContext;
import com.haucheng.erp.common.PageResult;
import com.haucheng.erp.common.Pagination;
import com.haucheng.erp.dto.*;
import com.haucheng.erp.entity.*;
import com.haucheng.erp.exception.BusinessException;
import com.haucheng.erp.mapper.*;
import com.haucheng.erp.utils.BusinessTime;
import com.haucheng.erp.vo.BusinessImportView;
import com.haucheng.erp.vo.CategoryView;
import com.haucheng.erp.vo.DepartmentView;
import com.haucheng.erp.vo.ProductView;
import com.haucheng.erp.vo.WarehouseView;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.NoTransactionException;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.ObjectMapper;

@Service
@RequiredArgsConstructor
public class BusinessImportService {
    public static final String TEMPLATE_VERSION = BusinessImportWorkbookService.TEMPLATE_VERSION;
    public static final List<String> IMPORT_PERMISSIONS = List.of(
            "system.department.create", "system.warehouse.create", "system.category.create",
            "system.brand.create", "system.unit.create", "system.product.create",
            "system.device.create", "inventory.stock.opening");

    private static final int PREVIEW_ROW_LIMIT = 1_000;
    private static final int BATCH_ROW_LIMIT = 2_000;
    private static final BigDecimal MAX_QUANTITY = new BigDecimal("99999999999999.9999");
    private static final Map<String, String> DEVICE_STATUSES = Map.ofEntries(
            Map.entry("在库", "IN_STOCK"), Map.entry("使用中", "IN_USE"),
            Map.entry("借出", "BORROWED"), Map.entry("维修中", "REPAIRING"),
            Map.entry("待换货", "PENDING_EXCHANGE"), Map.entry("已发货", "SHIPPED"),
            Map.entry("已报废", "SCRAPPED"), Map.entry("缺失", "MISSING"));
    private static final Set<String> INTERNAL_DEVICE_STATUSES = Set.copyOf(DEVICE_STATUSES.values());

    private final BusinessImportWorkbookService workbooks;
    private final BusinessImportMapper imports;
    private final DepartmentMapper departments;
    private final WarehouseMapper warehouses;
    private final CategoryMapper categories;
    private final BrandMapper brands;
    private final UnitMapper units;
    private final ProductMapper products;
    private final AssetDeviceMapper devices;
    private final StockMapper stocks;
    private final UserMapper users;
    private final DepartmentService departmentService;
    private final WarehouseService warehouseService;
    private final CategoryService categoryService;
    private final BrandService brandService;
    private final UnitService unitService;
    private final ProductService productService;
    private final AssetDeviceService deviceService;
    private final OpeningBalanceService openingService;
    private final InventoryScopeService scope;
    private final OperationLogService operationLog;
    private final ObjectMapper objectMapper;

    public byte[] createTemplate() {
        return workbooks.createTemplate();
    }

    public BusinessImportView preview(MultipartFile file, LocalDate snapshotDate) {
        validateSnapshotDate(snapshotDate);
        Plan plan = prepare(workbooks.parse(file));
        return toView(plan, snapshotDate, PREVIEW_ROW_LIMIT);
    }

    @Transactional
    public BusinessImportView apply(MultipartFile file, LocalDate snapshotDate,
                                    String expectedSha256, String clientRequestId) {
        validateSnapshotDate(snapshotDate);
        validateRequestKey(clientRequestId);
        BusinessImportWorkbookService.ParsedWorkbook workbook = workbooks.parse(file);
        if (!Objects.equals(workbook.sha256(), expectedSha256)) {
            throw BusinessException.conflict("文件与预检时不一致，请重新选择并预检");
        }
        BusinessImportBatch prior = imports.selectByRequestKey(clientRequestId);
        if (prior != null) {
            if (!Objects.equals(prior.getSourceSha256(), workbook.sha256())
                    || !Objects.equals(prior.getSnapshotDate(), snapshotDate)) {
                throw BusinessException.conflict("该请求编号已用于其他文件或快照日期");
            }
            return getById(prior.getId());
        }

        Plan plan = prepare(workbook);
        BusinessImportBatch batch = buildBatch(plan, snapshotDate, clientRequestId);
        try {
            imports.insertBatch(batch);
        } catch (DataIntegrityViolationException ex) {
            prior = imports.selectByRequestKey(clientRequestId);
            if (prior != null && Objects.equals(prior.getSourceSha256(), workbook.sha256())
                    && Objects.equals(prior.getSnapshotDate(), snapshotDate)) {
                return getById(prior.getId());
            }
            throw BusinessException.conflict("导入请求已被并发使用");
        }

        applyDepartments(plan);
        applyCategories(plan);
        applyBrands(plan);
        applyUnits(plan);
        applyWarehouses(plan);
        applyProducts(plan);
        applyDevices(plan, batch);
        applyStocks(plan, batch);

        recalculateCounts(batch, plan.rows);
        batch.setStatus(batch.getProblemRows() == 0 ? "COMPLETED" : "COMPLETED_WITH_ISSUES");
        batch.setCompletedRows(batch.getCreateRows());
        for (RowState row : plan.rows) insertAuditRow(batch.getId(), row);
        if (imports.completeBatch(batch) != 1) throw BusinessException.conflict("导入批次状态已变化");
        operationLog.record("BUSINESS_IMPORT", batch.getBatchNo(),
                "完整业务数据导入：新增" + batch.getCreateRows() + "，跳过" + batch.getSkipRows()
                        + "，问题" + batch.getProblemRows());
        return getById(batch.getId());
    }

    public PageResult<BusinessImportView> getPage(String keyword, Integer page, Integer size) {
        Pagination pagination = Pagination.of(page, size);
        Long operator = "ALL".equals(CurrentUserContext.require().getDataScope())
                ? null : CurrentUserContext.require().getUserId();
        String normalized = trim(keyword);
        List<BusinessImportView> rows = imports.selectPage(operator, normalized, pagination);
        rows.forEach(view -> view.setProblemRows(view.getConflictRows() + view.getPermissionDeniedRows()
                + view.getDependencyBlockedRows() + view.getFailedRows()));
        return new PageResult<>(rows, pagination.page(), pagination.size(),
                imports.count(operator, normalized));
    }

    public BusinessImportView getById(Long id) {
        BusinessImportView view = imports.selectViewById(id);
        if (view == null) throw BusinessException.notFound("导入批次不存在");
        ensureBatchAccess(view);
        BusinessImportBatch batch = imports.selectByRequestKey(view.getRequestKey());
        return hydrateView(view, batch, BATCH_ROW_LIMIT);
    }

    public byte[] createResultWorkbook(Long id) {
        BusinessImportView view = getById(id);
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("导入结果");
            String[] headers = {"工作表", "Excel行", "业务类型", "业务键", "对象名称", "结果", "说明", "目标类型", "目标ID"};
            Row header = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                header.createCell(i).setCellValue(headers[i]);
                sheet.setColumnWidth(i, (i == 6 ? 55 : 18) * 256);
            }
            List<BusinessImportRow> rows = imports.selectAllRows(id);
            for (int i = 0; i < rows.size(); i++) {
                BusinessImportRow source = rows.get(i);
                Row target = sheet.createRow(i + 1);
                String[] values = {source.getSheetName(), String.valueOf(source.getExcelRow()),
                        source.getBusinessType(), source.getBusinessKey(), source.getObjectName(),
                        source.getResultStatus(), source.getMessage(), source.getTargetType(),
                        source.getTargetId() == null ? "" : String.valueOf(source.getTargetId())};
                for (int column = 0; column < values.length; column++) {
                    target.createCell(column).setCellValue(values[column] == null ? "" : values[column]);
                }
            }
            workbook.write(output);
            return output.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("导入结果导出失败", ex);
        }
    }

    private Plan prepare(BusinessImportWorkbookService.ParsedWorkbook workbook) {
        Plan plan = new Plan(workbook);
        for (BusinessImportWorkbookService.ParsedRow source : workbook.rows()) {
            RowState state = new RowState(source);
            plan.rows.add(state);
            switch (source.businessType()) {
                case "DEPARTMENT" -> parseDepartment(plan, state);
                case "WAREHOUSE" -> parseWarehouse(plan, state);
                case "CATEGORY" -> parseCategory(plan, state);
                case "BRAND" -> parseBrand(plan, state);
                case "UNIT" -> parseUnit(plan, state);
                case "PRODUCT" -> parseProduct(plan, state);
                case "DEVICE" -> parseDevice(plan, state);
                case "STOCK" -> parseStock(plan, state);
                default -> fail(state, "FAILED", "不支持的导入类型");
            }
        }
        plan.reindex();
        markNameDuplicates(plan);
        resolveDepartments(plan);
        resolveCategories(plan);
        resolveBrands(plan);
        resolveUnits(plan);
        resolveWarehouses(plan);
        resolveProducts(plan);
        validateDevices(plan);
        validateStocks(plan);
        return plan;
    }

    private void parseDepartment(Plan plan, RowState state) {
        String code = optionalCode(state, "部门编码");
        String name = requiredText(state, "部门名称", 100);
        String parentCode = optionalCode(state, "上级部门编码");
        String parentName = optionalText(state, "上级部门名称", 100);
        String leaderUsername = optionalText(state, "负责人用户名", 64);
        Integer sort = integerValue(state, "排序", 0);
        Boolean status = statusValue(state, "状态");
        var input = new DepartmentInput(code, name, parentCode, parentName, leaderUsername, sort, status);
        state.input = input;
        plan.departmentList.add(new EntityRef<>("DEPARTMENT", code, name, input, state));
    }

    private void parseWarehouse(Plan plan, RowState state) {
        var input = new WarehouseInput(optionalCode(state, "仓库编码"),
                requiredText(state, "仓库名称", 100), optionalCode(state, "部门编码"),
                optionalText(state, "部门名称", 100), optionalText(state, "备注", 500),
                statusValue(state, "状态"));
        state.input = input;
        plan.warehouseList.add(new EntityRef<>("WAREHOUSE", input.code(), input.name(), input, state));
    }

    private void parseCategory(Plan plan, RowState state) {
        var input = new CategoryInput(optionalCode(state, "分类编码"),
                requiredText(state, "分类名称", 100), optionalCode(state, "上级分类编码"),
                optionalText(state, "上级分类名称", 100), integerValue(state, "排序", 0),
                statusValue(state, "状态"));
        state.input = input;
        plan.categoryList.add(new EntityRef<>("CATEGORY", input.code(), input.name(), input, state));
    }

    private void parseBrand(Plan plan, RowState state) {
        var input = new BrandInput(optionalCode(state, "品牌编码"),
                requiredText(state, "品牌名称", 100), optionalText(state, "备注", 500),
                statusValue(state, "状态"));
        state.input = input;
        plan.brandList.add(new EntityRef<>("BRAND", input.code(), input.name(), input, state));
    }

    private void parseUnit(Plan plan, RowState state) {
        var input = new UnitInput(optionalCode(state, "单位编码"),
                requiredText(state, "单位名称", 100), integerValue(state, "小数精度", null),
                statusValue(state, "状态"));
        if (input.precision() == null || input.precision() < 0 || input.precision() > 8) {
            fail(state, "FAILED", "小数精度必须为0至8的整数");
        }
        state.input = input;
        plan.unitList.add(new EntityRef<>("UNIT", input.code(), input.name(), input, state));
    }

    private void parseProduct(Plan plan, RowState state) {
        var input = new ProductInput(
                optionalCode(state, "物资编码"), requiredText(state, "物资名称", 150), null,
                optionalCode(state, "分类编码"), optionalText(state, "分类名称", 100),
                optionalCode(state, "品牌编码"), optionalText(state, "品牌名称", 100),
                optionalCode(state, "单位编码"), optionalText(state, "单位名称", 100),
                optionalText(state, "型号", 150), optionalText(state, "规格", 500),
                booleanValue(state, "SN管理"), booleanValue(state, "MAC管理"),
                booleanValue(state, "固定资产"), booleanValue(state, "启用二维码"),
                decimalValue(state, "安全库存", BigDecimal.ZERO),
                decimalValue(state, "最低库存", BigDecimal.ZERO),
                decimalValue(state, "最高库存", BigDecimal.ZERO),
                optionalText(state, "备注", 500), statusValue(state, "状态"));
        String type = switch (trim(state.source.value("物资类型"))) {
            case "数量型", "QUANTITY" -> "QUANTITY";
            case "设备型", "DEVICE" -> "DEVICE";
            default -> null;
        };
        if (type == null) fail(state, "FAILED", "物资类型必须为数量型或设备型");
        input = input.withType(type);
        if (input.minStock().compareTo(input.maxStock()) > 0) fail(state, "FAILED", "最低库存不能高于最高库存");
        if (input.safetyStock().compareTo(input.maxStock()) > 0) fail(state, "FAILED", "安全库存不能高于最高库存");
        state.input = input;
        plan.productList.add(new EntityRef<>("PRODUCT", input.code(), input.name(), input, state));
    }

    private void parseDevice(Plan plan, RowState state) {
        String code = exactCode(state, "设备编号", 64);
        var input = new DeviceInput(code, optionalCode(state, "物资编码"),
                optionalText(state, "物资名称", 150), deviceStatusValue(state, "设备状态"),
                optionalCode(state, "仓库编码"), optionalText(state, "仓库名称", 100),
                optionalText(state, "SN", 128), optionalText(state, "MAC", 32),
                optionalText(state, "固定资产编号", 64), sourceText(state, "来源部门", 150),
                sourceText(state, "来源使用人", 100), sourceText(state, "来源保管人", 100),
                sourceText(state, "管理人员", 150), sourceText(state, "存放位置", 255),
                dateTimeValue(state, "采购日期"), dateTimeValue(state, "入库日期"),
                dateTimeValue(state, "首次使用日期"), dateTimeValue(state, "保修开始日期"),
                dateTimeValue(state, "保修结束日期"), optionalText(state, "备注", 500),
                optionalText(state, "注意事项", 1000));
        if (input.warrantyStartAt() != null && input.warrantyEndAt() != null
                && input.warrantyEndAt().isBefore(input.warrantyStartAt())) {
            fail(state, "FAILED", "保修结束日期不能早于开始日期");
        }
        state.input = input;
        plan.deviceList.add(new EntityRef<>("DEVICE", input.deviceCode(), input.productName(), input, state));
    }

    private void parseStock(Plan plan, RowState state) {
        BigDecimal quantity = decimalValue(state, "当前数量", null);
        if (quantity == null || quantity.signum() < 0 || quantity.compareTo(MAX_QUANTITY) > 0
                || quantity.stripTrailingZeros().scale() > 4) {
            fail(state, "FAILED", "当前数量必须为0至允许上限内的数字，最多4位小数");
        }
        var input = new StockInput(optionalCode(state, "仓库编码"),
                optionalText(state, "仓库名称", 100), optionalCode(state, "物资编码"),
                optionalText(state, "物资名称", 150), quantity);
        state.input = input;
        plan.stockList.add(new EntityRef<>("STOCK", input.productCode(), input.productName(), input, state));
    }

    private void markNameDuplicates(Plan plan) {
        markNameDuplicates(plan.departmentIndex, "部门名称在文件内重复");
        markNameDuplicates(plan.categoryIndex, "分类名称在文件内重复");
        markNameDuplicates(plan.warehouseIndex, "仓库名称在文件内重复");
        markNameDuplicates(plan.brandIndex, "品牌名称在文件内重复");
        markNameDuplicates(plan.unitIndex, "单位名称在文件内重复");
        for (List<EntityRef<ProductInput>> refs : plan.productIndex.byName.values()) {
            if (refs.size() <= 1) continue;
            for (EntityRef<ProductInput> ref : refs) {
                if (ref.code == null) fail(ref.state, "CONFLICT", "物资名称在文件内重复；请填写物资编码");
            }
        }
        for (List<EntityRef<ProductInput>> refs : plan.productIndex.byCode.values()) {
            if (refs.size() > 1) refs.forEach(ref -> fail(ref.state, "CONFLICT", "物资编码在文件内重复"));
        }
    }

    private <T> void markNameDuplicates(MasterIndex<T> index, String message) {
        for (List<EntityRef<T>> refs : index.byName.values()) {
            if (refs.size() <= 1) continue;
            for (EntityRef<T> ref : refs) fail(ref.state, "CONFLICT", message);
        }
        for (List<EntityRef<T>> refs : index.byCode.values()) {
            if (refs.size() <= 1) continue;
            for (EntityRef<T> ref : refs) fail(ref.state, "CONFLICT", "业务编码在文件内重复");
        }
    }

    private void resolveDepartments(Plan plan) {
        Set<RowState> visiting = Collections.newSetFromMap(new IdentityHashMap<>());
        for (EntityRef<DepartmentInput> ref : plan.departmentList) resolveDepartment(plan, ref, visiting);
    }

    private EntityRef<DepartmentInput> departmentRef(Plan plan, String code, String name) {
        EntityRef<DepartmentInput> ref = plan.departmentIndex.find(code, name);
        if (ref != null) return ref;
        SysDepartment existing = findDepartment(code, name);
        if (existing == null) return null;
        EntityRef<DepartmentInput> external = new EntityRef<>("DEPARTMENT", existing.getDepartmentCode(),
                existing.getDepartmentName(), null, null);
        external.targetId = existing.getId();
        return external;
    }

    private EntityRef<CategoryInput> categoryRef(Plan plan, String code, String name) {
        EntityRef<CategoryInput> ref = plan.categoryIndex.find(code, name);
        if (ref != null) return ref;
        MdCategory existing = findCategory(code, name);
        if (existing == null) return null;
        EntityRef<CategoryInput> external = new EntityRef<>("CATEGORY", existing.getCategoryCode(),
                existing.getCategoryName(), null, null);
        external.targetId = existing.getId();
        return external;
    }

    private EntityRef<BrandInput> brandRef(Plan plan, String code, String name) {
        EntityRef<BrandInput> ref = plan.brandIndex.find(code, name);
        if (ref != null) return ref;
        MdBrand existing = findBrand(code, name);
        if (existing == null) return null;
        EntityRef<BrandInput> external = new EntityRef<>("BRAND", existing.getBrandCode(),
                existing.getBrandName(), null, null);
        external.targetId = existing.getId();
        return external;
    }

    private EntityRef<UnitInput> unitRef(Plan plan, String code, String name) {
        EntityRef<UnitInput> ref = plan.unitIndex.find(code, name);
        if (ref != null) return ref;
        MdUnit existing = findUnit(code, name);
        if (existing == null) return null;
        EntityRef<UnitInput> external = new EntityRef<>("UNIT", existing.getUnitCode(),
                existing.getUnitName(), null, null);
        external.targetId = existing.getId();
        return external;
    }

    private EntityRef<ProductInput> productRef(Plan plan, String code, String name) {
        EntityRef<ProductInput> ref = plan.productIndex.find(code, name);
        if (ref != null) return ref;
        MdProduct existing = findProduct(code, name);
        if (existing == null) return null;
        EntityRef<ProductInput> external = new EntityRef<>("PRODUCT", existing.getProductCode(),
                existing.getProductName(), null, null);
        external.targetId = existing.getId();
        return external;
    }

    private EntityRef<WarehouseInput> warehouseRef(Plan plan, String code, String name) {
        EntityRef<WarehouseInput> ref = plan.warehouseIndex.find(code, name);
        if (ref != null) return ref;
        WhWarehouse existing = findWarehouse(code, name);
        if (existing == null) return null;
        EntityRef<WarehouseInput> external = new EntityRef<>("WAREHOUSE", existing.getWarehouseCode(),
                existing.getWarehouseName(), null, null);
        external.targetId = existing.getId();
        return external;
    }

    private void resolveDepartment(Plan plan, EntityRef<DepartmentInput> ref, Set<RowState> visiting) {
        if (!unresolved(ref.state)) return;
        if (!visiting.add(ref.state)) {
            fail(ref.state, "CONFLICT", "部门上级关系存在循环");
            return;
        }
        DepartmentInput input = ref.input;
        EntityRef<DepartmentInput> parent = departmentRef(plan, input.parentCode(), input.parentName());
        if (hasIdentifier(input.parentCode(), input.parentName()) && parent == null) {
            fail(ref.state, "DEPENDENCY_BLOCKED", "上级部门在文件或系统中不存在且无法唯一识别");
        } else if (parent != null) {
            if (parent.state != null) resolveDepartment(plan, parent, visiting);
            if (!usableRef(parent)) fail(ref.state, "DEPENDENCY_BLOCKED", "上级部门未通过校验");
        }
        SysDepartment existing = findDepartment(input.code(), input.name());
        if (existing != null) {
            ref.targetId = existing.getId();
            if (input.code() != null && !input.code().equals(existing.getDepartmentCode())) {
                fail(ref.state, "CONFLICT", "部门名称匹配到不同编码的现有记录");
            } else if (parent != null && parent.targetId != null && !Objects.equals(parent.targetId, existing.getParentId())) {
                fail(ref.state, "CONFLICT", "上级部门与现有记录不一致");
            } else if (parent != null && parent.targetId == null) {
                fail(ref.state, "CONFLICT", "现有部门不能关联文件内新建的上级部门");
            }
            Long leaderId = findLeader(input.leaderUsername(), ref.state);
            if (!Objects.equals(existing.getSortOrder(), input.sortOrder())
                    || !Objects.equals(existing.getStatus(), input.status())
                    || !Objects.equals(existing.getLeaderId(), leaderId)) {
                fail(ref.state, "CONFLICT", "现有部门字段与Excel不一致，系统不会覆盖");
            } else {
                pass(ref.state, "SKIP", ref.targetId, "已存在且内容一致");
            }
        } else {
            if (input.leaderUsername() != null) {
                fail(ref.state, "FAILED", "新建部门不能同时指定必须已属于该部门的负责人；请先维护部门，再导入负责人");
            }
            requirePermission(ref.state, "system.department.create");
            if (!invalid(ref.state)) pending(ref.state, ref.targetId, "将新建部门");
        }
        visiting.remove(ref.state);
    }

    private void resolveCategories(Plan plan) {
        Set<RowState> visiting = Collections.newSetFromMap(new IdentityHashMap<>());
        for (EntityRef<CategoryInput> ref : plan.categoryList) resolveCategory(plan, ref, visiting);
    }

    private void resolveCategory(Plan plan, EntityRef<CategoryInput> ref, Set<RowState> visiting) {
        if (!unresolved(ref.state)) return;
        if (!visiting.add(ref.state)) {
            fail(ref.state, "CONFLICT", "分类上级关系存在循环");
            return;
        }
        CategoryInput input = ref.input;
        EntityRef<CategoryInput> parent = categoryRef(plan, input.parentCode(), input.parentName());
        if (hasIdentifier(input.parentCode(), input.parentName()) && parent == null) {
            fail(ref.state, "DEPENDENCY_BLOCKED", "上级分类在文件或系统中不存在且无法唯一识别");
        } else if (parent != null) {
            if (parent.state != null) resolveCategory(plan, parent, visiting);
            if (!usableRef(parent)) fail(ref.state, "DEPENDENCY_BLOCKED", "上级分类未通过校验");
        }
        MdCategory existing = findCategory(input.code(), input.name());
        if (existing != null) {
            ref.targetId = existing.getId();
            if (input.code() != null && !input.code().equals(existing.getCategoryCode())) {
                fail(ref.state, "CONFLICT", "分类名称匹配到不同编码的现有记录");
            } else if (parent != null && parent.targetId != null && !Objects.equals(parent.targetId, existing.getParentId())) {
                fail(ref.state, "CONFLICT", "上级分类与现有记录不一致");
            } else if (parent != null && parent.targetId == null) {
                fail(ref.state, "CONFLICT", "现有分类不能关联文件内新建的上级分类");
            }
            if (!Objects.equals(existing.getSortOrder(), input.sortOrder())
                    || !Objects.equals(existing.getStatus(), input.status())) {
                fail(ref.state, "CONFLICT", "现有分类字段与Excel不一致，系统不会覆盖");
            } else {
                pass(ref.state, "SKIP", ref.targetId, "已存在且内容一致");
            }
        } else {
            requirePermission(ref.state, "system.category.create");
            if (!invalid(ref.state)) pending(ref.state, null, "将新建分类");
        }
        visiting.remove(ref.state);
    }

    private void resolveBrands(Plan plan) {
        for (EntityRef<BrandInput> ref : plan.brandList) {
            if (!unresolved(ref.state)) continue;
            BrandInput input = ref.input;
            MdBrand existing = findBrand(input.code(), input.name());
            if (existing != null) {
                ref.targetId = existing.getId();
                if (input.code() != null && !input.code().equals(existing.getBrandCode())) {
                    fail(ref.state, "CONFLICT", "品牌名称匹配到不同编码的现有记录");
                } else if (!Objects.equals(existing.getRemark(), input.remark())
                        || !Objects.equals(existing.getStatus(), input.status())) {
                    fail(ref.state, "CONFLICT", "现有品牌字段与Excel不一致，系统不会覆盖");
                } else {
                    pass(ref.state, "SKIP", ref.targetId, "已存在且内容一致");
                }
            } else {
                requirePermission(ref.state, "system.brand.create");
                if (!invalid(ref.state)) pending(ref.state, null, "将新建品牌");
            }
        }
    }

    private void resolveUnits(Plan plan) {
        for (EntityRef<UnitInput> ref : plan.unitList) {
            if (!unresolved(ref.state)) continue;
            UnitInput input = ref.input;
            MdUnit existing = findUnit(input.code(), input.name());
            if (existing != null) {
                ref.targetId = existing.getId();
                if (input.code() != null && !input.code().equals(existing.getUnitCode())) {
                    fail(ref.state, "CONFLICT", "单位名称匹配到不同编码的现有记录");
                } else if (!Objects.equals(existing.getPrecisionScale(), input.precision())
                        || !Objects.equals(existing.getStatus(), input.status())) {
                    fail(ref.state, "CONFLICT", "现有单位字段与Excel不一致，系统不会覆盖");
                } else {
                    pass(ref.state, "SKIP", ref.targetId, "已存在且内容一致");
                }
            } else {
                requirePermission(ref.state, "system.unit.create");
                if (!invalid(ref.state)) pending(ref.state, null, "将新建单位");
            }
        }
    }

    private void resolveWarehouses(Plan plan) {
        for (EntityRef<WarehouseInput> ref : plan.warehouseList) {
            if (!unresolved(ref.state)) continue;
            WarehouseInput input = ref.input;
            EntityRef<DepartmentInput> department = departmentRef(plan, input.departmentCode(), input.departmentName());
            if (hasIdentifier(input.departmentCode(), input.departmentName()) && department == null) {
                fail(ref.state, "DEPENDENCY_BLOCKED", "仓库所属部门不存在且无法唯一识别");
            } else if (department != null && !usableRef(department)) {
                fail(ref.state, "DEPENDENCY_BLOCKED", "仓库所属部门未通过校验");
            } else if (department != null && !departmentActive(department)) {
                fail(ref.state, "DEPENDENCY_BLOCKED", "仓库所属部门已停用");
            }
            WhWarehouse existing = findWarehouse(input.code(), input.name());
            if (existing != null) {
                ref.targetId = existing.getId();
                if (input.code() != null && !input.code().equals(existing.getWarehouseCode())) {
                    fail(ref.state, "CONFLICT", "仓库名称匹配到不同编码的现有记录");
                } else if (department != null && department.targetId != null
                        && !Objects.equals(department.targetId, existing.getDepartmentId())) {
                    fail(ref.state, "CONFLICT", "仓库所属部门与现有记录不一致");
                } else if (department != null && department.targetId == null) {
                    fail(ref.state, "CONFLICT", "现有仓库不能关联文件内新建的部门");
                }
                try {
                    scope.ensureDepartment(existing.getDepartmentId());
                } catch (BusinessException ex) {
                    fail(ref.state, "PERMISSION_DENIED", ex.getMessage());
                }
                if (!Objects.equals(existing.getRemark(), input.remark())
                        || !Objects.equals(existing.getStatus(), input.status())) {
                    fail(ref.state, "CONFLICT", "现有仓库字段与Excel不一致，系统不会覆盖");
                } else {
                    pass(ref.state, "SKIP", ref.targetId, "已存在且内容一致");
                }
            } else {
                requirePermission(ref.state, "system.warehouse.create");
                if (department != null && department.targetId != null) {
                    try {
                        scope.ensureDepartment(department.targetId);
                    } catch (BusinessException ex) {
                        fail(ref.state, "PERMISSION_DENIED", ex.getMessage());
                    }
                } else if (department == null && !"ALL".equals(CurrentUserContext.require().getDataScope())) {
                    fail(ref.state, "PERMISSION_DENIED", "当前数据范围不能创建全局仓库");
                }
                if (!invalid(ref.state)) pending(ref.state, null, "将新建仓库");
            }
        }
    }

    private void resolveProducts(Plan plan) {
        for (EntityRef<ProductInput> ref : plan.productList) {
            if (!unresolved(ref.state)) continue;
            ProductInput input = ref.input;
            EntityRef<CategoryInput> category = categoryRef(plan, input.categoryCode(), input.categoryName());
            EntityRef<BrandInput> brand = brandRef(plan, input.brandCode(), input.brandName());
            EntityRef<UnitInput> unit = unitRef(plan, input.unitCode(), input.unitName());
            if (category == null || !usableRef(category)) fail(ref.state, "DEPENDENCY_BLOCKED", "分类不存在或未通过校验");
            if (brand == null || !usableRef(brand)) fail(ref.state, "DEPENDENCY_BLOCKED", "品牌不存在或未通过校验");
            if (unit == null || !usableRef(unit)) fail(ref.state, "DEPENDENCY_BLOCKED", "单位不存在或未通过校验");
            if (category != null && !categoryActive(category)) fail(ref.state, "DEPENDENCY_BLOCKED", "分类已停用");
            if (brand != null && !brandActive(brand)) fail(ref.state, "DEPENDENCY_BLOCKED", "品牌已停用");
            if (unit != null && !unitActive(unit)) fail(ref.state, "DEPENDENCY_BLOCKED", "单位已停用");
            ref.category = category;
            ref.brand = brand;
            ref.unit = unit;
            if (invalid(ref.state)) continue;
            if (input.code() == null && products.selectByNameExact(input.name()).size() > 1) {
                fail(ref.state, "CONFLICT", "系统中存在多个同名物资，请填写物资编码");
                continue;
            }

            MdProduct existing = findProduct(input.code(), input.name());
            if (existing != null) {
                ref.targetId = existing.getId();
                if (category.targetId == null || brand.targetId == null || unit.targetId == null) {
                    fail(ref.state, "CONFLICT", "现有物资不能关联文件内新建的主数据");
                } else if (input.code() != null && !input.code().equals(existing.getProductCode())) {
                    fail(ref.state, "CONFLICT", "物资名称匹配到不同编码的现有记录");
                } else if (!sameProduct(existing, input, category.targetId, brand.targetId, unit.targetId)) {
                    fail(ref.state, "CONFLICT", "现有物资字段与Excel不一致，系统不会覆盖");
                } else {
                    pass(ref.state, "SKIP", ref.targetId, "已存在且内容一致");
                }
            } else {
                requirePermission(ref.state, "system.product.create");
                if (!invalid(ref.state)) pending(ref.state, null, "将新建物资");
            }
        }
    }

    private void validateDevices(Plan plan) {
        Map<String, List<EntityRef<DeviceInput>>> byCode = new HashMap<>();
        for (EntityRef<DeviceInput> ref : plan.deviceList) {
            if (ref.code != null) byCode.computeIfAbsent(ref.code, ignored -> new ArrayList<>()).add(ref);
        }
        for (List<EntityRef<DeviceInput>> refs : byCode.values()) {
            if (refs.size() > 1) refs.forEach(ref -> fail(ref.state, "CONFLICT", "设备编号在文件内重复"));
        }
        for (EntityRef<DeviceInput> ref : plan.deviceList) {
            if (!unresolved(ref.state)) continue;
            DeviceInput input = ref.input;
            EntityRef<ProductInput> product = productRef(plan, input.productCode(), input.productName());
            EntityRef<WarehouseInput> warehouse = warehouseRef(plan, input.warehouseCode(), input.warehouseName());
            ref.product = product;
            ref.warehouse = warehouse;
            if (hasIdentifier(input.productCode(), input.productName()) && product == null) {
                fail(ref.state, "DEPENDENCY_BLOCKED", "设备物资不存在且无法唯一识别");
            } else if (product != null && !usableRef(product)) {
                fail(ref.state, "DEPENDENCY_BLOCKED", "设备物资未通过校验");
            } else if (product != null && !"DEVICE".equals(productRefType(product))) {
                fail(ref.state, "CONFLICT", "设备只能关联设备型物资");
            }
            if (hasIdentifier(input.warehouseCode(), input.warehouseName()) && warehouse == null) {
                fail(ref.state, "DEPENDENCY_BLOCKED", "设备仓库不存在且无法唯一识别");
            } else if (warehouse != null && !usableRef(warehouse)) {
                fail(ref.state, "DEPENDENCY_BLOCKED", "设备仓库未通过校验");
            }
            if (!"IN_STOCK".equals(input.status()) && warehouse != null) {
                fail(ref.state, "CONFLICT", "只有“在库”设备才能填写仓库");
            }
            if (product != null && !productActive(product)) fail(ref.state, "DEPENDENCY_BLOCKED", "设备物资已停用");
            if (warehouse != null && !warehouseActive(warehouse)) fail(ref.state, "DEPENDENCY_BLOCKED", "设备仓库已停用");
            if ("IN_STOCK".equals(input.status()) && warehouse != null) {
                if (product == null) fail(ref.state, "DEPENDENCY_BLOCKED", "进入库存的设备必须关联设备型物资");
            }
            ensureSourceDepartmentScope(ref.state, input.sourceDepartmentName());
            if (invalid(ref.state)) continue;

            AssetDevice existing = devicesByCode(input.deviceCode());
            if (existing != null) {
                ref.targetId = existing.getId();
                AssetDevice candidate = toSnapshotDevice(input, product, warehouse);
                if (!sameDevice(existing, candidate)) {
                    fail(ref.state, "CONFLICT", "现有设备字段与Excel不一致，系统不会覆盖");
                } else {
                    pass(ref.state, "SKIP", ref.targetId, "已存在且内容一致");
                }
            } else {
                if (input.serialNumber() != null && devices.countBySerial(input.serialNumber(), null) > 0)
                    fail(ref.state, "CONFLICT", "SN已被其他设备使用");
                if (input.macAddress() != null && devices.countByMac(normalizeMac(input.macAddress()), null) > 0)
                    fail(ref.state, "CONFLICT", "MAC已被其他设备使用");
                if (input.assetNo() != null && devices.countByAssetNo(input.assetNo(), null) > 0)
                    fail(ref.state, "CONFLICT", "固定资产编号已被其他设备使用");
                if ("IN_STOCK".equals(input.status()) && warehouse != null) {
                    requirePermission(ref.state, "inventory.stock.opening");
                }
                requirePermission(ref.state, "system.device.create");
                if (!invalid(ref.state)) pending(ref.state, null, "将新建设备快照");
            }
        }
    }

    private void validateStocks(Plan plan) {
        Set<String> keys = new HashSet<>();
        for (EntityRef<StockInput> ref : plan.stockList) {
            if (!unresolved(ref.state)) continue;
            StockInput input = ref.input;
            EntityRef<WarehouseInput> warehouse = warehouseRef(plan, input.warehouseCode(), input.warehouseName());
            EntityRef<ProductInput> product = productRef(plan, input.productCode(), input.productName());
            ref.warehouse = warehouse;
            ref.product = product;
            if (warehouse == null || !usableRef(warehouse))
                fail(ref.state, "DEPENDENCY_BLOCKED", "库存仓库不存在或未通过校验");
            if (product == null || !usableRef(product))
                fail(ref.state, "DEPENDENCY_BLOCKED", "库存物资不存在或未通过校验");
            if (product != null && !"QUANTITY".equals(productRefType(product)))
                fail(ref.state, "CONFLICT", "库存快照只允许数量型物资；设备型库存由设备台账推导");
            if (product != null && !productActive(product)) fail(ref.state, "DEPENDENCY_BLOCKED", "库存物资已停用");
            if (warehouse != null && !warehouseActive(warehouse)) fail(ref.state, "DEPENDENCY_BLOCKED", "库存仓库已停用");
            String key = (input.warehouseCode() == null ? "" : input.warehouseCode())
                    + "|" + input.warehouseName() + "|"
                    + (input.productCode() == null ? "" : input.productCode()) + "|" + input.productName();
            if (!keys.add(key)) fail(ref.state, "CONFLICT", "同一仓库物资在库存快照中重复");
            if (invalid(ref.state)) continue;
            if (input.quantity() == null) continue;

            if (warehouse.targetId != null) {
                WhWarehouse storedWarehouse = warehouses.selectById(warehouse.targetId);
                if (storedWarehouse == null || !Boolean.TRUE.equals(storedWarehouse.getStatus()))
                    fail(ref.state, "CONFLICT", "库存仓库不存在或已停用");
                else {
                    try {
                        scope.ensureDepartment(storedWarehouse.getDepartmentId());
                    } catch (BusinessException ex) {
                        fail(ref.state, "PERMISSION_DENIED", ex.getMessage());
                    }
                }
            }
            if (product != null && product.targetId != null && devices.countByProduct(product.targetId) > 0) {
                fail(ref.state, "CONFLICT", "数量型物资已存在设备实例，不能建立数量库存");
            }
            if (invalid(ref.state)) continue;
            if (warehouse.targetId != null && product.targetId != null) {
                InvStock stock = stocks.selectByWarehouseAndProduct(warehouse.targetId, product.targetId);
                if (stock == null) {
                    if (input.quantity().signum() == 0) pass(ref.state, "SKIP", null, "当前数量为0，无库存记录");
                    else {
                        requirePermission(ref.state, "inventory.stock.opening");
                        if (!invalid(ref.state)) pending(ref.state, null, "将建立期初库存");
                    }
                } else if (stock.getQuantity().compareTo(input.quantity()) == 0
                        && (stock.getLockedQuantity() == null || stock.getLockedQuantity().signum() == 0)) {
                    pass(ref.state, "SKIP", stock.getId(), "库存余额已一致");
                } else {
                    fail(ref.state, "CONFLICT", "现有库存余额或锁定数量与Excel不一致，系统不会覆盖");
                }
            } else if (input.quantity().signum() == 0) {
                pass(ref.state, "SKIP", null, "当前数量为0，无库存记录");
            } else {
                requirePermission(ref.state, "inventory.stock.opening");
                if (!invalid(ref.state)) pending(ref.state, null, "将建立期初库存");
            }
        }
    }

    private EntityRef<ProductInput> findProductRef(Plan plan, String code, String name) {
        return plan.productIndex.find(code, name);
    }

    private String productRefType(EntityRef<ProductInput> ref) {
        if (ref == null) return null;
        if (ref.input != null) return ref.input.type();
        if (ref.targetId == null) return null;
        MdProduct product = products.selectById(ref.targetId);
        return product == null ? null : product.getProductType();
    }

    private boolean categoryActive(EntityRef<CategoryInput> ref) {
        if (ref.input != null) return Boolean.TRUE.equals(ref.input.status());
        return ref.targetId != null && categories.countActive(ref.targetId) == 1;
    }

    private boolean departmentActive(EntityRef<DepartmentInput> ref) {
        if (ref.input != null) return Boolean.TRUE.equals(ref.input.status());
        return ref.targetId != null && departments.countActive(ref.targetId) == 1;
    }

    private boolean brandActive(EntityRef<BrandInput> ref) {
        if (ref.input != null) return Boolean.TRUE.equals(ref.input.status());
        return ref.targetId != null && brands.countActive(ref.targetId) == 1;
    }

    private boolean unitActive(EntityRef<UnitInput> ref) {
        if (ref.input != null) return Boolean.TRUE.equals(ref.input.status());
        return ref.targetId != null && units.countActive(ref.targetId) == 1;
    }

    private boolean productActive(EntityRef<ProductInput> ref) {
        if (ref == null) return false;
        if (ref.input != null) return Boolean.TRUE.equals(ref.input.status());
        if (ref.targetId == null) return false;
        MdProduct product = products.selectById(ref.targetId);
        return product != null && Boolean.TRUE.equals(product.getStatus());
    }

    private boolean warehouseActive(EntityRef<WarehouseInput> ref) {
        if (ref == null) return false;
        if (ref.input != null) return Boolean.TRUE.equals(ref.input.status());
        if (ref.targetId == null) return false;
        WhWarehouse warehouse = warehouses.selectById(ref.targetId);
        return warehouse != null && Boolean.TRUE.equals(warehouse.getStatus());
    }

    private EntityRef<WarehouseInput> findWarehouseRef(Plan plan, String code, String name) {
        return plan.warehouseIndex.find(code, name);
    }

    private void applyDepartments(Plan plan) {
        Set<RowState> visiting = Collections.newSetFromMap(new IdentityHashMap<>());
        for (EntityRef<DepartmentInput> ref : plan.departmentList) {
            applyDepartment(plan, ref, visiting);
        }
    }

    private void applyDepartment(Plan plan, EntityRef<DepartmentInput> ref, Set<RowState> visiting) {
        if (!"PENDING_CREATE".equals(ref.state.resultStatus)) return;
        if (!visiting.add(ref.state)) {
            fail(ref.state, "CONFLICT", "部门上级关系存在循环");
            return;
        }
        DepartmentInput input = ref.input;
        EntityRef<DepartmentInput> parent = departmentRef(plan, input.parentCode(), input.parentName());
        if (parent != null && parent.state != null && "PENDING_CREATE".equals(parent.state.resultStatus)) {
            applyDepartment(plan, parent, visiting);
        }
        if (parent != null && !usableRefAfter(parent)) {
            fail(ref.state, "DEPENDENCY_BLOCKED", "上级部门创建失败");
            visiting.remove(ref.state);
            return;
        }
        Long leaderId = findLeader(input.leaderUsername(), ref.state);
        DepartmentRequest request = new DepartmentRequest();
        request.setDepartmentCode(input.code());
        request.setDepartmentName(input.name());
        request.setParentId(parent == null ? null : parent.targetId);
        request.setLeaderId(leaderId);
        request.setSortOrder(input.sortOrder());
        request.setStatus(input.status());
        createWithSavepoint(ref, () -> departmentService.create(request).getId(), "DEPARTMENT");
        visiting.remove(ref.state);
    }

    private void applyCategories(Plan plan) {
        Set<RowState> visiting = Collections.newSetFromMap(new IdentityHashMap<>());
        for (EntityRef<CategoryInput> ref : plan.categoryList) applyCategory(plan, ref, visiting);
    }

    private void applyCategory(Plan plan, EntityRef<CategoryInput> ref, Set<RowState> visiting) {
        if (!"PENDING_CREATE".equals(ref.state.resultStatus)) return;
        if (!visiting.add(ref.state)) {
            fail(ref.state, "CONFLICT", "分类上级关系存在循环");
            return;
        }
        CategoryInput input = ref.input;
        EntityRef<CategoryInput> parent = categoryRef(plan, input.parentCode(), input.parentName());
        if (parent != null && parent.state != null && "PENDING_CREATE".equals(parent.state.resultStatus)) {
            applyCategory(plan, parent, visiting);
        }
        if (parent != null && !usableRefAfter(parent)) {
            fail(ref.state, "DEPENDENCY_BLOCKED", "上级分类创建失败");
            visiting.remove(ref.state);
            return;
        }
        CategoryRequest request = new CategoryRequest();
        request.setCategoryCode(input.code());
        request.setCategoryName(input.name());
        request.setParentId(parent == null ? null : parent.targetId);
        request.setSortOrder(input.sortOrder());
        request.setStatus(input.status());
        createWithSavepoint(ref, () -> categoryService.create(request).getId(), "CATEGORY");
        visiting.remove(ref.state);
    }

    private void applyBrands(Plan plan) {
        for (EntityRef<BrandInput> ref : plan.brandList) {
            if (!"PENDING_CREATE".equals(ref.state.resultStatus)) continue;
            BrandInput input = ref.input;
            BrandRequest request = new BrandRequest();
            request.setBrandCode(input.code());
            request.setBrandName(input.name());
            request.setRemark(input.remark());
            request.setStatus(input.status());
            createWithSavepoint(ref, () -> brandService.create(request).getId(), "BRAND");
        }
    }

    private void applyUnits(Plan plan) {
        for (EntityRef<UnitInput> ref : plan.unitList) {
            if (!"PENDING_CREATE".equals(ref.state.resultStatus)) continue;
            UnitInput input = ref.input;
            UnitRequest request = new UnitRequest();
            request.setUnitCode(input.code());
            request.setUnitName(input.name());
            request.setPrecisionScale(input.precision());
            request.setStatus(input.status());
            createWithSavepoint(ref, () -> unitService.create(request).getId(), "UNIT");
        }
    }

    private void applyWarehouses(Plan plan) {
        for (EntityRef<WarehouseInput> ref : plan.warehouseList) {
            if (!"PENDING_CREATE".equals(ref.state.resultStatus)) continue;
            WarehouseInput input = ref.input;
            EntityRef<DepartmentInput> department = departmentRef(plan, input.departmentCode(), input.departmentName());
            if (department != null && !usableRefAfter(department)) {
                fail(ref.state, "DEPENDENCY_BLOCKED", "仓库所属部门创建失败");
                continue;
            }
            WarehouseRequest request = new WarehouseRequest();
            request.setWarehouseCode(input.code());
            request.setWarehouseName(input.name());
            request.setDepartmentId(department == null ? null : department.targetId);
            request.setRemark(input.remark());
            request.setStatus(input.status());
            createWithSavepoint(ref, () -> warehouseService.create(request).getId(), "WAREHOUSE");
        }
    }

    private void applyProducts(Plan plan) {
        for (EntityRef<ProductInput> ref : plan.productList) {
            if (!"PENDING_CREATE".equals(ref.state.resultStatus)) continue;
            ProductInput input = ref.input;
            if ((ref.category != null && !usableRefAfter(ref.category))
                    || (ref.brand != null && !usableRefAfter(ref.brand))
                    || (ref.unit != null && !usableRefAfter(ref.unit))) {
                fail(ref.state, "DEPENDENCY_BLOCKED", "物资依赖的主数据创建失败");
                continue;
            }
            ProductRequest request = new ProductRequest();
            request.setProductCode(input.code());
            request.setProductName(input.name());
            request.setCategoryId(ref.category == null ? null : ref.category.targetId);
            request.setBrandId(ref.brand == null ? null : ref.brand.targetId);
            request.setUnitId(ref.unit == null ? null : ref.unit.targetId);
            request.setModel(input.model());
            request.setSpecification(input.specification());
            request.setProductType(input.type());
            request.setTrackSn(input.trackSn());
            request.setTrackMac(input.trackMac());
            request.setIsFixedAsset(input.fixedAsset());
            request.setEnableQrcode(input.qrcode());
            request.setSafetyStock(input.safetyStock());
            request.setMinStock(input.minStock());
            request.setMaxStock(input.maxStock());
            request.setRemark(input.remark());
            request.setStatus(input.status());
            createWithSavepoint(ref, () -> productService.create(request).getId(), "PRODUCT");
        }
    }

    private void applyDevices(Plan plan, BusinessImportBatch batch) {
        List<EntityRef<DeviceInput>> independent = new ArrayList<>();
        Map<String, List<EntityRef<DeviceInput>>> inventoryGroups = new LinkedHashMap<>();
        for (EntityRef<DeviceInput> ref : plan.deviceList) {
            if (!"PENDING_CREATE".equals(ref.state.resultStatus)) continue;
            DeviceInput input = ref.input;
            if ("IN_STOCK".equals(input.status()) && ref.warehouse != null) {
                String key = ref.warehouse.targetId + "|" + (ref.product == null ? "null" : ref.product.targetId);
                inventoryGroups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(ref);
            } else {
                independent.add(ref);
            }
        }
        for (EntityRef<DeviceInput> ref : independent) {
            if ((ref.product != null && !usableRefAfter(ref.product))
                    || (ref.warehouse != null && !usableRefAfter(ref.warehouse))) {
                fail(ref.state, "DEPENDENCY_BLOCKED", "设备依赖的主数据创建失败");
                continue;
            }
            createWithSavepoint(ref,
                    () -> deviceService.createFromBusinessSnapshot(
                            toSnapshotDevice(ref.input, ref.product, ref.warehouse),
                            batch.getBatchNo(), ref.state.source.excelRow(), true).getId(), "DEVICE");
        }

        int groupNo = 0;
        for (List<EntityRef<DeviceInput>> sourceGroup : inventoryGroups.values()) {
            if ((sourceGroup.get(0).product == null || !usableRefAfter(sourceGroup.get(0).product))
                    || (sourceGroup.get(0).warehouse == null || !usableRefAfter(sourceGroup.get(0).warehouse))) {
                sourceGroup.forEach(ref -> fail(ref.state, "DEPENDENCY_BLOCKED", "设备库存依赖的主数据创建失败"));
                continue;
            }
            for (int start = 0; start < sourceGroup.size(); start += 1000) {
                List<EntityRef<DeviceInput>> chunk = sourceGroup.subList(start, Math.min(start + 1000, sourceGroup.size()));
                TransactionStatus tx = currentTransactionStatusOrNull();
                Object savepoint = tx == null ? null : tx.createSavepoint();
                List<Long> deviceIds = new ArrayList<>();
                try {
                    for (EntityRef<DeviceInput> ref : chunk) {
                        var created = deviceService.createFromBusinessSnapshot(
                                toSnapshotDevice(ref.input, ref.product, ref.warehouse),
                                batch.getBatchNo(), ref.state.source.excelRow(), true);
                        ref.targetId = created.getId();
                        deviceIds.add(created.getId());
                    }
                    OpeningBalanceRequest request = new OpeningBalanceRequest();
                    request.setClientRequestId(orderRequestId(batch, "D" + (++groupNo)));
                    request.setWarehouseId(sourceGroup.get(0).warehouse.targetId);
                    request.setRemark("完整业务快照导入 " + batch.getBatchNo());
                    OpeningBalanceItemRequest item = new OpeningBalanceItemRequest();
                    item.setProductId(sourceGroup.get(0).product.targetId);
                    item.setQuantity(BigDecimal.valueOf(deviceIds.size()));
                    item.setDeviceIds(deviceIds);
                    request.setItems(List.of(item));
                    var opening = openingService.create(request);
                    openingService.complete(opening.getId());
                    chunk.forEach(ref -> pass(ref.state, "CREATED", ref.targetId, "已新建设备并建立库存"));
                    releaseSavepoint(tx, savepoint);
                } catch (BusinessException | DataIntegrityViolationException ex) {
                    rollbackSavepoint(tx, savepoint);
                    String status = ex instanceof BusinessException business
                            && business.getStatus() == HttpStatus.FORBIDDEN ? "PERMISSION_DENIED" : "CONFLICT";
                    chunk.forEach(ref -> {
                        ref.state.targetId = null;
                        fail(ref.state, status, "设备及库存分组写入失败，整组已回滚：" + ex.getMessage());
                    });
                }
            }
        }
    }

    private void applyStocks(Plan plan, BusinessImportBatch batch) {
        Map<String, List<EntityRef<StockInput>>> groups = new LinkedHashMap<>();
        for (EntityRef<StockInput> ref : plan.stockList) {
            if (!"PENDING_CREATE".equals(ref.state.resultStatus)) continue;
            if (ref.warehouse == null || !usableRefAfter(ref.warehouse)
                    || ref.product == null || !usableRefAfter(ref.product)) {
                fail(ref.state, "DEPENDENCY_BLOCKED", "库存依赖的主数据创建失败");
                continue;
            }
            groups.computeIfAbsent(String.valueOf(ref.warehouse.targetId), ignored -> new ArrayList<>()).add(ref);
        }
        int groupNo = 0;
        for (List<EntityRef<StockInput>> rows : groups.values()) {
            for (int start = 0; start < rows.size(); start += 100) {
                List<EntityRef<StockInput>> chunk = rows.subList(start, Math.min(start + 100, rows.size()));
                TransactionStatus tx = currentTransactionStatusOrNull();
                Object savepoint = tx == null ? null : tx.createSavepoint();
                try {
                    OpeningBalanceRequest request = new OpeningBalanceRequest();
                    request.setClientRequestId(orderRequestId(batch, "S" + (++groupNo)));
                    request.setWarehouseId(chunk.get(0).warehouse.targetId);
                    request.setRemark("完整业务快照导入 " + batch.getBatchNo());
                    request.setItems(chunk.stream().map(ref -> {
                        OpeningBalanceItemRequest item = new OpeningBalanceItemRequest();
                        item.setProductId(ref.product.targetId);
                        item.setQuantity(ref.input.quantity());
                        item.setDeviceIds(List.of());
                        return item;
                    }).toList());
                    var opening = openingService.create(request);
                    openingService.complete(opening.getId());
                    chunk.forEach(ref -> pass(ref.state, "CREATED", opening.getId(), "已建立期初库存"));
                    releaseSavepoint(tx, savepoint);
                } catch (BusinessException | DataIntegrityViolationException ex) {
                    rollbackSavepoint(tx, savepoint);
                    String status = ex instanceof BusinessException business
                            && business.getStatus() == HttpStatus.FORBIDDEN ? "PERMISSION_DENIED" : "CONFLICT";
                    chunk.forEach(ref -> fail(ref.state, status, "库存分组写入失败，整组已回滚：" + ex.getMessage()));
                }
            }
        }
    }

    private SysDepartment findDepartment(String code, String name) {
        if (code != null) {
            SysDepartment byCode = departments.selectByCode(code);
            if (byCode != null) return byCode;
        }
        List<SysDepartment> byName = departments.selectByName(name);
        return byName.size() == 1 ? byName.get(0) : null;
    }

    private MdCategory findCategory(String code, String name) {
        if (code != null) {
            MdCategory byCode = categories.selectByCode(code);
            if (byCode != null) return byCode;
        }
        List<MdCategory> byName = categories.selectByName(name);
        return byName.size() == 1 ? byName.get(0) : null;
    }

    private WhWarehouse findWarehouse(String code, String name) {
        if (code != null) {
            WhWarehouse byCode = warehouses.selectByCode(code, null);
            if (byCode != null) return byCode;
        }
        return warehouses.selectByName(name, null);
    }

    private MdBrand findBrand(String code, String name) {
        if (code != null) {
            MdBrand byCode = brands.selectByCode(code);
            if (byCode != null) return byCode;
        }
        List<MdBrand> byName = brands.selectByName(name);
        return byName.size() == 1 ? byName.get(0) : null;
    }

    private MdUnit findUnit(String code, String name) {
        if (code != null) {
            MdUnit byCode = units.selectByCode(code);
            if (byCode != null) return byCode;
        }
        List<MdUnit> byName = units.selectByName(name);
        return byName.size() == 1 ? byName.get(0) : null;
    }

    private MdProduct findProduct(String code, String name) {
        if (code != null) {
            MdProduct byCode = products.selectByCodeExact(code);
            if (byCode != null) return byCode;
        }
        List<MdProduct> byName = products.selectByNameExact(name);
        return byName.size() == 1 ? byName.get(0) : null;
    }

    private Long findLeader(String username, RowState state) {
        if (username == null) return null;
        SysUser user = users.selectByUsername(username);
        if (user == null || !Boolean.TRUE.equals(user.getStatus())) {
            fail(state, "DEPENDENCY_BLOCKED", "负责人用户名不存在或用户已停用");
            return null;
        }
        return user.getId();
    }

    private AssetDevice devicesByCode(String code) {
        return devices.selectByCodes(List.of(code)).stream()
                .filter(device -> Objects.equals(code, device.getDeviceCode())).findFirst().orElse(null);
    }

    private AssetDevice toSnapshotDevice(DeviceInput input, EntityRef<ProductInput> product,
                                         EntityRef<WarehouseInput> warehouse) {
        AssetDevice device = new AssetDevice();
        device.setDeviceCode(input.deviceCode());
        device.setProductId(product == null ? null : product.targetId);
        device.setStatus(input.status());
        device.setSerialNumber(input.serialNumber());
        device.setMacAddress(normalizeMac(input.macAddress()));
        device.setAssetNo(input.assetNo());
        device.setSourceProductName(input.productName());
        device.setSourceDepartmentName(input.sourceDepartmentName());
        device.setSourceUserName(input.sourceUserName());
        device.setSourceCustodianName(input.sourceCustodianName());
        device.setReportedManagerName(input.reportedManagerName());
        device.setReportedLocationName(input.reportedLocationName());
        device.setPurchaseAt(input.purchaseAt());
        device.setInboundAt(input.inboundAt());
        device.setFirstUseAt(input.firstUseAt());
        device.setWarrantyStartAt(input.warrantyStartAt());
        device.setWarrantyEndAt(input.warrantyEndAt());
        device.setRemark(input.remark());
        device.setNotes(input.notes());
        device.setWarehouseId(warehouse == null ? null : warehouse.targetId);
        return device;
    }

    private boolean sameProduct(MdProduct existing, ProductInput input, Long categoryId, Long brandId, Long unitId) {
        if (categoryId != null && !Objects.equals(existing.getCategoryId(), categoryId)) return false;
        if (brandId != null && !Objects.equals(existing.getBrandId(), brandId)) return false;
        if (unitId != null && !Objects.equals(existing.getUnitId(), unitId)) return false;
        return Objects.equals(existing.getProductName(), input.name())
                && Objects.equals(existing.getModel(), input.model())
                && Objects.equals(existing.getSpecification(), input.specification())
                && Objects.equals(existing.getProductType(), input.type())
                && Objects.equals(existing.getTrackSn(), input.trackSn())
                && Objects.equals(existing.getTrackMac(), input.trackMac())
                && Objects.equals(existing.getIsFixedAsset(), input.fixedAsset())
                && Objects.equals(existing.getEnableQrcode(), input.qrcode())
                && decimalEquals(existing.getSafetyStock(), input.safetyStock())
                && decimalEquals(existing.getMinStock(), input.minStock())
                && decimalEquals(existing.getMaxStock(), input.maxStock())
                && Objects.equals(existing.getRemark(), input.remark())
                && Objects.equals(existing.getStatus(), input.status());
    }

    private boolean sameDevice(AssetDevice existing, AssetDevice candidate) {
        return Objects.equals(existing.getProductId(), candidate.getProductId())
                && Objects.equals(existing.getStatus(), candidate.getStatus())
                && Objects.equals(existing.getWarehouseId(), candidate.getWarehouseId())
                && Objects.equals(existing.getSerialNumber(), candidate.getSerialNumber())
                && Objects.equals(existing.getMacAddress(), candidate.getMacAddress())
                && Objects.equals(existing.getAssetNo(), candidate.getAssetNo())
                && Objects.equals(existing.getSourceDepartmentName(), candidate.getSourceDepartmentName())
                && Objects.equals(existing.getSourceUserName(), candidate.getSourceUserName())
                && Objects.equals(existing.getSourceCustodianName(), candidate.getSourceCustodianName())
                && Objects.equals(existing.getReportedManagerName(), candidate.getReportedManagerName())
                && Objects.equals(existing.getReportedLocationName(), candidate.getReportedLocationName())
                && Objects.equals(existing.getPurchaseAt(), candidate.getPurchaseAt())
                && Objects.equals(existing.getInboundAt(), candidate.getInboundAt())
                && Objects.equals(existing.getFirstUseAt(), candidate.getFirstUseAt())
                && Objects.equals(existing.getWarrantyStartAt(), candidate.getWarrantyStartAt())
                && Objects.equals(existing.getWarrantyEndAt(), candidate.getWarrantyEndAt())
                && Objects.equals(existing.getRemark(), candidate.getRemark())
                && Objects.equals(existing.getNotes(), candidate.getNotes());
    }

    private boolean decimalEquals(BigDecimal left, BigDecimal right) {
        return (left == null ? BigDecimal.ZERO : left).compareTo(right == null ? BigDecimal.ZERO : right) == 0;
    }

    private void ensureSourceDepartmentScope(RowState state, String sourceDepartmentName) {
        var current = CurrentUserContext.require();
        if ("ALL".equals(current.getDataScope())) return;
        if (sourceDepartmentName == null) {
            fail(state, "PERMISSION_DENIED", "来源部门为空，当前数据范围不能导入该设备");
            return;
        }
        List<Long> allowed = scope.departmentIds();
        boolean visible = allowed != null && departments.selectByName(sourceDepartmentName).stream()
                .anyMatch(department -> allowed.contains(department.getId()));
        if (!visible) fail(state, "PERMISSION_DENIED", "来源部门不在当前数据范围内");
    }

    private void requirePermission(RowState state, String permission) {
        var current = CurrentUserContext.require();
        if (!current.getRoles().contains("SYSTEM_ADMIN") && !current.getPermissions().contains(permission)) {
            fail(state, "PERMISSION_DENIED", "缺少权限：" + permission);
        }
    }

    private BusinessImportBatch buildBatch(Plan plan, LocalDate snapshotDate, String requestKey) {
        BusinessImportBatch batch = new BusinessImportBatch();
        batch.setBatchNo("BIZ-" + UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT));
        batch.setRequestKey(requestKey);
        batch.setSourceSha256(plan.workbook.sha256());
        batch.setTemplateVersion(TEMPLATE_VERSION);
        batch.setSnapshotDate(snapshotDate);
        batch.setOperatorUserId(CurrentUserContext.require().getUserId());
        batch.setStatus("RUNNING");
        batch.setTotalRows(plan.rows.size());
        recalculateCounts(batch, plan.rows);
        batch.setCompletedRows(0);
        return batch;
    }

    private void recalculateCounts(BusinessImportBatch batch, List<RowState> rows) {
        batch.setTotalRows(rows.size());
        batch.setCreateRows(count(rows, Set.of("PENDING_CREATE", "CREATED")));
        batch.setSkipRows(count(rows, Set.of("SKIP")));
        batch.setConflictRows(count(rows, Set.of("CONFLICT")));
        batch.setPermissionDeniedRows(count(rows, Set.of("PERMISSION_DENIED")));
        batch.setDependencyBlockedRows(count(rows, Set.of("DEPENDENCY_BLOCKED")));
        batch.setFailedRows(count(rows, Set.of("FAILED")));
        batch.setProblemRows(batch.getConflictRows() + batch.getPermissionDeniedRows()
                + batch.getDependencyBlockedRows() + batch.getFailedRows());
    }

    private int count(List<RowState> rows, Set<String> statuses) {
        return (int) rows.stream().filter(row -> statuses.contains(row.resultStatus)).count();
    }

    private void insertAuditRow(Long batchId, RowState row) {
        BusinessImportRow audit = new BusinessImportRow();
        audit.setBatchId(batchId);
        audit.setSheetName(row.source.sheetName());
        audit.setExcelRow(row.source.excelRow());
        audit.setBusinessType(row.source.businessType());
        audit.setBusinessKey(row.businessKey());
        audit.setObjectName(row.objectName());
        try {
            audit.setSourceDataJson(objectMapper.writeValueAsString(row.source.values()));
        } catch (Exception ex) {
            throw new IllegalStateException("无法保存导入源数据", ex);
        }
        audit.setResultStatus(row.resultStatus);
        audit.setMessage(row.message);
        audit.setTargetType(row.targetType);
        audit.setTargetId(row.targetId);
        imports.insertRow(audit);
    }

    private BusinessImportView toView(Plan plan, LocalDate snapshotDate, int limit) {
        BusinessImportView view = new BusinessImportView();
        view.setFileSha256(plan.workbook.sha256());
        view.setTemplateVersion(TEMPLATE_VERSION);
        view.setSnapshotDate(snapshotDate);
        view.setTotalRows(plan.rows.size());
        view.setCreateRows(count(plan.rows, Set.of("PENDING_CREATE")));
        view.setSkipRows(count(plan.rows, Set.of("SKIP")));
        view.setConflictRows(count(plan.rows, Set.of("CONFLICT")));
        view.setPermissionDeniedRows(count(plan.rows, Set.of("PERMISSION_DENIED")));
        view.setDependencyBlockedRows(count(plan.rows, Set.of("DEPENDENCY_BLOCKED")));
        view.setFailedRows(count(plan.rows, Set.of("FAILED")));
        view.setProblemRows(view.getConflictRows() + view.getPermissionDeniedRows()
                + view.getDependencyBlockedRows() + view.getFailedRows());
        view.setImportable(view.getCreateRows() > 0);
        fillRows(view, plan.rows, limit);
        fillSheets(view, plan.rows);
        return view;
    }

    private BusinessImportView hydrateView(BusinessImportView view, BusinessImportBatch batch, int limit) {
        view.setBatchId(batch.getId());
        view.setBatchNo(batch.getBatchNo());
        view.setRequestKey(batch.getRequestKey());
        view.setStatus(batch.getStatus());
        view.setFileSha256(batch.getSourceSha256());
        view.setTemplateVersion(batch.getTemplateVersion());
        view.setSnapshotDate(batch.getSnapshotDate());
        view.setOperatorUserId(batch.getOperatorUserId());
        view.setStartedAt(batch.getStartedAt());
        view.setCompletedAt(batch.getCompletedAt());
        view.setTotalRows(batch.getTotalRows());
        view.setCreateRows(batch.getCreateRows());
        view.setSkipRows(batch.getSkipRows());
        view.setConflictRows(batch.getConflictRows());
        view.setPermissionDeniedRows(batch.getPermissionDeniedRows());
        view.setDependencyBlockedRows(batch.getDependencyBlockedRows());
        view.setFailedRows(batch.getFailedRows());
        view.setCompletedRows(batch.getCompletedRows());
        view.setProblemRows(batch.getConflictRows() + batch.getPermissionDeniedRows()
                + batch.getDependencyBlockedRows() + batch.getFailedRows());
        List<BusinessImportRow> rows = imports.selectRows(batch.getId(), limit);
        view.setRows(rows.stream().map(this::auditRowView).toList());
        view.setRowsTruncated(imports.countRows(batch.getId()) > rows.size());
        fillSheets(view);
        return view;
    }

    private void fillRows(BusinessImportView view, List<RowState> rows, int limit) {
        List<RowState> visible = new ArrayList<>(rows.stream()
                .filter(row -> !Set.of("SKIP", "PENDING_CREATE", "CREATED").contains(row.resultStatus))
                .toList());
        if (visible.size() < limit) {
            visible.addAll(rows.stream()
                    .filter(row -> Set.of("SKIP", "PENDING_CREATE", "CREATED").contains(row.resultStatus))
                    .limit(limit - visible.size()).toList());
        }
        if (visible.size() > limit) visible = new ArrayList<>(visible.subList(0, limit));
        view.setRows(visible.stream().map(this::rowView).toList());
        view.setRowsTruncated(rows.size() > visible.size());
    }

    private BusinessImportView.Row rowView(RowState row) {
        BusinessImportView.Row view = new BusinessImportView.Row();
        view.setSheetName(row.source.sheetName());
        view.setExcelRow(row.source.excelRow());
        view.setBusinessType(row.source.businessType());
        view.setBusinessKey(row.businessKey());
        view.setObjectName(row.objectName());
        view.setResultStatus(row.resultStatus);
        view.setMessage(row.message);
        view.setTargetType(row.targetType);
        view.setTargetId(row.targetId);
        return view;
    }

    private BusinessImportView.Row auditRowView(BusinessImportRow row) {
        BusinessImportView.Row view = new BusinessImportView.Row();
        view.setSheetName(row.getSheetName());
        view.setExcelRow(row.getExcelRow());
        view.setBusinessType(row.getBusinessType());
        view.setBusinessKey(row.getBusinessKey());
        view.setObjectName(row.getObjectName());
        view.setResultStatus(row.getResultStatus());
        view.setMessage(row.getMessage());
        view.setTargetType(row.getTargetType());
        view.setTargetId(row.getTargetId());
        return view;
    }

    private void fillSheets(BusinessImportView view) {
        Map<String, BusinessImportView.SheetSummary> summaries = new LinkedHashMap<>();
        for (BusinessImportView.Row row : view.getRows()) {
            var summary = summaries.computeIfAbsent(row.getSheetName(), ignored -> new BusinessImportView.SheetSummary());
            summary.setTotal(summary.getTotal() + 1);
            switch (row.getResultStatus()) {
                case "PENDING_CREATE", "CREATED" -> summary.setCreate(summary.getCreate() + 1);
                case "SKIP" -> summary.setSkip(summary.getSkip() + 1);
                case "CONFLICT" -> summary.setConflict(summary.getConflict() + 1);
                case "PERMISSION_DENIED" -> summary.setPermissionDenied(summary.getPermissionDenied() + 1);
                case "DEPENDENCY_BLOCKED" -> summary.setDependencyBlocked(summary.getDependencyBlocked() + 1);
                case "FAILED" -> summary.setFailed(summary.getFailed() + 1);
                default -> { }
            }
        }
        view.setSheets(summaries);
    }

    private void fillSheets(BusinessImportView view, List<RowState> rows) {
        Map<String, BusinessImportView.SheetSummary> summaries = new LinkedHashMap<>();
        for (RowState row : rows) {
            var summary = summaries.computeIfAbsent(row.source.sheetName(),
                    ignored -> new BusinessImportView.SheetSummary());
            summary.setTotal(summary.getTotal() + 1);
            switch (row.resultStatus) {
                case "PENDING_CREATE", "CREATED" -> summary.setCreate(summary.getCreate() + 1);
                case "SKIP" -> summary.setSkip(summary.getSkip() + 1);
                case "CONFLICT" -> summary.setConflict(summary.getConflict() + 1);
                case "PERMISSION_DENIED" -> summary.setPermissionDenied(summary.getPermissionDenied() + 1);
                case "DEPENDENCY_BLOCKED" -> summary.setDependencyBlocked(summary.getDependencyBlocked() + 1);
                case "FAILED" -> summary.setFailed(summary.getFailed() + 1);
                default -> { }
            }
        }
        view.setSheets(summaries);
    }

    private void createWithSavepoint(EntityRef<?> ref, java.util.function.Supplier<Long> action, String targetType) {
        RowState state = ref.state;
        TransactionStatus tx = currentTransactionStatusOrNull();
        Object savepoint = tx == null ? null : tx.createSavepoint();
        try {
            Long id = action.get();
            ref.targetId = id;
            state.targetId = id;
            pass(state, "CREATED", id, "已新建");
            state.targetType = targetType;
            releaseSavepoint(tx, savepoint);
        } catch (BusinessException ex) {
            rollbackSavepoint(tx, savepoint);
            String status = ex.getStatus() == HttpStatus.FORBIDDEN ? "PERMISSION_DENIED"
                    : ex.getStatus() == HttpStatus.CONFLICT ? "CONFLICT"
                    : ex.getStatus() == HttpStatus.BAD_REQUEST ? "FAILED" : "FAILED";
            fail(state, status, ex.getMessage());
        } catch (DataIntegrityViolationException ex) {
            rollbackSavepoint(tx, savepoint);
            fail(state, "CONFLICT", "数据库唯一键或完整性约束冲突，未写入该行");
        }
    }

    private TransactionStatus currentTransactionStatusOrNull() {
        try {
            return TransactionAspectSupport.currentTransactionStatus();
        } catch (NoTransactionException ex) {
            return null;
        }
    }

    private void releaseSavepoint(TransactionStatus tx, Object savepoint) {
        if (tx != null && savepoint != null) tx.releaseSavepoint(savepoint);
    }

    private void rollbackSavepoint(TransactionStatus tx, Object savepoint) {
        if (tx != null && savepoint != null) tx.rollbackToSavepoint(savepoint);
    }

    private String orderRequestId(BusinessImportBatch batch, String suffix) {
        return "BIZ-" + batch.getRequestKey().replace("-", "").toUpperCase(Locale.ROOT) + "-" + suffix;
    }

    private void ensureBatchAccess(BusinessImportView view) {
        var current = CurrentUserContext.require();
        if (!"ALL".equals(current.getDataScope()) && !current.getUserId().equals(view.getOperatorUserId())) {
            throw BusinessException.forbidden("只能查看自己创建的导入批次");
        }
    }

    private void validateSnapshotDate(LocalDate snapshotDate) {
        if (snapshotDate == null || snapshotDate.isAfter(BusinessTime.today())) {
            throw BusinessException.badRequest("请提供不晚于今天的快照日期");
        }
    }

    private void validateRequestKey(String requestKey) {
        if (requestKey == null || !requestKey.matches("(?i)[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")) {
            throw BusinessException.badRequest("导入请求编号必须是UUID");
        }
    }

    private String requiredText(RowState state, String header, int maxLength) {
        String value = optionalText(state, header, maxLength);
        if (value == null) fail(state, "FAILED", "“" + header + "”不能为空");
        return value;
    }

    private String optionalText(RowState state, String header, int maxLength) {
        String value = trim(state.source.value(header));
        if (value != null && value.length() > maxLength) {
            fail(state, "FAILED", "“" + header + "”不能超过" + maxLength + "个字符");
            return null;
        }
        return value;
    }

    private String sourceText(RowState state, String header, int maxLength) {
        String value = state.source.value(header);
        if (value == null || value.isEmpty()) return null;
        if (value.length() > maxLength) {
            fail(state, "FAILED", "“" + header + "”不能超过" + maxLength + "个字符");
            return null;
        }
        return value;
    }

    private String optionalCode(RowState state, String header) {
        String value = trim(state.source.value(header));
        if (value == null) return null;
        if (!value.equals(state.source.value(header))) {
            fail(state, "FAILED", "“" + header + "”不能包含首尾空格");
            return null;
        }
        if (value.length() > 64) {
            fail(state, "FAILED", "“" + header + "”不能超过64个字符");
            return null;
        }
        return value;
    }

    private String exactCode(RowState state, String header, int maxLength) {
        String value = state.source.value(header);
        if (value == null || value.isEmpty()) fail(state, "FAILED", "“" + header + "”不能为空");
        if (value != null && value.length() > maxLength) {
            fail(state, "FAILED", "“" + header + "”不能超过" + maxLength + "个字符");
            return null;
        }
        if (value != null && value.chars().anyMatch(Character::isISOControl)) {
            fail(state, "FAILED", "“" + header + "”不能包含换行或控制字符");
            return null;
        }
        return value;
    }

    private Integer integerValue(RowState state, String header, Integer defaultValue) {
        String value = trim(state.source.value(header));
        if (value == null) return defaultValue;
        try {
            int parsed = Integer.parseInt(value);
            if (parsed < 0) {
                fail(state, "FAILED", "“" + header + "”不能小于0");
                return defaultValue;
            }
            return parsed;
        } catch (NumberFormatException ex) {
            fail(state, "FAILED", "“" + header + "”必须是整数");
            return defaultValue;
        }
    }

    private BigDecimal decimalValue(RowState state, String header, BigDecimal defaultValue) {
        String value = trim(state.source.value(header));
        if (value == null) return defaultValue;
        try {
            return new BigDecimal(value);
        } catch (NumberFormatException ex) {
            fail(state, "FAILED", "“" + header + "”必须是数字");
            return defaultValue;
        }
    }

    private Boolean booleanValue(RowState state, String header) {
        String value = trim(state.source.value(header));
        if (value == null || value.equalsIgnoreCase("否") || value.equalsIgnoreCase("FALSE")
                || value.equals("0")) return false;
        if (value.equalsIgnoreCase("是") || value.equalsIgnoreCase("TRUE") || value.equals("1")) return true;
        fail(state, "FAILED", "“" + header + "”只能填写是或否");
        return false;
    }

    private Boolean statusValue(RowState state, String header) {
        String value = trim(state.source.value(header));
        if (value == null || value.equals("启用")) return true;
        if (value.equals("停用")) return false;
        fail(state, "FAILED", "“" + header + "”只能填写启用或停用");
        return true;
    }

    private String deviceStatusValue(RowState state, String header) {
        String value = trim(state.source.value(header));
        String mapped = DEVICE_STATUSES.get(value);
        if (mapped == null && INTERNAL_DEVICE_STATUSES.contains(value)) mapped = value;
        if (mapped == null) fail(state, "FAILED", "设备状态不在允许范围内");
        return mapped;
    }

    private LocalDateTime dateTimeValue(RowState state, String header) {
        String value = trim(state.source.value(header));
        if (value == null) return null;
        for (DateTimeFormatter formatter : List.of(
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))) {
            try {
                return LocalDateTime.parse(value, formatter);
            } catch (DateTimeParseException ignored) {
            }
        }
        try {
            return LocalDate.parse(value, DateTimeFormatter.ofPattern("yyyy-MM-dd")).atStartOfDay();
        } catch (DateTimeParseException ignored) {
        }
        fail(state, "FAILED", "“" + header + "”日期格式不正确，请使用 yyyy-MM-dd");
        return null;
    }

    private boolean unresolved(RowState state) {
        return state.resultStatus == null;
    }

    private boolean usable(RowState state) {
        return state != null && state.resultStatus != null
                && Set.of("PENDING_CREATE", "SKIP", "CREATED").contains(state.resultStatus);
    }

    private boolean invalid(RowState state) {
        return state != null && state.resultStatus != null
                && Set.of("CONFLICT", "FAILED", "PERMISSION_DENIED", "DEPENDENCY_BLOCKED")
                .contains(state.resultStatus);
    }

    private boolean usableAfter(RowState state) {
        return state != null && state.resultStatus != null
                && Set.of("SKIP", "CREATED").contains(state.resultStatus);
    }

    private boolean usableRef(EntityRef<?> ref) {
        return ref != null && (ref.state == null ? ref.targetId != null : usable(ref.state));
    }

    private boolean usableRefAfter(EntityRef<?> ref) {
        return ref != null && (ref.state == null ? ref.targetId != null : usableAfter(ref.state));
    }

    private boolean hasIdentifier(String code, String name) {
        return code != null || name != null;
    }

    private void pending(RowState state, Long targetId, String message) {
        if (state.resultStatus != null && !"PENDING_CREATE".equals(state.resultStatus)) return;
        state.resultStatus = "PENDING_CREATE";
        state.targetId = targetId;
        state.message = message;
    }

    private void pass(RowState state, String status, Long targetId, String message) {
        if (state.resultStatus != null && Set.of("CONFLICT", "FAILED", "PERMISSION_DENIED", "DEPENDENCY_BLOCKED")
                .contains(state.resultStatus)) return;
        state.resultStatus = status;
        state.targetId = targetId;
        state.message = message;
    }

    private void fail(RowState state, String status, String message) {
        if (state.resultStatus == null || !Set.of("CONFLICT", "FAILED", "PERMISSION_DENIED", "DEPENDENCY_BLOCKED")
                .contains(state.resultStatus)) {
            state.resultStatus = status;
            state.message = message;
        } else if (message != null && !Objects.equals(state.message, message)) {
            state.message = state.message == null ? message : state.message + "；" + message;
        }
    }

    private String normalizeMac(String value) {
        String normalized = trim(value);
        if (normalized == null) return null;
        if (!normalized.matches("(?i)([0-9a-f]{2}[:\\-]){5}[0-9a-f]{2}|([0-9a-f]{2}[.]){2}[0-9a-f]{4}|[0-9a-f]{12}")
                && !normalized.matches("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}|([0-9a-f]{4}[.]){2}[0-9a-f]{4}")) {
            return normalized.toUpperCase(Locale.ROOT);
        }
        String hex = normalized.replace(":", "").replace("-", "").replace(".", "").toUpperCase(Locale.ROOT);
        return hex.replaceAll("(..)(?=.)", "$1:");
    }

    private String trim(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static final class Plan {
        final BusinessImportWorkbookService.ParsedWorkbook workbook;
        final List<RowState> rows = new ArrayList<>();
        final List<EntityRef<DepartmentInput>> departmentList = new ArrayList<>();
        final List<EntityRef<WarehouseInput>> warehouseList = new ArrayList<>();
        final List<EntityRef<CategoryInput>> categoryList = new ArrayList<>();
        final List<EntityRef<BrandInput>> brandList = new ArrayList<>();
        final List<EntityRef<UnitInput>> unitList = new ArrayList<>();
        final List<EntityRef<ProductInput>> productList = new ArrayList<>();
        final List<EntityRef<DeviceInput>> deviceList = new ArrayList<>();
        final List<EntityRef<StockInput>> stockList = new ArrayList<>();
        final MasterIndex<DepartmentInput> departmentIndex = new MasterIndex<>();
        final MasterIndex<WarehouseInput> warehouseIndex = new MasterIndex<>();
        final MasterIndex<CategoryInput> categoryIndex = new MasterIndex<>();
        final MasterIndex<BrandInput> brandIndex = new MasterIndex<>();
        final MasterIndex<UnitInput> unitIndex = new MasterIndex<>();
        final MasterIndex<ProductInput> productIndex = new MasterIndex<>();

        Plan(BusinessImportWorkbookService.ParsedWorkbook workbook) {
            this.workbook = workbook;
        }

        void reindex() {
            departmentList.forEach(departmentIndex::add);
            warehouseList.forEach(warehouseIndex::add);
            categoryList.forEach(categoryIndex::add);
            brandList.forEach(brandIndex::add);
            unitList.forEach(unitIndex::add);
            productList.forEach(productIndex::add);
        }
    }

    private static final class MasterIndex<T> {
        final Map<String, List<EntityRef<T>>> byCode = new HashMap<>();
        final Map<String, List<EntityRef<T>>> byName = new HashMap<>();

        void add(EntityRef<T> ref) {
            if (ref.code != null) byCode.computeIfAbsent(ref.code, ignored -> new ArrayList<>()).add(ref);
            if (ref.name != null) byName.computeIfAbsent(ref.name, ignored -> new ArrayList<>()).add(ref);
        }

        EntityRef<T> find(String code, String name) {
            if (code != null) {
                List<EntityRef<T>> refs = byCode.get(code);
                if (refs != null) return refs.size() == 1 ? refs.get(0) : null;
            }
            if (name != null) {
                List<EntityRef<T>> refs = byName.get(name);
                if (refs != null) return refs.size() == 1 ? refs.get(0) : null;
            }
            return null;
        }
    }

    private static final class RowState {
        final BusinessImportWorkbookService.ParsedRow source;
        Object input;
        String resultStatus;
        String message;
        String targetType;
        Long targetId;

        RowState(BusinessImportWorkbookService.ParsedRow source) {
            this.source = source;
            this.targetType = source.businessType();
        }

        String businessKey() {
            if (input instanceof DepartmentInput value) return value.code() != null ? value.code() : value.name();
            if (input instanceof WarehouseInput value) return value.code() != null ? value.code() : value.name();
            if (input instanceof CategoryInput value) return value.code() != null ? value.code() : value.name();
            if (input instanceof BrandInput value) return value.code() != null ? value.code() : value.name();
            if (input instanceof UnitInput value) return value.code() != null ? value.code() : value.name();
            if (input instanceof ProductInput value) return value.code() != null ? value.code() : value.name();
            if (input instanceof DeviceInput value) return value.deviceCode();
            if (input instanceof StockInput value) return value.productCode() != null ? value.productCode() : value.productName();
            return null;
        }

        String objectName() {
            if (input instanceof DepartmentInput value) return value.name();
            if (input instanceof WarehouseInput value) return value.name();
            if (input instanceof CategoryInput value) return value.name();
            if (input instanceof BrandInput value) return value.name();
            if (input instanceof UnitInput value) return value.name();
            if (input instanceof ProductInput value) return value.name();
            if (input instanceof DeviceInput value) return value.deviceCode();
            if (input instanceof StockInput value) return value.productName();
            return null;
        }
    }

    private static final class EntityRef<T> {
        final String type;
        final String code;
        final String name;
        final T input;
        final RowState state;
        Long targetId;
        EntityRef<CategoryInput> category;
        EntityRef<BrandInput> brand;
        EntityRef<UnitInput> unit;
        EntityRef<ProductInput> product;
        EntityRef<WarehouseInput> warehouse;

        EntityRef(String type, String code, String name, T input, RowState state) {
            this.type = type;
            this.code = code;
            this.name = name;
            this.input = input;
            this.state = state;
        }
    }

    private record DepartmentInput(String code, String name, String parentCode, String parentName,
                                   String leaderUsername, Integer sortOrder, Boolean status) { }
    private record WarehouseInput(String code, String name, String departmentCode, String departmentName,
                                  String remark, Boolean status) { }
    private record CategoryInput(String code, String name, String parentCode, String parentName,
                                 Integer sortOrder, Boolean status) { }
    private record BrandInput(String code, String name, String remark, Boolean status) { }
    private record UnitInput(String code, String name, Integer precision, Boolean status) { }
    private record ProductInput(String code, String name, String type, String categoryCode, String categoryName,
                                String brandCode, String brandName, String unitCode, String unitName,
                                String model, String specification, Boolean trackSn, Boolean trackMac,
                                Boolean fixedAsset, Boolean qrcode, BigDecimal safetyStock,
                                BigDecimal minStock, BigDecimal maxStock, String remark, Boolean status) {
        ProductInput withType(String value) {
            return new ProductInput(code, name, value, categoryCode, categoryName, brandCode, brandName,
                    unitCode, unitName, model, specification, trackSn, trackMac, fixedAsset, qrcode,
                    safetyStock, minStock, maxStock, remark, status);
        }
    }
    private record DeviceInput(String deviceCode, String productCode, String productName, String status,
                               String warehouseCode, String warehouseName, String serialNumber, String macAddress,
                               String assetNo, String sourceDepartmentName, String sourceUserName,
                               String sourceCustodianName, String reportedManagerName, String reportedLocationName,
                               LocalDateTime purchaseAt, LocalDateTime inboundAt, LocalDateTime firstUseAt,
                               LocalDateTime warrantyStartAt, LocalDateTime warrantyEndAt, String remark,
                               String notes) { }
    private record StockInput(String warehouseCode, String warehouseName, String productCode,
                              String productName, BigDecimal quantity) { }
}
