package com.haucheng.erp.entity;

import lombok.Data;
import java.time.LocalDateTime;

@Data
public class AssetBorrowItem {
    private Long id;
    private Long orderId;
    private Long deviceId;
    private String deviceCode;
    private String productName;
    private String previousStatus;
    private Long previousWarehouseId;
    private Long previousDepartmentId;
    private Long previousUserId;
    private Long previousCustodianId;
    private String returnCondition;
    private String returnRemark;
    private LocalDateTime returnedAt;
    private LocalDateTime createdAt;
}
