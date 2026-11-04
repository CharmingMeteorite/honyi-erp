package com.haucheng.erp.importer;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@Data
@ConfigurationProperties(prefix = "erp.import.teaching-aid")
public class TeachingAidImportProperties {
    /** 仅 teaching-aid-import profile 显式开启；默认关闭，避免普通启动执行导入。 */
    private boolean enabled = false;
    private String manifest;
    private boolean apply = false;
    private boolean allowUnresolvedCustodian = false;
    private String report;
    private String operatorUsername = "admin";
}
