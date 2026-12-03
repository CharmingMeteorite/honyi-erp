package com.haucheng.erp.service;

import com.haucheng.erp.exception.BusinessException;
import com.haucheng.erp.vo.DeviceLocationPreviewView;
import com.haucheng.erp.vo.DeviceLocationPreviewView.Issue;
import com.haucheng.erp.vo.DeviceLocationPreviewView.PreviewRow;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFClientAnchor;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class DeviceLocationPreviewService {
    private static final long MAX_BYTES = 5L * 1024 * 1024;
    private static final int MAX_SHEET_ROWS = 10_000;
    private static final int MAX_RECORDS = 5_000;
    private static final String SHEET_NAME = "工作表1";
    private static final List<String> HEADERS = List.of("序号", "产品名称", "编号", "管理人员", "存放位置");

    public byte[] createTemplate() {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet(SHEET_NAME);
            CellStyle header = workbook.createCellStyle();
            header.setFillForegroundColor(IndexedColors.DARK_TEAL.getIndex());
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            var font = workbook.createFont();
            font.setBold(true);
            font.setColor(IndexedColors.WHITE.getIndex());
            header.setFont(font);
            CellStyle text = workbook.createCellStyle();
            text.setDataFormat(workbook.createDataFormat().getFormat("@"));
            sheet.createRow(0).createCell(0).setCellValue("弘毅教具存放位置共享表格");
            Row headerRow = sheet.createRow(1);
            int[] widths = {8, 18, 22, 16, 30};
            String[] hints = {
                    "序号：正整数，仅作来源顺序记录，可留空。",
                    "产品名称：台账原文，例如 可旺 或 HonyBot。",
                    "编号：设备编号，必须填写；保持原样，不补零、不去空格。",
                    "管理人员：台账管理人员原文，可留空。",
                    "存放位置：台账存放位置原文，可留空。"
            };
            for (int column = 0; column < HEADERS.size(); column++) {
                Cell cell = headerRow.createCell(column);
                cell.setCellValue(HEADERS.get(column));
                cell.setCellStyle(header);
                sheet.setColumnWidth(column, widths[column] * 256);
                if (column <= 2) sheet.setDefaultColumnStyle(column, text);
                addHint(workbook, sheet, cell, column, hints[column]);
            }
            sheet.createFreezePane(0, 2);
            workbook.write(output);
            return output.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("教具位置台账模板生成失败", ex);
        }
    }

    private void addHint(XSSFWorkbook workbook, Sheet sheet, Cell cell, int column, String text) {
        XSSFClientAnchor anchor = (XSSFClientAnchor) workbook.getCreationHelper().createClientAnchor();
        anchor.setCol1(column);
        anchor.setCol2(column + 2);
        anchor.setRow1(2);
        anchor.setRow2(5);
        var comment = sheet.createDrawingPatriarch().createCellComment(anchor);
        comment.setAuthor("弘毅ERP");
        comment.setString(workbook.getCreationHelper().createRichTextString(text));
        cell.setCellComment(comment);
    }

    public DeviceLocationPreviewView preview(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > MAX_BYTES) {
            throw BusinessException.badRequest("请选择不超过5 MiB的非空Excel文件");
        }
        try {
            return preview(file.getOriginalFilename(), file.getBytes());
        } catch (IOException ex) {
            throw BusinessException.badRequest("Excel文件无法读取，请检查文件格式");
        }
    }

    public DeviceLocationPreviewView preview(Path file) {
        if (file == null || !Files.isRegularFile(file)) {
            throw BusinessException.badRequest("台账文件不存在");
        }
        try {
            if (Files.size(file) == 0 || Files.size(file) > MAX_BYTES) {
                throw BusinessException.badRequest("请选择不超过5 MiB的非空Excel文件");
            }
            return preview(file.getFileName().toString(), Files.readAllBytes(file));
        } catch (IOException ex) {
            throw BusinessException.badRequest("Excel文件无法读取，请检查文件格式");
        }
    }

    private DeviceLocationPreviewView preview(String filename, byte[] bytes) {
        if (filename == null || !filename.toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
            throw BusinessException.badRequest("仅支持.xlsx文件");
        }
        if (bytes.length == 0 || bytes.length > MAX_BYTES) {
            throw BusinessException.badRequest("请选择不超过5 MiB的非空Excel文件");
        }
        try {
            try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
                if (workbook.getNumberOfSheets() != 1 || !SHEET_NAME.equals(workbook.getSheetName(0))) {
                    throw BusinessException.badRequest("Excel必须只有工作表1");
                }
                Sheet sheet = workbook.getSheetAt(0);
                if (sheet.getLastRowNum() > MAX_SHEET_ROWS) {
                    throw BusinessException.badRequest("Excel行数超过预检上限");
                }
                DataFormatter formatter = new DataFormatter(Locale.ROOT);
                validateHeader(sheet.getRow(1), formatter);
                DeviceLocationPreviewView result = new DeviceLocationPreviewView();
                result.setFileSha256(sha256(bytes));
                result.setSheetName(SHEET_NAME);
                for (int index = 2; index <= sheet.getLastRowNum(); index++) {
                    Row row = sheet.getRow(index);
                    if (blank(row, formatter)) {
                        result.setSkippedBlankRows(result.getSkippedBlankRows() + 1);
                        continue;
                    }
                    if (result.getRows().size() >= MAX_RECORDS) {
                        throw BusinessException.badRequest("有效记录超过预检上限");
                    }
                    result.getRows().add(readRow(row, formatter));
                }
                checkDuplicates(result.getRows());
                result.setRecordCount(result.getRows().size());
                for (PreviewRow row : result.getRows()) {
                    if (row.getIssues().stream().anyMatch(issue -> "ERROR".equals(issue.getSeverity()))) {
                        result.setErrorRows(result.getErrorRows() + 1);
                    }
                    if (row.getIssues().stream().anyMatch(issue -> "REVIEW".equals(issue.getSeverity()))) {
                        result.setReviewRows(result.getReviewRows() + 1);
                    }
                }
                return result;
            }
        } catch (IOException | org.apache.poi.ooxml.POIXMLException ex) {
            throw BusinessException.badRequest("Excel文件无法读取，请检查文件格式");
        }
    }

    private void validateHeader(Row header, DataFormatter formatter) {
        if (header == null) throw BusinessException.badRequest("Excel缺少第2行表头");
        for (int column = 0; column < HEADERS.size(); column++) {
            if (!HEADERS.get(column).equals(value(header.getCell(column), formatter))) {
                throw BusinessException.badRequest("Excel第2行表头与教具位置模板不一致，应为：" + String.join("、", HEADERS));
            }
        }
        if (hasExtraValue(header, formatter)) {
            throw BusinessException.badRequest("Excel表头包含未识别的额外字段");
        }
    }

    private PreviewRow readRow(Row row, DataFormatter formatter) {
        PreviewRow view = new PreviewRow();
        view.setExcelRow(row.getRowNum() + 1);
        view.setRawSequence(value(row.getCell(0), formatter));
        view.setRawProductName(value(row.getCell(1), formatter));
        Cell code = row.getCell(2);
        view.setRawCode(value(code, formatter));
        view.setStoredCode(code instanceof XSSFCell x ? x.getRawValue() : view.getRawCode());
        view.setCodeCellType(code == null ? "BLANK" : code.getCellType().name());
        view.setCandidateCode(edgeTrim(view.getRawCode()));
        view.setRawManager(value(row.getCell(3), formatter));
        view.setRawLocation(value(row.getCell(4), formatter));
        if (!view.getRawManager().isBlank()) view.setManagerMatchStatus("SOURCE_ONLY");
        if (!view.getRawLocation().isBlank()) view.setLocationMatchStatus("SOURCE_ONLY");

        required(view, view.getRawCode(), "编号");
        if (view.getRawManager().length() > 150) {
            issue(view, "ERROR", "管理人员", "VALUE_TOO_LONG", "管理人员超过150个字符");
        }
        if (view.getRawLocation().length() > 255) {
            issue(view, "ERROR", "存放位置", "VALUE_TOO_LONG", "存放位置超过255个字符");
        }
        for (int column = 0; column < HEADERS.size(); column++) {
            Cell cell = row.getCell(column);
            if (cell != null && cell.getCellType() == CellType.FORMULA) {
                issue(view, "ERROR", HEADERS.get(column), "FORMULA_CELL", "公式单元格不能作为台账原始值");
            }
        }
        if (hasExtraValue(row, formatter)) {
            issue(view, "ERROR", "行", "EXTRA_COLUMN", "A至E列之外存在数据，请人工核对");
        }
        if (!view.getRawSequence().isBlank()) {
            try {
                if (Integer.parseInt(view.getRawSequence()) < 1) throw new NumberFormatException();
            } catch (NumberFormatException ex) {
                issue(view, "REVIEW", "序号", "SEQUENCE_FORMAT", "序号不是正整数，仅作来源追溯，不作为ERP主键");
            }
        }
        if (!view.getRawCode().isBlank()) {
            if (code != null && code.getCellType() == CellType.NUMERIC) {
                issue(view, "REVIEW", "编号", "NUMERIC_CODE_CELL", "编号以数值单元格保存，须人工确认前导零和原始编号");
            }
            if (!view.getRawCode().equals(view.getCandidateCode())) {
                issue(view, "REVIEW", "编号", "EDGE_WHITESPACE", "候选编号去除了首尾空白，须核对原值并人工确认");
            }
            if (!view.getCandidateCode().matches("[A-Za-z0-9._-]{1,64}")) {
                issue(view, "ERROR", "编号", "DEVICE_CODE_FORMAT", "候选编号不符合现有设备编号字符规则");
            } else if (view.getCandidateCode().toUpperCase(Locale.ROOT).startsWith("DEV")
                    || view.getCandidateCode().toUpperCase(Locale.ROOT).startsWith("TMP-")) {
                issue(view, "ERROR", "编号", "RESERVED_CODE_PREFIX", "候选编号使用了系统保留前缀");
            }
        }
        return view;
    }

    private void required(PreviewRow row, String value, String field) {
        if (edgeTrim(value).isEmpty()) issue(row, "ERROR", field, "REQUIRED", field + "不能为空");
    }

    private boolean blank(Row row, DataFormatter formatter) {
        if (row == null) return true;
        for (Cell cell : row) {
            if (!edgeTrim(value(cell, formatter)).isEmpty()) return false;
        }
        return true;
    }

    private boolean hasExtraValue(Row row, DataFormatter formatter) {
        for (Cell cell : row) {
            if (cell.getColumnIndex() >= HEADERS.size() && !edgeTrim(value(cell, formatter)).isEmpty()) return true;
        }
        return false;
    }

    private String value(Cell cell, DataFormatter formatter) {
        if (cell == null || cell.getCellType() == CellType.BLANK) return "";
        if (cell.getCellType() == CellType.STRING) return cell.getStringCellValue();
        if (cell.getCellType() == CellType.FORMULA) return "=" + cell.getCellFormula();
        return formatter.formatCellValue(cell);
    }

    private String edgeTrim(String value) {
        int start = 0, end = value.length();
        while (start < end && space(value.charAt(start))) start++;
        while (end > start && space(value.charAt(end - 1))) end--;
        return value.substring(start, end);
    }

    private boolean space(char value) {
        return Character.isWhitespace(value) || Character.isSpaceChar(value);
    }

    private void checkDuplicates(List<PreviewRow> rows) {
        Map<String, List<PreviewRow>> raw = new HashMap<>();
        Map<String, List<PreviewRow>> candidate = new HashMap<>();
        Map<String, List<PreviewRow>> folded = new HashMap<>();
        for (PreviewRow row : rows) {
            if (row.getCandidateCode().isEmpty()) continue;
            raw.computeIfAbsent(row.getRawCode(), ignored -> new ArrayList<>()).add(row);
            candidate.computeIfAbsent(row.getCandidateCode(), ignored -> new ArrayList<>()).add(row);
            folded.computeIfAbsent(row.getCandidateCode().toUpperCase(Locale.ROOT), ignored -> new ArrayList<>()).add(row);
        }
        markDuplicates(raw, "DUPLICATE_RAW_CODE", "原始编号重复");
        markDuplicates(candidate, "DUPLICATE_CANDIDATE_CODE", "首尾空白候选编号重复");
        markDuplicates(folded, "DUPLICATE_CASE_FOLDED_CODE", "忽略ASCII大小写后候选编号重复");
    }

    private void markDuplicates(Map<String, List<PreviewRow>> groups, String code, String message) {
        for (List<PreviewRow> group : groups.values()) {
            if (group.size() < 2) continue;
            List<Integer> numbers = group.stream().map(PreviewRow::getExcelRow).toList();
            for (PreviewRow row : group) {
                Issue issue = issue(row, "ERROR", "编号", code, message);
                issue.setRelatedRows(numbers);
            }
        }
    }

    private Issue issue(PreviewRow row, String severity, String field, String code, String message) {
        Issue issue = new Issue(severity, field, code, message);
        row.getIssues().add(issue);
        return issue;
    }

    private String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
