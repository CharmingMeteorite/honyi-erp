package com.haucheng.erp.vo;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class BorrowDeviceOptionView {
    private Long id;
    private String deviceCode;
    private String productName;
    private String warehouseName;
}
