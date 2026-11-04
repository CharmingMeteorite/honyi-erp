package com.haucheng.erp.importer;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 对账计划。计划只包含判断结果，不包含写库动作。
 */
@Data
public class TeachingAidImportPlan {
    private MasterDataPlan masterData = new MasterDataPlan();
    private List<SchoolPlan> schools = new ArrayList<>();
    private List<RowPlan> rows = new ArrayList<>();
    private Summary summary = new Summary();
    private List<String> blockers = new ArrayList<>();
    private List<String> warnings = new ArrayList<>();

    @Data
    public static class MasterDataPlan {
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
    public static class SchoolPlan {
        private String schoolCode;
        private String schoolName;
        private String warehouseCode;
        private String warehouseName;
        private String warehouseStatus;
        private Long warehouseId;
        private int importableCount;
        private int heldCount;
        private int newCount;
        private int existingInTargetCount;
        private int existingUnassignedCount;
        private int conflictCount;
        private int unresolvedCustodianCount;
        private String clientRequestId;
        private String openingStatus = "NONE";
        private Long openingId;
        private String message;
    }

    @Data
    public static class RowPlan {
        private int sourceRow;
        private String seq;
        private String schoolCode;
        private String schoolName;
        private String managerName;
        private String sourceCode;
        private String normalizedCode;
        private String batch;
        private String status;
        private String message;
        private boolean importable;
        private boolean includeInOpening;
        private boolean conflict;
        private Long deviceId;
        private Long warehouseId;
        private Long openingId;
        private Long custodianId;
        private Long productId;
        private String finalStatus;
    }

    @Data
    public static class Summary {
        private int totalRows;
        private int importableRows;
        private int heldRows;
        private int pilotRows;
        private int existingDeviceMatches;
        private int existingInTarget;
        private int existingUnassigned;
        private int newCandidates;
        private int conflictRows;
        private int unresolvedCustodianRows;
        private int resolvedCustodianRows;
        private int blankManagerRows;
        private int missingManagerAccounts;
        private int newWarehouses;
        private int existingWarehouses;
        private int warehouseConflicts;
        private int createdDevices;
        private int reusedDevices;
        private int createdOpenings;
        private int completedOpenings;
    }
}
