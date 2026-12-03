package com.haucheng.erp;

import com.haucheng.erp.exception.BusinessException;
import com.haucheng.erp.service.DeviceLocationPreviewService;
import com.haucheng.erp.vo.DeviceLocationPreviewView;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeviceLocationPreviewServiceTest {
    private final DeviceLocationPreviewService service = new DeviceLocationPreviewService();

    @Test
    void skipsBlankRowsAndPreservesNumericAndTextCodeTypes() throws Exception {
        List<String[]> records = new ArrayList<>();
        records.add(new String[] {"1", "可旺", "AB01", "张三", "学校（甲）"});
        records.add(null);
        records.add(new String[] {"2", "可旺", "12", "李四", "学校(乙）"});
        MockMultipartFile file = workbook(records, false);

        DeviceLocationPreviewView result = service.preview(file);

        assertEquals(2, result.getRecordCount());
        assertEquals(1, result.getSkippedBlankRows());
        assertEquals(0, result.getErrorRows());
        assertEquals(1, result.getReviewRows());
        assertEquals("STRING", result.getRows().get(0).getCodeCellType());
        assertEquals("NUMERIC", result.getRows().get(1).getCodeCellType());
        assertEquals("12.0", result.getRows().get(1).getStoredCode());
        assertEquals("张三", result.getRows().get(0).getRawManager());
        assertEquals("学校（甲）", result.getRows().get(0).getRawLocation());
        assertEquals("SOURCE_ONLY", result.getRows().get(0).getManagerMatchStatus());
        assertEquals("SOURCE_ONLY", result.getRows().get(0).getLocationMatchStatus());
        assertFalse(result.isImportEnabled());
        assertFalse(result.isCheckedAgainstErp());
    }

    @Test
    void reportsRequiredWhitespaceInvalidAndDuplicateCodes() throws Exception {
        MockMultipartFile file = workbook(List.of(
                new String[] {"1", "可旺", " A 01 ", "张三", "学校（甲）"},
                new String[] {"2", "可旺", "A 01", "李四", "学校（乙）"},
                new String[] {"3", "可旺", "A 01", "王五", "学校（丙）"}), false);

        DeviceLocationPreviewView result = service.preview(file);

        assertEquals(3, result.getRecordCount());
        assertEquals(3, result.getErrorRows());
        assertTrue(result.getRows().get(0).getIssues().stream().anyMatch(i -> "EDGE_WHITESPACE".equals(i.getCode())));
        assertTrue(result.getRows().get(0).getIssues().stream().anyMatch(i -> "DEVICE_CODE_FORMAT".equals(i.getCode())));
        assertTrue(result.getRows().get(1).getIssues().stream().anyMatch(i -> "DUPLICATE_CANDIDATE_CODE".equals(i.getCode())));
        assertEquals(List.of(3, 4, 5), result.getRows().get(1).getIssues().stream()
                .filter(i -> "DUPLICATE_CANDIDATE_CODE".equals(i.getCode())).findFirst().orElseThrow().getRelatedRows());
    }

    @Test
    void allowsMissingSequenceProductNameManagerAndLocationValues() throws Exception {
        MockMultipartFile file = workbook(List.<String[]>of(
                new String[] {"", "", "A01", "", ""}), false);

        DeviceLocationPreviewView result = service.preview(file);

        assertEquals(1, result.getRecordCount());
        assertEquals(0, result.getErrorRows());
        assertEquals("", result.getRows().get(0).getRawSequence());
        assertEquals("", result.getRows().get(0).getRawProductName());
        assertEquals("", result.getRows().get(0).getRawManager());
        assertEquals("", result.getRows().get(0).getRawLocation());
    }

    @Test
    void rejectsRowsWithoutADeviceCodeButKeepsTheRowForAudit() throws Exception {
        MockMultipartFile file = workbook(List.<String[]>of(
                new String[] {"1", "可旺", "", "张三", "学校（甲）"}), false);

        DeviceLocationPreviewView result = service.preview(file);

        assertEquals(1, result.getRecordCount());
        assertEquals(1, result.getErrorRows());
        assertTrue(result.getRows().get(0).getIssues().stream()
                .anyMatch(i -> "REQUIRED".equals(i.getCode()) && "编号".equals(i.getField())));
    }

    @Test
    void rejectsWrongSheetAndHeader() throws Exception {
        MockMultipartFile wrongSheet = workbook(List.<String[]>of(new String[] {"1", "可旺", "A01", "张三", "学校（甲）"}), true);
        assertThrows(BusinessException.class, () -> service.preview(wrongSheet));

        MockMultipartFile wrongHeader = workbook(List.<String[]>of(new String[] {"1", "可旺", "A01", "张三", "学校（甲）"}), false, "序号", "产品", "编号", "管理人员", "存放位置");
        assertThrows(BusinessException.class, () -> service.preview(wrongHeader));
    }

    @Test
    void rejectsNonXlsxFile() {
        MockMultipartFile file = new MockMultipartFile("file", "location.csv", "text/csv", "a,b".getBytes());
        assertThrows(BusinessException.class, () -> service.preview(file));
    }

    @Test
    void rejectsNamesTooLongForReportedPositionColumns() throws Exception {
        MockMultipartFile file = workbook(List.<String[]>of(
                new String[] {"1", "可旺", "A01", "人".repeat(151), "地".repeat(256)}), false);

        DeviceLocationPreviewView result = service.preview(file);

        assertEquals(1, result.getErrorRows());
        assertEquals(2, result.getRows().get(0).getIssues().stream()
                .filter(issue -> "VALUE_TOO_LONG".equals(issue.getCode())).count());
    }

    @Test
    void generatedTemplateCanBePreviewedAsAnEmptyLedger() throws Exception {
        byte[] bytes = service.createTemplate();

        DeviceLocationPreviewView result = service.preview(new MockMultipartFile("file", "template.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes));

        assertEquals("工作表1", result.getSheetName());
        assertEquals(0, result.getRecordCount());
        assertEquals(0, result.getSkippedBlankRows());
        assertEquals(0, result.getErrorRows());
        try (XSSFWorkbook workbook = new XSSFWorkbook(new java.io.ByteArrayInputStream(bytes))) {
            assertEquals(1, workbook.getNumberOfSheets());
            assertEquals("工作表1", workbook.getSheetName(0));
            List<String> headers = new ArrayList<>();
            for (int column = 0; column < 5; column++) {
                headers.add(workbook.getSheetAt(0).getRow(1).getCell(column).getStringCellValue());
            }
            assertEquals(List.of("序号", "产品名称", "编号", "管理人员", "存放位置"), headers);
        }
    }

    @Test
    void headerMismatchNamesTheExpectedColumns() throws Exception {
        MockMultipartFile file = workbook(List.<String[]>of(), false,
                "设备编号", "物资名称", "设备状态", "仓库名称", "存放位置");

        BusinessException error = assertThrows(BusinessException.class, () -> service.preview(file));

        assertEquals("Excel第2行表头与教具位置模板不一致，应为：序号、产品名称、编号、管理人员、存放位置",
                error.getMessage());
    }

    private MockMultipartFile workbook(List<String[]> records, boolean wrongSheet) throws IOException {
        return workbook(records, wrongSheet, "序号", "产品名称", "编号", "管理人员", "存放位置");
    }

    private MockMultipartFile workbook(List<String[]> records, boolean wrongSheet, String... headers) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet(wrongSheet ? "其他" : "工作表1");
            var title = sheet.createRow(0);
            title.createCell(0).setCellValue("教具位置台账");
            var header = sheet.createRow(1);
            for (int i = 0; i < headers.length; i++) header.createCell(i).setCellValue(headers[i]);
            int rowNumber = 2;
            for (String[] record : records) {
                if (record == null) {
                    rowNumber++;
                    continue;
                }
                var row = sheet.createRow(rowNumber++);
                for (int i = 0; i < record.length; i++) {
                    if (i == 2 && "12".equals(record[i])) row.createCell(i).setCellValue(12);
                    else row.createCell(i).setCellValue(record[i]);
                }
            }
            workbook.write(output);
            return new MockMultipartFile("file", "location.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", output.toByteArray());
        }
    }
}
