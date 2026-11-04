package com.haucheng.erp.entity;

import lombok.Data;
import java.time.LocalDateTime;

@Data
public class AssetDeviceHistory {
    private Long id;
    private Long deviceId;
    private String eventType;
    private String fromStatus;
    private String toStatus;
    private Long fromDepartmentId;
    private Long toDepartmentId;
    private Long fromUserId;
    private Long toUserId;
    private Long fromCustodianId;
    private Long toCustodianId;
    private Long fromWarehouseId;
    private Long toWarehouseId;
    private String fromReportedManagerName;
    private String toReportedManagerName;
    private String fromReportedLocationName;
    private String toReportedLocationName;
    private String fromSourceDepartmentName;
    private String toSourceDepartmentName;
    private String fromSourceUserName;
    private String toSourceUserName;
    private String fromSourceCustodianName;
    private String toSourceCustodianName;
    private String businessType;
    private String businessNo;
    private String detail;
    private Long operatorUserId;
    private String requestId;
    private LocalDateTime createdAt;
}
