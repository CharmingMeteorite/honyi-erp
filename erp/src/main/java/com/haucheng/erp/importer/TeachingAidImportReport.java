package com.haucheng.erp.importer;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 可直接写入磁盘和审计表的导入报告。报告包含源行号和原始编号，便于人工复核。
 */
@Data
public class TeachingAidImportReport {
    private String mode;
    private String status;
    private String sourcePath;
    private String sourceSha256;
    private String manifestPath;
    private String batchNo;
    private Long auditBatchId;
    private Integer totalRows;
    private Integer importableRows;
    private Integer heldRows;
    private Integer pilotRows;
    private Integer existingDeviceMatches;
    private Integer existingInTargetWarehouse;
    private Integer existingUnassigned;
    private Integer newCandidates;
    private Integer conflictRows;
    private Integer unresolvedCustodianRows;
    private Integer resolvedCustodianRows;
    private Integer blankManagerRows;
    private Integer missingManagerAccounts;
    private Integer newWarehouses;
    private Integer existingWarehouses;
    private Integer warehouseConflicts;
    private Integer createdDevices;
    private Integer reusedDevices;
    private Integer createdOpenings;
    private Integer completedOpenings;
    private MasterDataReport masterData = new MasterDataReport();
    private List<SchoolReport> schools = new ArrayList<>();
    private List<RowResult> rows = new ArrayList<>();
    private List<String> blockers = new ArrayList<>();
    private List<String> warnings = new ArrayList<>();
    private String startedAt;
    private String completedAt;
    private Boolean rolledBack = Boolean.FALSE;

    @Data
    public static class MasterDataReport {
        private String departmentStatus;
        private Long departmentId;
        private String departmentCode;
        private String departmentName;
        private String categoryStatus;
        private Long categoryId;
        private String categoryCode;
        private String categoryName;
        private String brandStatus;
        private Long brandId;
        private String brandCode;
        private String brandName;
        private String unitStatus;
        private Long unitId;
        private String unitCode;
        private String unitName;
        private String productStatus;
        private Long productId;
        private String productCode;
        private String productName;
        private String productMessage;
    }

    @Data
    public static class SchoolReport {
        private String schoolCode;
        private String schoolName;
        private String warehouseCode;
        private String warehouseName;
        private String warehouseStatus;
        private Long warehouseId;
        private Integer importableCount;
        private Integer heldCount;
        private Integer newCount;
        private Integer existingInTargetCount;
        private Integer existingUnassignedCount;
        private Integer conflictCount;
        private Integer unresolvedCustodianCount;
        private String clientRequestId;
        private String openingStatus;
        private Long openingId;
        private String message;
    }

    @Data
    public static class RowResult {
        private Integer sourceRow;
        private String seq;
        private String schoolCode;
        private String schoolName;
        private String managerName;
        private String sourceCode;
        private String normalizedCode;
        private String batch;
        private String status;
        private String finalStatus;
        private String message;
        private Boolean importable;
        private Boolean includeInOpening;
        private Boolean conflict;
        private Long deviceId;
        private Long warehouseId;
        private Long openingId;
        private Long custodianId;
        private Long productId;
    }
}
