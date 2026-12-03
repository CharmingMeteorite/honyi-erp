package com.haucheng.erp.entity;

import lombok.Data;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
public class AssetBorrowOrder {
    private Long id;
    private String borrowNo;
    private String clientRequestId;
    private String status;
    private Long borrowerUserId;
    private String borrowerName;
    private String borrowerOrg;
    private String borrowerPhone;
    private Long departmentId;
    private Long creatorUserId;
    private Long approverUserId;
    private LocalDateTime approvedAt;
    private String approverComment;
    private Long executorUserId;
    private LocalDateTime executedAt;
    private Long returnedByUserId;
    private LocalDate borrowDate;
    private LocalDate expectedReturnDate;
    private LocalDate actualReturnDate;
    private Long returnWarehouseId;
    private String returnRemark;
    private String remark;
    private String rejectReason;
    private String requestId;
    private Integer version;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
