package com.haucheng.erp.service;

import com.haucheng.erp.exception.BusinessException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
import org.springframework.web.multipart.MultipartFile;

@Service
public class BusinessImportWorkbookService {
    public static final String TEMPLATE_VERSION = "1.2";
    private static final int MAX_FILE_BYTES = 20 * 1024 * 1024;
    private static final int MAX_ROWS = 20_000;
    private static final int MAX_SHEET_ROWS = 10_000;
    private static final String GUIDE_SHEET = "填写说明";
    private static final String DICTIONARY_SHEET = "数据字典";

    private static final List<SheetDefinition> SHEETS = List.of(
            new SheetDefinition("部门", "DEPARTMENT",
                    List.of("部门编码", "部门名称", "上级部门编码", "上级部门名称", "负责人用户名", "排序", "状态"),
                    List.of("状态")),
            new SheetDefinition("仓库", "WAREHOUSE",
                    List.of("仓库编码", "仓库名称", "部门编码", "部门名称", "备注", "状态"),
                    List.of("状态")),
            new SheetDefinition("物资分类", "CATEGORY",
                    List.of("分类编码", "分类名称", "上级分类编码", "上级分类名称", "排序", "状态"),
                    List.of("状态")),
            new SheetDefinition("品牌", "BRAND",
                    List.of("品牌编码", "品牌名称", "备注", "状态"),
                    List.of("状态")),
            new SheetDefinition("计量单位", "UNIT",
                    List.of("单位编码", "单位名称", "小数精度", "状态"),
                    List.of("状态")),
            new SheetDefinition("物资档案", "PRODUCT",
                    List.of("物资编码", "物资名称", "物资类型", "分类编码", "分类名称",
                            "品牌编码", "品牌名称", "单位编码", "单位名称", "型号", "规格",
                            "SN管理", "MAC管理", "固定资产", "启用二维码",
                            "安全库存", "最低库存", "最高库存", "备注", "状态"),
                    List.of("物资类型", "SN管理", "MAC管理", "固定资产", "启用二维码", "状态")),
            new SheetDefinition("设备台账", "DEVICE",
                    List.of("设备编号", "物资编码", "物资名称", "设备状态", "仓库编码", "仓库名称",
                            "SN", "MAC", "固定资产编号", "来源部门", "来源使用人", "来源保管人",
                            "管理人员", "存放位置", "采购日期", "入库日期", "首次使用日期",
                            "保修开始日期", "保修结束日期", "备注", "注意事项"),
                    List.of("设备状态")),
            new SheetDefinition("库存快照", "STOCK",
                    List.of("仓库编码", "仓库名称", "物资编码", "物资名称", "当前数量"),
                    List.of())
    );

    public byte[] createTemplate() {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            CellStyle header = workbook.createCellStyle();
            header.setFillForegroundColor(IndexedColors.DARK_TEAL.getIndex());
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            var font = workbook.createFont();
            font.setBold(true);
            font.setColor(IndexedColors.WHITE.getIndex());
            header.setFont(font);
            CellStyle text = workbook.createCellStyle();
            text.setDataFormat(workbook.createDataFormat().getFormat("@"));
            CellStyle wrap = workbook.createCellStyle();
            wrap.setWrapText(true);

            Sheet guide = workbook.createSheet(GUIDE_SHEET);
            guide.setColumnWidth(0, 28 * 256);
            guide.setColumnWidth(1, 110 * 256);
            String[][] instructions = {
                    {"模板版本", TEMPLATE_VERSION},
                    {"适用范围", "当前业务数据快照。只导入工作簿列出的数据，不删除或推断未列出的数据。"},
                    {"导入顺序", "部门 → 仓库 → 物资分类 → 品牌 → 计量单位 → 物资档案 → 设备台账 → 库存快照。"},
                    {"关联规则", "优先使用编码精确匹配；编码为空时使用唯一名称。名称重复或多重命中会判为冲突。"},
                    {"已有数据", "内容完全一致时跳过；任何字段不一致时标记冲突，不更新现有记录。"},
                    {"编码", "仓库和主数据编码可留空，由系统自动生成；设备编号必须原样填写。"},
                    {"人员部门", "设备表中的来源部门、使用人、保管人只保存原文，不创建用户，不建立正式人员外键。"},
                    {"设备库存", "设备型物资不填写库存快照；由仓库归属且状态为“在库”的设备自动汇总库存。"},
                    {"数量库存", "库存快照只填写数量型物资；数量可为0，0表示不建立库存余额。"},
                    {"部门可不填", "部门编码、上级部门编码、上级部门名称、负责人用户名、排序、状态。"},
                    {"仓库可不填", "仓库编码、部门编码、部门名称、备注、状态。"},
                    {"物资分类可不填", "分类编码、上级分类编码、上级分类名称、排序、状态。"},
                    {"品牌可不填", "品牌编码、备注、状态。"},
                    {"计量单位可不填", "单位编码、状态。单位名称和小数精度必须填写。"},
                    {"物资档案可不填", "物资编码、型号、规格、SN管理、MAC管理、固定资产、启用二维码、安全库存、最低库存、最高库存、备注、状态；是否字段留空默认为“否”，库存阈值留空默认为0。"},
                    {"物资档案条件必填", "物资名称、物资类型、分类、品牌、单位必须填写。文件内存在同名物资时，必须填写不同的物资编码。"},
                    {"设备台账可不填", "物资编码、物资名称、仓库编码、仓库名称、SN、MAC、固定资产编号、来源部门、来源使用人、来源保管人、管理人员、存放位置、全部日期、备注、注意事项。"},
                    {"设备台账条件必填", "设备编号和设备状态必须填写。进入库存的设备必须填写设备型物资和仓库；物资启用SN/MAC管理时，相应编号必须填写。"},
                    {"库存快照可不填", "仓库编码和物资编码可留空，但对应的仓库名称、物资名称必须填写。"},
                    {"库存快照必填", "名称、数量必须填写；当前数量必须大于等于0。"},
                    {"空值", "Excel 没有提供的可选信息保持为空，不得填写占位内容或推测值。"},
                    {"技术限制", "只支持 .xlsx；最大20 MiB、总计20000行、单表10000行；关键列不接受公式。"},
                    {"快照日期", "在导入中心选择，默认当天，不能晚于当天。"}
            };
            for (int i = 0; i < instructions.length; i++) {
                Row row = guide.createRow(i);
                row.createCell(0).setCellValue(instructions[i][0]);
                row.createCell(1).setCellValue(instructions[i][1]);
                row.getCell(1).setCellStyle(wrap);
                row.setHeightInPoints(i >= 9 ? 34 : 24);
            }

            Sheet dictionary = workbook.createSheet(DICTIONARY_SHEET);
            dictionary.setColumnWidth(0, 24 * 256);
            dictionary.setColumnWidth(1, 90 * 256);
            String[][] dictionaryRows = {
                    {"领域", "可选值"},
                    {"启停状态", "启用 / 停用；留空默认启用"},
                    {"是否字段", "是 / 否；留空默认否"},
                    {"物资类型", "数量型 / 设备型"},
                    {"设备状态", "在库 / 使用中 / 借出 / 维修中 / 待换货 / 已发货 / 已报废 / 缺失"}
            };
            for (int i = 0; i < dictionaryRows.length; i++) {
                Row row = dictionary.createRow(i);
                row.createCell(0).setCellValue(dictionaryRows[i][0]);
                row.createCell(1).setCellValue(dictionaryRows[i][1]);
                row.getCell(1).setCellStyle(wrap);
            }

            for (SheetDefinition definition : SHEETS) {
                Sheet sheet = workbook.createSheet(definition.name());
                sheet.createFreezePane(0, 1);
                sheet.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(
                        0, MAX_SHEET_ROWS, 0, definition.headers().size() - 1));
                Row row = sheet.createRow(0);
                for (int column = 0; column < definition.headers().size(); column++) {
                    Cell cell = row.createCell(column);
                    cell.setCellValue(definition.headers().get(column));
                    cell.setCellStyle(header);
                    sheet.setColumnWidth(column, Math.min(42, Math.max(15, definition.headers().get(column).length() + 8)) * 256);
                    if (isTextColumn(definition.headers().get(column))) sheet.setDefaultColumnStyle(column, text);
                }
                addValidations(sheet, definition);
            }
            workbook.write(output);
            return output.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("完整业务数据导入模板生成失败", ex);
        }
    }

    public ParsedWorkbook parse(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > MAX_FILE_BYTES
                || file.getOriginalFilename() == null
                || !file.getOriginalFilename().toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
            throw BusinessException.badRequest("请选择不超过20 MiB的 .xlsx 完整业务数据模板");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw BusinessException.badRequest("无法读取导入文件");
        }
        if (bytes.length > MAX_FILE_BYTES) throw BusinessException.badRequest("请选择不超过20 MiB的 .xlsx 完整业务数据模板");
        return parse(bytes, sha256(bytes));
    }

    public ParsedWorkbook parse(byte[] bytes, String sha256) {
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            DataFormatter formatter = new DataFormatter(Locale.ROOT);
            List<ParsedRow> result = new ArrayList<>();
            int skippedBlankRows = 0;
            for (SheetDefinition definition : SHEETS) {
                Sheet sheet = workbook.getSheet(definition.name());
                if (sheet == null) throw BusinessException.badRequest("工作簿缺少“" + definition.name() + "”工作表");
                Row header = sheet.getRow(0);
                if (header == null) throw BusinessException.badRequest("工作表“" + definition.name() + "”缺少表头");
                for (int column = 0; column < definition.headers().size(); column++) {
                    String actualHeader = cellText(header.getCell(column), formatter);
                    if (!definition.headers().get(column).equals(actualHeader)
                            && !compatibleHeader(definition.headers().get(column), actualHeader)) {
                        throw BusinessException.badRequest("工作表“" + definition.name() + "”表头不匹配，请重新下载模板");
                    }
                }
                if (header.getLastCellNum() > definition.headers().size()) {
                    throw BusinessException.badRequest("工作表“" + definition.name() + "”包含模板之外的列");
                }
                int sheetRows = 0;
                for (int index = 1; index <= sheet.getLastRowNum(); index++) {
                    Row row = sheet.getRow(index);
                    if (blank(row, definition.headers().size(), formatter)) {
                        skippedBlankRows++;
                        continue;
                    }
                    sheetRows++;
                    if (sheetRows > MAX_SHEET_ROWS) {
                        throw BusinessException.badRequest("工作表“" + definition.name() + "”最多导入" + MAX_SHEET_ROWS + "行");
                    }
                    if (row.getLastCellNum() > definition.headers().size()) {
                        throw BusinessException.badRequest("工作表“" + definition.name() + "”第" + (index + 1) + "行包含模板之外的列");
                    }
                    Map<String, String> values = new LinkedHashMap<>();
                    for (int column = 0; column < definition.headers().size(); column++) {
                        Cell cell = row.getCell(column);
                        if (cell != null && cell.getCellType() == org.apache.poi.ss.usermodel.CellType.FORMULA) {
                            throw BusinessException.badRequest("工作表“" + definition.name() + "”第" + (index + 1)
                                    + "行“" + definition.headers().get(column) + "”不能使用公式");
                        }
                        String columnHeader = definition.headers().get(column);
                        String value = cell != null
                                && cell.getCellType() == org.apache.poi.ss.usermodel.CellType.NUMERIC
                                && columnHeader.endsWith("日期")
                                && org.apache.poi.ss.usermodel.DateUtil.isCellDateFormatted(cell)
                                ? cell.getLocalDateTimeCellValue().toLocalDate().toString()
                                : cellText(cell, formatter);
                        values.put(columnHeader, value);
                    }
                    result.add(new ParsedRow(definition.name(), definition.businessType(), index + 1, values));
                    if (result.size() > MAX_ROWS) throw BusinessException.badRequest("单个文件最多导入" + MAX_ROWS + "行");
                }
            }
            if (result.isEmpty()) throw BusinessException.badRequest("工作簿没有可导入的数据行");
            return new ParsedWorkbook(sha256, result, skippedBlankRows);
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw BusinessException.badRequest("无法读取Excel，请确认使用系统下载的 .xlsx 模板：" + ex.getMessage());
        }
    }

    private void addValidations(Sheet sheet, SheetDefinition definition) {
        for (String columnName : definition.validatedColumns()) {
            int column = definition.headers().indexOf(columnName);
            String[] values = switch (columnName) {
                case "状态" -> new String[] {"启用", "停用"};
                case "物资类型" -> new String[] {"数量型", "设备型"};
                case "设备状态" -> new String[] {"在库", "使用中", "借出", "维修中", "待换货", "已发货", "已报废", "缺失"};
                default -> new String[] {"是", "否"};
            };
            DataValidationHelper helper = sheet.getDataValidationHelper();
            DataValidationConstraint constraint = helper.createExplicitListConstraint(values);
            DataValidation validation = helper.createValidation(constraint,
                    new CellRangeAddressList(1, MAX_SHEET_ROWS, column, column));
            validation.setShowErrorBox(true);
            validation.setErrorStyle(DataValidation.ErrorStyle.STOP);
            validation.createErrorBox("填写值无效", "请从下拉列表选择允许的值。");
            sheet.addValidationData(validation);
        }
    }

    private boolean isTextColumn(String header) {
        return header.contains("编码") || header.equals("SN") || header.equals("MAC")
                || header.equals("固定资产编号");
    }

    private boolean compatibleHeader(String expected, String actual) {
        return ("管理人员".equals(expected) && "台账管理人员".equals(actual))
                || ("存放位置".equals(expected) && "台账存放位置".equals(actual));
    }

    private boolean blank(Row row, int columns, DataFormatter formatter) {
        if (row == null) return true;
        for (int column = 0; column < columns; column++) {
            if (!cellText(row.getCell(column), formatter).isBlank()) return false;
        }
        return true;
    }

    private String cellText(Cell cell, DataFormatter formatter) {
        return cell == null ? "" : formatter.formatCellValue(cell);
    }

    private String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JVM does not support SHA-256", ex);
        }
    }

    private record SheetDefinition(String name, String businessType, List<String> headers,
                                   List<String> validatedColumns) {
    }

    public record ParsedRow(String sheetName, String businessType, int excelRow, Map<String, String> values) {
        public String value(String header) {
            return values.getOrDefault(header, "");
        }
    }

    public record ParsedWorkbook(String sha256, List<ParsedRow> rows, int skippedBlankRows) {
    }
}
