package com.haucheng.erp.vo;

import java.util.ArrayList;
import java.util.List;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Data;

@Data
public class DeviceLocationPreviewView {
    private String fileSha256;
    private String sheetName;
    private int recordCount;
    private int skippedBlankRows;
    private int errorRows;
    private int reviewRows;
    private boolean checkedAgainstErp;
    private boolean importEnabled;
    private String batchNo;
    private LocalDate snapshotDate;
    private Long productId;
    private String productBlockReason;
    private boolean authorizedSourceDisplayValues;
    private int importableRows;
    private int existingRows;
    private int conflictRows;
    private int failedRows;
    private int missingMasterRows;
    private int invalidRows;
    private int suspectRows;
    private int importedRows;
    private List<PreviewRow> rows = new ArrayList<>();

    @Data
    public static class PreviewRow {
        private int excelRow;
        private String rawSequence;
        private String rawProductName;
        private String rawCode;
        private String storedCode;
        private String codeCellType;
        private String candidateCode;
        private String resolvedCode;
        private String confirmationStatus = "NOT_REQUIRED";
        private String confirmationEvidence;
        private Long confirmationOperatorUserId;
        private LocalDateTime confirmationAt;
        private String rawManager;
        private String rawLocation;
        private String productMatchStatus = "NOT_CHECKED";
        private String managerMatchStatus = "NOT_CHECKED";
        private String locationMatchStatus = "NOT_CHECKED";
        private String classification = "NOT_CHECKED";
        private Long matchedDeviceId;
        private String currentManager;
        private String currentLocation;
        private String reason;
        private List<Issue> issues = new ArrayList<>();
    }

    @Data
    public static class Issue {
        private String severity;
        private String field;
        private String code;
        private String message;
        private List<Integer> relatedRows = new ArrayList<>();

        public Issue(String severity, String field, String code, String message) {
            this.severity = severity;
            this.field = field;
            this.code = code;
            this.message = message;
        }
    }
}
