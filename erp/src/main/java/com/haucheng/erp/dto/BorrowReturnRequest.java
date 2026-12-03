package com.haucheng.erp.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDate;
import java.util.List;

@Data
public class BorrowReturnRequest {
    @NotNull(message = "请刷新单据版本")
    private Long version;
    @NotNull(message = "归还日期不能为空")
    private LocalDate actualReturnDate;
    private Long warehouseId;
    @Size(max = 500, message = "归还备注不能超过500个字符")
    private String remark;
    @NotEmpty(message = "请确认归还设备")
    private List<ReturnItem> items;

    @Data
    public static class ReturnItem {
        @NotNull(message = "归还设备不能为空")
        private Long deviceId;
        @NotBlank(message = "请选择设备状况")
        @Pattern(regexp = "NORMAL|DAMAGED|MISSING", message = "设备状况不正确")
        private String condition;
        @Size(max = 255, message = "设备备注不能超过255个字符")
        private String remark;
    }
}
