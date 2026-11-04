package com.haucheng.erp.service;

import com.haucheng.erp.dto.OpeningBalanceItemRequest;
import com.haucheng.erp.dto.OpeningBalanceRequest;
import com.haucheng.erp.entity.AssetDevice;
import com.haucheng.erp.entity.InvOpeningBalance;
import com.haucheng.erp.entity.MdProduct;
import com.haucheng.erp.entity.MdUnit;
import com.haucheng.erp.entity.WhWarehouse;
import com.haucheng.erp.exception.BusinessException;
import com.haucheng.erp.mapper.AssetDeviceMapper;
import com.haucheng.erp.mapper.OpeningBalanceMapper;
import com.haucheng.erp.mapper.ProductMapper;
import com.haucheng.erp.mapper.UnitMapper;
import com.haucheng.erp.mapper.WarehouseMapper;
import com.haucheng.erp.vo.InventoryStockImportPreviewView;
import com.haucheng.erp.vo.OpeningBalanceView;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DataValidation;
import org.apache.poi.ss.usermodel.DataValidationConstraint;
import org.apache.poi.ss.usermodel.DataValidationHelper;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
@RequiredArgsConstructor
public class InventoryStockImportService {
    private static final String DATA_SHEET = "库存数据";
    private static final List<String> HEADERS = List.of("仓库编码", "物资编码", "期初数量", "设备编号（多个用分号分隔）");
    private static final int MAX_FILE_BYTES = 20 * 1024 * 1024;
    private static final int MAX_ROWS = 5000;
    private static final int MAX_PRODUCTS = 100;
    private static final BigDecimal MAX_QUANTITY = new BigDecimal("99999999999999.9999");

    private final WarehouseMapper warehouses;
    private final ProductMapper products;
    private final UnitMapper units;
    private final AssetDeviceMapper devices;
    private final OpeningBalanceMapper openings;
    private final OpeningBalanceService openingService;
    private final InventoryScopeService scope;

    public byte[] createTemplate() {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            Sheet data = workbook.createSheet(DATA_SHEET);
            data.createFreezePane(0, 1);
            CellStyle headerStyle = workbook.createCellStyle();
            headerStyle.setFillForegroundColor(IndexedColors.DARK_TEAL.getIndex());
            headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            var font = workbook.createFont();
            font.setBold(true);
            font.setColor(IndexedColors.WHITE.getIndex());
            headerStyle.setFont(font);
            Row header = data.createRow(0);
            for (int i = 0; i < HEADERS.size(); i++) {
                Cell cell = header.createCell(i);
                cell.setCellValue(HEADERS.get(i));
                cell.setCellStyle(headerStyle);
            }
            data.setColumnWidth(0, 22 * 256);
            data.setColumnWidth(1, 24 * 256);
            data.setColumnWidth(2, 16 * 256);
            data.setColumnWidth(3, 42 * 256);
            CellStyle textStyle = workbook.createCellStyle();
            textStyle.setDataFormat(workbook.createDataFormat().getFormat("@"));
            for (int column : List.of(0, 1, 3)) data.setDefaultColumnStyle(column, textStyle);
            data.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(0, MAX_ROWS, 0, HEADERS.size() - 1));
            DataValidationHelper helper = data.getDataValidationHelper();
            DataValidationConstraint quantityConstraint = helper.createDecimalConstraint(
                    DataValidationConstraint.OperatorType.GREATER_THAN, "0", null);
            DataValidation quantityValidation = helper.createValidation(quantityConstraint,
                    new CellRangeAddressList(1, MAX_ROWS, 2, 2));
            quantityValidation.setShowErrorBox(true);
            quantityValidation.setErrorStyle(DataValidation.ErrorStyle.STOP);
            quantityValidation.createErrorBox("数量无效", "请输入大于0的数字。");
            data.addValidationData(quantityValidation);

            Sheet guide = workbook.createSheet("填写说明");
            guide.setColumnWidth(0, 34 * 256);
            guide.setColumnWidth(1, 100 * 256);
            String[][] instructions = {
                    {"项目", "填写要求"},
                    {"适用范围", "期初库存导入。每个文件只能包含一个仓库；多仓库请按仓库分别保存文件。"},
                    {"仓库编码", "必填。使用系统中已启用仓库的仓库编码，每行重复填写。"},
                    {"物资编码", "必填。使用系统中已启用物资的物资编码；请按文本格式填写，保持前导零。"},
                    {"期初数量", "必填。必须大于0，且不能超过该物资计量单位的小数精度。数量会加到库存余额，不会覆盖现有库存。"},
                    {"设备编号", "数量型物资留空。设备型物资填写已在系统建档、状态为在库且尚未归属仓库的设备编号；多个编号用英文分号分隔，数量必须与设备数相同。"},
                    {"导入限制", "每个文件最多100种物资。重复物资行、无效编码、重复设备编号或未登记设备都会阻止整份文件导入。"},
                    {"导入结果", "系统会创建并完成一张期初库存单，正常更新库存余额和库存流水。重复提交同一请求不会重复增加库存。"},
                    {"填写方式", "仅填写“库存数据”工作表第2行起的四列；不要改工作表名或表头，不要使用公式。"}
            };
            for (int i = 0; i < instructions.length; i++) {
                Row row = guide.createRow(i);
                row.createCell(0).setCellValue(instructions[i][0]);
                row.createCell(1).setCellValue(instructions[i][1]);
            }
            workbook.write(output);
            return output.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("库存导入模板生成失败", ex);
        }
    }

    public InventoryStockImportPreviewView preview(MultipartFile file) {
        return toView(analyze(file));
    }

    @Transactional
    public OpeningBalanceView importWorkbook(MultipartFile file, String clientRequestId, String expectedSha256) {
        if (clientRequestId == null || !clientRequestId.matches("(?i)[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")) {
            throw BusinessException.badRequest("导入请求编号必须是UUID");
        }
        byte[] bytes = readFile(file);
        String uploadedSha256 = sha256(bytes);
        if (!Objects.equals(uploadedSha256, expectedSha256)) {
            throw BusinessException.conflict("文件与预检时不一致，请重新选择并预检");
        }
        String orderRequestId = orderRequestId(clientRequestId);
        String sourceRemark = "Excel库存导入 SHA256:" + uploadedSha256;
        InvOpeningBalance existing = openings.selectByClientRequestId(orderRequestId);
        if (existing != null) {
            if (!"COMPLETED".equals(existing.getStatus()) || !Objects.equals(existing.getRemark(), sourceRemark)) {
                throw BusinessException.conflict("该导入请求编号已用于其他文件或未完成单据");
            }
            return openingService.getById(existing.getId());
        }

        ImportPlan plan = analyze(bytes, uploadedSha256);
        if (!plan.errors().isEmpty()) {
            String firstErrors = plan.errors().stream().limit(5)
                    .map(error -> "第" + error.getExcelRow() + "行：" + error.getMessage())
                    .reduce((left, right) -> left + "；" + right).orElse("工作簿校验失败");
            throw BusinessException.badRequest(firstErrors);
        }

        OpeningBalanceRequest request = new OpeningBalanceRequest();
        request.setClientRequestId(orderRequestId);
        request.setWarehouseId(plan.warehouse().getId());
        request.setRemark(sourceRemark);
        List<OpeningBalanceItemRequest> items = plan.rows().stream().map(row -> {
            OpeningBalanceItemRequest item = new OpeningBalanceItemRequest();
            item.setProductId(row.product().getId());
            item.setQuantity(row.quantity());
            item.setDeviceIds(deviceIds(row.deviceCodes()));
            return item;
        }).toList();
        request.setItems(items);
        OpeningBalanceView opening = openingService.create(request);
        return openingService.complete(opening.getId());
    }

    private ImportPlan analyze(MultipartFile file) {
        byte[] bytes = readFile(file);
        return analyze(bytes, sha256(bytes));
    }

    private byte[] readFile(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > MAX_FILE_BYTES
                || file.getOriginalFilename() == null || !file.getOriginalFilename().toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
            throw BusinessException.badRequest("请选择不超过20 MiB的 .xlsx 库存模板文件");
        }
        try {
            byte[] bytes = file.getBytes();
            if (bytes.length > MAX_FILE_BYTES) throw BusinessException.badRequest("请选择不超过20 MiB的 .xlsx 库存模板文件");
            return bytes;
        } catch (IOException ex) {
            throw BusinessException.badRequest("无法读取库存导入文件");
        }
    }

    private ImportPlan analyze(byte[] bytes, String sha256) {
        List<InventoryStockImportPreviewView.RowError> errors = new ArrayList<>();
        WorkbookRows workbookRows = readRows(bytes, errors);
        List<RawRow> rawRows = workbookRows.rows();
        if (rawRows.size() > MAX_ROWS) {
            errors.add(new InventoryStockImportPreviewView.RowError(MAX_ROWS + 2, "单个文件最多导入" + MAX_ROWS + "行"));
        }
        if (rawRows.isEmpty()) throw BusinessException.badRequest("库存导入表没有数据行");

        Set<String> warehouseCodes = new HashSet<>();
        rawRows.stream().map(RawRow::warehouseCode).filter(value -> !value.isBlank()).forEach(warehouseCodes::add);
        WhWarehouse warehouse = null;
        if (warehouseCodes.size() != 1) {
            for (RawRow row : rawRows) {
                addError(errors, row, "一个文件只能填写同一个仓库编码");
            }
        } else {
            String code = warehouseCodes.iterator().next();
            warehouse = warehouses.selectByCode(code, null);
            if (warehouse == null || !Objects.equals(code, warehouse.getWarehouseCode())) {
                for (RawRow row : rawRows) addError(errors, row, "仓库编码不存在");
                warehouse = null;
            } else if (!Boolean.TRUE.equals(warehouse.getStatus())) {
                for (RawRow row : rawRows) addError(errors, row, "仓库已停用");
            } else {
                scope.ensureDepartment(warehouse.getDepartmentId());
            }
        }

        Map<Integer, List<String>> rowMessages = new HashMap<>();
        for (InventoryStockImportPreviewView.RowError error : errors) {
            rowMessages.computeIfAbsent(error.getExcelRow(), ignored -> new ArrayList<>()).add(error.getMessage());
        }
        Map<String, MdProduct> productCache = new HashMap<>();
        Map<String, MdUnit> unitCache = new HashMap<>();
        Set<String> productCodes = new HashSet<>();
        Set<String> deviceCodes = new HashSet<>();
        List<ImportRow> rows = new ArrayList<>();
        for (RawRow row : rawRows) {
            List<String> messages = rowMessages.computeIfAbsent(row.excelRow(), ignored -> new ArrayList<>());
            if (row.warehouseCode().isBlank()) messages.add("仓库编码不能为空");
            if (row.productCode().isBlank()) messages.add("物资编码不能为空");
            if (row.quantityText().isBlank()) messages.add("期初数量不能为空");
            if (!row.warehouseCode().equals(row.warehouseCode().trim())) messages.add("仓库编码不能包含首尾空格");
            if (!row.productCode().equals(row.productCode().trim())) messages.add("物资编码不能包含首尾空格");

            MdProduct product = null;
            MdUnit unit = null;
            BigDecimal quantity = parseQuantity(row, messages);
            if (!row.productCode().isBlank() && row.productCode().equals(row.productCode().trim())) {
                String productKey = row.productCode().toUpperCase(Locale.ROOT);
                if (!productCodes.add(productKey)) messages.add("同一物资在文件中重复，请先合并数量");
                product = productCache.computeIfAbsent(productKey, ignored -> products.selectByCodeExact(row.productCode()));
                if (product == null || !Objects.equals(product.getProductCode(), row.productCode())) {
                    messages.add("物资编码不存在或与系统编码大小写不一致");
                    product = null;
                } else if (!Boolean.TRUE.equals(product.getStatus())) {
                    messages.add("物资已停用");
                } else if (!"QUANTITY".equals(product.getProductType()) && !"DEVICE".equals(product.getProductType())) {
                    messages.add("物资管理类型不支持期初导入");
                } else {
                    Long unitId = product.getUnitId();
                    unit = unitCache.computeIfAbsent(String.valueOf(unitId), ignored -> units.selectById(unitId));
                    if (unit == null || !Boolean.TRUE.equals(unit.getStatus())) {
                        messages.add("物资计量单位不存在或已停用");
                        unit = null;
                    }
                }
            }

            List<String> sourceDeviceCodes = parseDeviceCodes(row, messages);
            if (product != null) {
                if ("DEVICE".equals(product.getProductType())) {
                    if (quantity != null && (quantity.stripTrailingZeros().scale() > 0
                            || quantity.compareTo(BigDecimal.valueOf(sourceDeviceCodes.size())) != 0
                            || sourceDeviceCodes.isEmpty())) {
                        messages.add("设备型物资数量必须为正整数且等于设备编号数量");
                    }
                } else {
                    if (!sourceDeviceCodes.isEmpty()) messages.add("数量型物资不能填写设备编号");
                    if (devices.countByProduct(product.getId()) != 0) messages.add("数量型物资已存在设备实例，不能建立数量库存");
                }
                if (unit != null && quantity != null
                        && quantity.stripTrailingZeros().scale() > unit.getPrecisionScale()) {
                    messages.add("数量小数位超出计量单位精度（" + unit.getPrecisionScale() + "位）");
                }
            }
            for (String code : sourceDeviceCodes) {
                if (!deviceCodes.add(code.toUpperCase(Locale.ROOT))) messages.add("设备编号在文件中重复：" + code);
            }
            rows.add(new ImportRow(row, product, unit, quantity, sourceDeviceCodes, new ArrayList<>(messages)));
        }

        validateDevices(rows, errors);
        for (ImportRow row : rows) {
            for (String message : row.messages()) {
                boolean alreadyAdded = errors.stream().anyMatch(error -> error.getExcelRow() == row.source().excelRow()
                        && error.getMessage().equals(message));
                if (!alreadyAdded) addError(errors, row.source(), message);
            }
        }
        if (rows.size() > MAX_PRODUCTS) {
            addError(errors, rows.get(MAX_PRODUCTS).source(), "每个文件最多导入" + MAX_PRODUCTS + "种物资");
        }
        return new ImportPlan(sha256, warehouse, rows, errors, workbookRows.skippedBlankRows());
    }

    private WorkbookRows readRows(byte[] bytes, List<InventoryStockImportPreviewView.RowError> errors) {
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = workbook.getSheet(DATA_SHEET);
            if (sheet == null) throw BusinessException.badRequest("工作簿缺少“" + DATA_SHEET + "”工作表");
            DataFormatter formatter = new DataFormatter(Locale.ROOT);
            Row header = sheet.getRow(0);
            if (header == null) throw BusinessException.badRequest("库存导入表缺少表头");
            for (int column = 0; column < HEADERS.size(); column++) {
                if (!HEADERS.get(column).equals(cellText(header.getCell(column), formatter))) {
                    throw BusinessException.badRequest("库存导入表表头不匹配，请重新下载模板");
                }
            }
            if (header.getLastCellNum() > HEADERS.size()) {
                throw BusinessException.badRequest("库存导入表包含模板之外的列");
            }
            List<RawRow> rows = new ArrayList<>();
            int skipped = 0;
            for (int index = 1; index <= sheet.getLastRowNum(); index++) {
                Row excelRow = sheet.getRow(index);
                if (isBlank(excelRow, formatter)) {
                    skipped++;
                    continue;
                }
                if (index > MAX_ROWS) {
                    errors.add(new InventoryStockImportPreviewView.RowError(index + 1,
                            "单个文件最多导入" + MAX_ROWS + "行"));
                    break;
                }
                List<String> cellErrors = new ArrayList<>();
                String warehouseCode = codeCell(excelRow.getCell(0), formatter, cellErrors, "仓库编码");
                String productCode = codeCell(excelRow.getCell(1), formatter, cellErrors, "物资编码");
                String quantity = quantityCell(excelRow.getCell(2), formatter, cellErrors);
                String deviceCodes = codeCell(excelRow.getCell(3), formatter, cellErrors, "设备编号");
                if (excelRow.getLastCellNum() > HEADERS.size()) cellErrors.add("数据行包含模板之外的列");
                RawRow raw = new RawRow(index + 1, warehouseCode, productCode, quantity, deviceCodes);
                rows.add(raw);
                for (String message : cellErrors) addError(errors, raw, message);
            }
            return new WorkbookRows(rows, skipped);
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw BusinessException.badRequest("无法读取Excel文件，请确认使用系统下载的.xlsx模板");
        }
    }

    private String codeCell(Cell cell, DataFormatter formatter, List<String> errors, String label) {
        if (cell == null || cell.getCellType() == org.apache.poi.ss.usermodel.CellType.BLANK) return "";
        if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.FORMULA) {
            errors.add(label + "不支持公式，请填写文本");
            return "";
        }
        if (cell.getCellType() != org.apache.poi.ss.usermodel.CellType.STRING) {
            errors.add(label + "必须以文本格式填写，避免编码被Excel改写");
            return "";
        }
        return formatter.formatCellValue(cell);
    }

    private String quantityCell(Cell cell, DataFormatter formatter, List<String> errors) {
        if (cell == null || cell.getCellType() == org.apache.poi.ss.usermodel.CellType.BLANK) return "";
        if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.FORMULA
                || cell.getCellType() == org.apache.poi.ss.usermodel.CellType.BOOLEAN
                || (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.NUMERIC
                && org.apache.poi.ss.usermodel.DateUtil.isCellDateFormatted(cell))) {
            errors.add("期初数量必须是数字，不能使用公式或日期");
            return "";
        }
        return formatter.formatCellValue(cell);
    }

    private BigDecimal parseQuantity(RawRow row, List<String> errors) {
        if (row.quantityText().isBlank()) return null;
        try {
            BigDecimal quantity = new BigDecimal(row.quantityText());
            if (quantity.signum() <= 0 || quantity.compareTo(MAX_QUANTITY) > 0
                    || quantity.stripTrailingZeros().scale() > 4) {
                errors.add("期初数量必须大于0，且最多14位整数和4位小数");
                return null;
            }
            return quantity;
        } catch (NumberFormatException ex) {
            errors.add("期初数量不是有效数字");
            return null;
        }
    }

    private List<String> parseDeviceCodes(RawRow row, List<String> errors) {
        if (row.deviceCodes().isBlank()) return List.of();
        List<String> codes = new ArrayList<>();
        for (String value : row.deviceCodes().split(";", -1)) {
            if (value.isBlank() || !value.equals(value.trim())) {
                errors.add("设备编号请使用英文分号分隔，且不要添加首尾空格");
                continue;
            }
            if (value.length() > 64) errors.add("设备编号不能超过64个字符");
            codes.add(value);
        }
        return codes;
    }

    private void validateDevices(List<ImportRow> rows, List<InventoryStockImportPreviewView.RowError> errors) {
        List<String> codes = rows.stream().flatMap(row -> row.deviceCodes().stream()).distinct().toList();
        if (codes.isEmpty()) return;
        Map<String, AssetDevice> found = new HashMap<>();
        devices.selectByCodes(codes).forEach(device -> found.put(device.getDeviceCode(), device));
        List<Long> allowedDepartments = scope.departmentIds();
        for (ImportRow row : rows) {
            if (row.deviceCodes().isEmpty()) continue;
            if (row.product() == null || !"DEVICE".equals(row.product().getProductType())) {
                row.messages().add("设备编号只允许用于设备型物资");
                continue;
            }
            for (String code : row.deviceCodes()) {
                AssetDevice device = found.get(code);
                if (device == null) row.messages().add("设备编号不存在或大小写不匹配：" + code);
                else if (!Objects.equals(device.getProductId(), row.product().getId())) row.messages().add("设备不属于该物资：" + code);
                else if (!"IN_STOCK".equals(device.getStatus()) || device.getWarehouseId() != null) {
                    row.messages().add("设备必须为未归属仓库的在库状态：" + code);
                } else if (devices.countInventoryClaim(device.getId()) != 0) {
                    row.messages().add("设备已被正式库存单据占用：" + code);
                } else if (allowedDepartments != null
                        && (device.getDepartmentId() == null || !allowedDepartments.contains(device.getDepartmentId()))) {
                    row.messages().add("设备所属部门超出当前数据范围：" + code);
                }
            }
        }
    }

    private InventoryStockImportPreviewView toView(ImportPlan plan) {
        InventoryStockImportPreviewView view = new InventoryStockImportPreviewView();
        view.setFileSha256(plan.sha256());
        view.setWarehouseCode(plan.warehouse() == null ? null : plan.warehouse().getWarehouseCode());
        view.setWarehouseName(plan.warehouse() == null ? null : plan.warehouse().getWarehouseName());
        view.setRowCount(plan.rows().size());
        view.setSkippedBlankRows(plan.skippedBlankRows());
        view.setErrorCount(plan.errors().size());
        view.setImportable(plan.errors().isEmpty() && plan.warehouse() != null && !plan.rows().isEmpty());
        view.setErrors(plan.errors());
        for (ImportRow row : plan.rows()) {
            InventoryStockImportPreviewView.Row result = new InventoryStockImportPreviewView.Row();
            result.setExcelRow(row.source().excelRow());
            result.setProductCode(row.source().productCode());
            result.setProductName(row.product() == null ? null : row.product().getProductName());
            result.setProductType(row.product() == null ? null : row.product().getProductType());
            result.setUnitName(row.unit() == null ? null : row.unit().getUnitName());
            result.setQuantity(row.quantity());
            result.setDeviceCount(row.deviceCodes().size());
            view.getRows().add(result);
        }
        return view;
    }

    private List<Long> deviceIds(List<String> codes) {
        if (codes.isEmpty()) return List.of();
        Map<String, Long> ids = new HashMap<>();
        devices.selectByCodes(codes).forEach(device -> ids.put(device.getDeviceCode(), device.getId()));
        return codes.stream().map(ids::get).filter(Objects::nonNull).toList();
    }

    private String orderRequestId(String requestId) {
        return "XLSX-" + requestId.replace("-", "").toUpperCase(Locale.ROOT);
    }

    private boolean isBlank(Row row, DataFormatter formatter) {
        if (row == null) return true;
        for (int column = 0; column < Math.max(HEADERS.size(), row.getLastCellNum()); column++) {
            if (!cellText(row.getCell(column), formatter).isBlank()) return false;
        }
        return true;
    }

    private String cellText(Cell cell, DataFormatter formatter) {
        return cell == null ? "" : formatter.formatCellValue(cell);
    }

    private void addError(List<InventoryStockImportPreviewView.RowError> errors, RawRow row, String message) {
        boolean exists = errors.stream().anyMatch(error -> error.getExcelRow() == row.excelRow()
                && error.getMessage().equals(message));
        if (!exists) errors.add(new InventoryStockImportPreviewView.RowError(row.excelRow(), message));
    }

    private String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JVM does not support SHA-256", ex);
        }
    }

    private record RawRow(int excelRow, String warehouseCode, String productCode, String quantityText,
                          String deviceCodes) { }
    private record ImportRow(RawRow source, MdProduct product, MdUnit unit, BigDecimal quantity,
                             List<String> deviceCodes, List<String> messages) { }
    private record WorkbookRows(List<RawRow> rows, int skippedBlankRows) { }
    private record ImportPlan(String sha256, WhWarehouse warehouse, List<ImportRow> rows,
                              List<InventoryStockImportPreviewView.RowError> errors, int skippedBlankRows) { }
}
