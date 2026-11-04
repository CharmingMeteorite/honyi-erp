package com.haucheng.erp.service;

import com.haucheng.erp.exception.BusinessException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import static org.junit.jupiter.api.Assertions.*;

class BusinessImportWorkbookServiceTest {
    private final BusinessImportWorkbookService service = new BusinessImportWorkbookService();

    @Test
    void templateContainsAllBusinessSheetsAndHeaders() throws Exception {
        byte[] bytes = service.createTemplate();
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertEquals("1.2", workbook.getSheet("填写说明").getRow(0).getCell(1).getStringCellValue());
            for (String sheetName : new String[] {"部门", "仓库", "物资分类", "品牌", "计量单位", "物资档案", "设备台账", "库存快照"}) {
                assertNotNull(workbook.getSheet(sheetName), sheetName);
            }
            assertEquals("设备编号", workbook.getSheet("设备台账").getRow(0).getCell(0).getStringCellValue());
            assertEquals("管理人员", workbook.getSheet("设备台账").getRow(0).getCell(12).getStringCellValue());
            assertEquals("存放位置", workbook.getSheet("设备台账").getRow(0).getCell(13).getStringCellValue());
            assertTrue(workbook.getSheet("设备台账").getDataValidations().size() >= 1);
            var guide = workbook.getSheet("填写说明");
            boolean optionalListFound = false;
            for (var row : guide) {
                if ("设备台账可不填".equals(row.getCell(0).getStringCellValue())
                        && row.getCell(1).getStringCellValue().contains("固定资产编号")) {
                    optionalListFound = true;
                }
            }
            assertTrue(optionalListFound);
        }
    }

    @Test
    void parsesRowsAndCountsBlankRows() throws Exception {
        var parsed = service.parse(file(template(workbook -> {
            fill(workbook, "部门", new String[] {"", "自动测试部", "", "", "", "0", "启用"});
            workbook.getSheet("部门").createRow(2);
            fill(workbook, "物资档案", new String[] {"", "测试物资", "设备型", "", "自动测试部",
                    "", "测试品牌", "", "台", "", "", "否", "否", "否", "否", "0", "0", "0", "", "启用"});
        })));

        assertEquals(2, parsed.rows().size());
        assertEquals(1, parsed.skippedBlankRows());
        assertEquals("自动测试部", parsed.rows().get(0).value("部门名称"));
        assertEquals("设备型", parsed.rows().get(1).value("物资类型"));
        assertEquals(64, parsed.sha256().length());
    }

    @Test
    void acceptsLegacyDeviceHeaderNames() throws Exception {
        var parsed = service.parse(file(template(workbook -> {
            var sheet = workbook.getSheet("设备台账");
            sheet.getRow(0).getCell(12).setCellValue("台账管理人员");
            sheet.getRow(0).getCell(13).setCellValue("台账存放位置");
            var row = sheet.createRow(1);
            row.createCell(0).setCellValue("DEV-001");
            row.createCell(12).setCellValue("张三");
            row.createCell(13).setCellValue("北校区仓库");
        })));

        assertEquals("张三", parsed.rows().get(0).value("管理人员"));
        assertEquals("北校区仓库", parsed.rows().get(0).value("存放位置"));
    }

    @Test
    void rejectsFormulaInAnyBusinessCell() throws Exception {
        MockMultipartFile file = file(template(workbook -> {
            var row = workbook.getSheet("部门").createRow(1);
            row.createCell(0).setCellValue("");
            row.createCell(1).setCellFormula("\"公式部门\"");
            row.createCell(5).setCellValue(0);
            row.createCell(6).setCellValue("启用");
        }));

        BusinessException error = assertThrows(BusinessException.class, () -> service.parse(file));
        assertTrue(error.getMessage().contains("不能使用公式"));
    }

    private byte[] template(java.util.function.Consumer<XSSFWorkbook> filler) throws Exception {
        byte[] source = service.createTemplate();
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(source));
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            filler.accept(workbook);
            workbook.write(output);
            return output.toByteArray();
        }
    }

    private void fill(XSSFWorkbook workbook, String sheetName, String[] values) {
        var row = workbook.getSheet(sheetName).createRow(1);
        for (int i = 0; i < values.length; i++) row.createCell(i).setCellValue(values[i]);
    }

    private MockMultipartFile file(byte[] bytes) {
        return new MockMultipartFile("file", "business.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes);
    }
}
