package com.haucheng.erp.vo;

import lombok.Data;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Data
public class BorrowOrderView {
    private Long id;
    private String borrowNo;
    private String clientRequestId;
    private String status;
    private Long version;
    private Long borrowerUserId;
    private String borrowerName;
    private String borrowerOrg;
    private String borrowerPhone;
    private Long departmentId;
    private String departmentName;
    private Long creatorUserId;
    private String creatorName;
    private Long approverUserId;
    private String approverName;
    private LocalDateTime approvedAt;
    private String approverComment;
    private Long executorUserId;
    private String executorName;
    private LocalDateTime executedAt;
    private Long returnedByUserId;
    private String returnedByName;
    private LocalDate borrowDate;
    private LocalDate expectedReturnDate;
    private LocalDate actualReturnDate;
    private Long returnWarehouseId;
    private String returnWarehouseName;
    private String returnRemark;
    private String remark;
    private String rejectReason;
    private String requestId;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private Boolean overdue;
    private Integer deviceCount;
    private List<BorrowItemView> items = new ArrayList<>();

    @Data
    public static class BorrowItemView {
        private Long id;
        private Long deviceId;
        private String deviceCode;
        private String productName;
        private String previousStatus;
        private Long previousWarehouseId;
        private String returnCondition;
        private String returnRemark;
        private LocalDateTime returnedAt;
    }
}
