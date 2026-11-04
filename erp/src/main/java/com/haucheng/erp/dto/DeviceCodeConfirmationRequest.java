package com.haucheng.erp.dto;

import lombok.Data;

@Data
public class DeviceCodeConfirmationRequest {
    private Integer excelRow;
    private String rawCode;
    private String storedCode;
    private String codeCellType;
    private String status;
    private String confirmedCode;
    private String evidence;
    private boolean useAuthorizedSourceDisplayValues;
}
