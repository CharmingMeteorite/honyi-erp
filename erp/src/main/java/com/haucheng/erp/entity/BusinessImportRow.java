package com.haucheng.erp.entity;

import java.time.LocalDateTime;
import lombok.Data;

@Data
public class BusinessImportRow {
    private Long id;
    private Long batchId;
    private String sheetName;
    private Integer excelRow;
    private String businessType;
    private String businessKey;
    private String objectName;
    private String sourceDataJson;
    private String resultStatus;
    private String message;
    private String targetType;
    private Long targetId;
    private LocalDateTime createdAt;
}
