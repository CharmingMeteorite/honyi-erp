package com.haucheng.erp.entity;

import lombok.Data;

import java.time.LocalDateTime;
import java.time.LocalDate;

/**
 * 弘毅教具导入批次审计。一次 apply 对应一条批次记录。
 */
@Data
public class TeachingAidImportBatch {
    private Long id;
    private String batchNo;
    private String requestKey;
    private LocalDate snapshotDate;
    private String snapshotScope;
    private Long productId;
    private String productConfirmationRef;
    private Boolean authorizedSourceDisplayValues;
    private String sourcePath;
    private String sourceSha256;
    private String mode;
    private String status;
    private Integer totalRows;
    private Integer importableRows;
    private Integer heldRows;
    private Integer existingRows;
    private Integer newRows;
    private Integer conflictRows;
    private Integer failedRows;
    private Integer createdDevices;
    private Integer reusedDevices;
    private Integer createdOpenings;
    private Integer completedOpenings;
    private Long operatorUserId;
    private String operatorOsUser;
    private String reportJson;
    private String errorMessage;
    private LocalDateTime startedAt;
    private LocalDateTime completedAt;
}
