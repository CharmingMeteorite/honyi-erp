package com.haucheng.erp.entity;

import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Data;

@Data
public class BusinessImportBatch {
    private Long id;
    private String batchNo;
    private String requestKey;
    private String sourceSha256;
    private String templateVersion;
    private LocalDate snapshotDate;
    private Long operatorUserId;
    private String status;
    private Integer totalRows;
    private Integer createRows;
    private Integer skipRows;
    private Integer conflictRows;
    private Integer permissionDeniedRows;
    private Integer dependencyBlockedRows;
    private Integer failedRows;
    private Integer completedRows;
    private Integer problemRows;
    private String errorMessage;
    private LocalDateTime startedAt;
    private LocalDateTime completedAt;
}
