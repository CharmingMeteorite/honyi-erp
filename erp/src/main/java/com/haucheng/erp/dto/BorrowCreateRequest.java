package com.haucheng.erp.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDate;
import java.util.List;

@Data
public class BorrowCreateRequest {
    @Size(max = 64, message = "请求编号不能超过64个字符")
    private String clientRequestId;
    private Long borrowerUserId;
    @Size(max = 100, message = "借用人不能超过100个字符")
    private String borrowerName;
    @Size(max = 100, message = "借用单位不能超过100个字符")
    private String borrowerOrg;
    @Size(max = 32, message = "联系电话不能超过32个字符")
    private String borrowerPhone;
    private Long departmentId;
    @NotNull(message = "借用日期不能为空")
    private LocalDate borrowDate;
    @NotNull(message = "预计归还日期不能为空")
    private LocalDate expectedReturnDate;
    @Size(max = 500, message = "备注不能超过500个字符")
    private String remark;
    @NotEmpty(message = "请选择借用设备")
    private List<@NotNull Long> deviceIds;
}
