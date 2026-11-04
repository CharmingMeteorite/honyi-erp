package com.haucheng.erp.vo;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import lombok.Data;

@Data
public class InventoryStockImportPreviewView {
    private String fileSha256;
    private String warehouseCode;
    private String warehouseName;
    private int rowCount;
    private int skippedBlankRows;
    private int errorCount;
    private boolean importable;
    private List<Row> rows = new ArrayList<>();
    private List<RowError> errors = new ArrayList<>();

    @Data
    public static class Row {
        private int excelRow;
        private String productCode;
        private String productName;
        private String productType;
        private String unitName;
        private BigDecimal quantity;
        private int deviceCount;
    }

    @Data
    public static class RowError {
        private int excelRow;
        private String message;

        public RowError(int excelRow, String message) {
            this.excelRow = excelRow;
            this.message = message;
        }
    }
}
