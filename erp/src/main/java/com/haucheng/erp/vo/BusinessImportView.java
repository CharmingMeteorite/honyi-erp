package com.haucheng.erp.vo;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.Data;

@Data
public class BusinessImportView {
    private Long batchId;
    private String batchNo;
    private String requestKey;
    private String status;
    private String fileSha256;
    private String templateVersion;
    private LocalDate snapshotDate;
    private Long operatorUserId;
    private String operatorName;
    private LocalDateTime startedAt;
    private LocalDateTime completedAt;
    private int totalRows;
    private int createRows;
    private int skipRows;
    private int conflictRows;
    private int permissionDeniedRows;
    private int dependencyBlockedRows;
    private int failedRows;
    private int completedRows;
    private int problemRows;
    private boolean importable;
    private boolean rowsTruncated;
    private List<Row> rows = new ArrayList<>();
    private Map<String, SheetSummary> sheets = new LinkedHashMap<>();

    @Data
    public static class Row {
        private String sheetName;
        private int excelRow;
        private String businessType;
        private String businessKey;
        private String objectName;
        private String resultStatus;
        private String message;
        private String targetType;
        private Long targetId;
    }

    @Data
    public static class SheetSummary {
        private int total;
        private int create;
        private int skip;
        private int conflict;
        private int permissionDenied;
        private int dependencyBlocked;
        private int failed;
    }
}
