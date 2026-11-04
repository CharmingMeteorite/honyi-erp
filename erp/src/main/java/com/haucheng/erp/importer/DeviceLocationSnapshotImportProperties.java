package com.haucheng.erp.importer;

import java.time.LocalDate;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@Data
@ConfigurationProperties(prefix = "erp.import.location-snapshot")
public class DeviceLocationSnapshotImportProperties {
    private boolean enabled;
    private String workbook;
    private String sourceSha256;
    private String requestKey;
    private LocalDate snapshotDate;
    private String operatorUsername;
    private boolean authorizeSourceDisplayValues;
}
