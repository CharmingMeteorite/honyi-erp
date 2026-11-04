package com.haucheng.erp.importer;

import com.haucheng.erp.auth.CurrentUserContext;
import com.haucheng.erp.entity.SysUser;
import com.haucheng.erp.mapper.UserMapper;
import com.haucheng.erp.service.DeviceLocationImportService;
import com.haucheng.erp.service.DeviceLocationPreviewService;
import com.haucheng.erp.vo.CurrentUserView;
import com.haucheng.erp.vo.DeviceLocationPreviewView;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import javax.sql.DataSource;

@Component
@Profile("location-snapshot-import")
@ConditionalOnProperty(prefix = "erp.import.location-snapshot", name = "enabled", havingValue = "true")
@RequiredArgsConstructor
public class DeviceLocationSnapshotImportRunner implements ApplicationRunner {
    private static final String SOURCE_FILE_NAME = "弘毅教具存放位置共享表格.xlsx";
    private static final String SOURCE_SHA256 = "69c1bad10d7a2f1a0ab34fe506a4107d3ccb383fd7bb825b6a68479536b17452";
    private static final String DATABASE_URL = "jdbc:mysql://192.168.1.247:3307/erp";
    private final DeviceLocationSnapshotImportProperties properties;
    private final DeviceLocationPreviewService previewService;
    private final DeviceLocationImportService importService;
    private final UserMapper users;
    private final JdbcTemplate jdbc;
    private final DataSource dataSource;

    @Override
    public void run(ApplicationArguments args) throws Exception {
        validateConfiguration();
        verifyDatabaseTarget();
        verifyMigration();

        Path workbook = Path.of(properties.getWorkbook()).toAbsolutePath().normalize();
        if (!Files.isRegularFile(workbook) || !SOURCE_FILE_NAME.equals(workbook.getFileName().toString())) {
            throw new IllegalStateException("位置快照源文件必须是指定的弘毅教具 Excel 文件");
        }
        DeviceLocationPreviewView source = previewService.preview(workbook);
        if (!SOURCE_SHA256.equals(source.getFileSha256())
                || !SOURCE_SHA256.equals(properties.getSourceSha256().toLowerCase(Locale.ROOT))) {
            throw new IllegalStateException("源文件 SHA-256 与本次授权文件不一致");
        }
        if (source.getRecordCount() != 195 || source.getSkippedBlankRows() != 38) {
            throw new IllegalStateException("源文件有效行或空白行数与已核实台账不一致");
        }

        CurrentUserView operator = requireOperator(properties.getOperatorUsername());
        InventorySnapshot before = readInventorySnapshot();
        CurrentUserContext.set(operator);
        DeviceLocationPreviewView result;
        try {
            DeviceLocationPreviewView reconciled = importService.reconcilePath(workbook, null, null,
                    List.of(), properties.isAuthorizeSourceDisplayValues());
            result = importService.apply(workbook, properties.getSnapshotDate(), reconciled.getFileSha256(),
                    properties.getRequestKey(), properties.isAuthorizeSourceDisplayValues(), operatingSystemUser());
        } finally {
            CurrentUserContext.clear();
        }

        InventorySnapshot after = readInventorySnapshot();
        int auditRows = jdbc.queryForObject("""
                SELECT COUNT(*) FROM imp_teaching_aid_row r
                JOIN imp_teaching_aid_batch b ON b.id=r.batch_id
                WHERE b.request_key=?
                """, Integer.class, properties.getRequestKey());
        int createdWithoutProduct = jdbc.queryForObject("""
                SELECT COUNT(*) FROM imp_teaching_aid_row r
                JOIN imp_teaching_aid_batch b ON b.id=r.batch_id
                JOIN asset_devices d ON d.id=r.device_id
                WHERE b.request_key=? AND r.result_status='CREATED' AND d.product_id IS NULL
                """, Integer.class, properties.getRequestKey());
        boolean inventoryUnchanged = before.equals(after);
        System.out.println("Location snapshot import completed");
        System.out.println("batch=" + result.getBatchNo() + " sourceSha256=" + result.getFileSha256());
        System.out.println("created=" + result.getImportedRows() + " skipped=" + result.getExistingRows()
                + " conflicts=" + result.getConflictRows() + " failed=" + result.getFailedRows()
                + " auditedRows=" + auditRows + " createdWithoutProduct=" + createdWithoutProduct);
        System.out.println("inventoryUnchanged=" + inventoryUnchanged + " stockRows=" + after.stockRows()
                + " ledgerRows=" + after.ledgerRows() + " operator=" + operator.getUsername()
                + " osUser=" + operatingSystemUser());
        if (auditRows != source.getRecordCount() || createdWithoutProduct != result.getImportedRows()
                || !inventoryUnchanged) {
            throw new IllegalStateException("导入后审计、无产品关联设备或库存核对不一致");
        }
    }

    private void validateConfiguration() {
        if (properties.getWorkbook() == null || properties.getWorkbook().isBlank()
                || properties.getSourceSha256() == null || properties.getRequestKey() == null
                || properties.getSnapshotDate() == null || properties.getOperatorUsername() == null
                || properties.getOperatorUsername().isBlank() || !properties.isAuthorizeSourceDisplayValues()) {
            throw new IllegalStateException("一次性位置快照导入参数不完整");
        }
        if (!properties.getSourceSha256().matches("(?i)[0-9a-f]{64}")
                || !properties.getRequestKey().matches("(?i)[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")) {
            throw new IllegalStateException("源文件 SHA-256 或请求 UUID 格式无效");
        }
    }

    private void verifyDatabaseTarget() throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metadata = connection.getMetaData();
            String url = metadata.getURL();
            if (url == null || !(url.equals(DATABASE_URL) || url.startsWith(DATABASE_URL + "?"))) {
                throw new IllegalStateException("导入任务只允许连接 192.168.1.247:3307/erp");
            }
        }
        String database = jdbc.queryForObject("SELECT DATABASE()", String.class);
        if (!"erp".equals(database)) throw new IllegalStateException("当前数据库不是 erp");
    }

    private void verifyMigration() {
        Integer applied = jdbc.queryForObject("""
                SELECT COUNT(*) FROM flyway_schema_history WHERE version='22' AND success=1
                """, Integer.class);
        if (applied == null || applied != 1) {
            throw new IllegalStateException("位置快照导入要求成功执行 Flyway V22");
        }
    }

    private CurrentUserView requireOperator(String username) {
        SysUser user = users.selectByUsername(username);
        if (user == null || !Boolean.TRUE.equals(user.getStatus())) {
            throw new IllegalStateException("指定的 ERP 操作者不存在或已停用");
        }
        List<String> permissions = users.selectPermissions(user.getId());
        String dataScope = users.selectDataScope(user.getId());
        if (!permissions.contains("system.device.create") || !"ALL".equals(dataScope)) {
            throw new IllegalStateException("ERP 操作者必须具备 system.device.create 权限和 ALL 数据范围");
        }
        CurrentUserView view = new CurrentUserView();
        view.setUserId(user.getId());
        view.setUsername(user.getUsername());
        view.setRealName(user.getRealName());
        view.setStatus(user.getStatus());
        view.setPermissions(permissions);
        view.setDataScope(dataScope);
        return view;
    }

    private InventorySnapshot readInventorySnapshot() {
        InventorySnapshot stocks = jdbc.queryForObject("""
                SELECT COUNT(*),COALESCE(SUM(quantity),0),COALESCE(SUM(locked_quantity),0)
                FROM inv_stocks
                """, (row, number) -> new InventorySnapshot(row.getLong(1), row.getBigDecimal(2),
                row.getBigDecimal(3), 0));
        Long ledgers = jdbc.queryForObject("SELECT COUNT(*) FROM inv_stock_ledgers", Long.class);
        return new InventorySnapshot(stocks.stockRows(), stocks.quantity(), stocks.lockedQuantity(), ledgers);
    }

    private String operatingSystemUser() {
        String sudoUser = System.getenv("SUDO_USER");
        String user = sudoUser == null || sudoUser.isBlank() ? System.getProperty("user.name") : sudoUser;
        if (user == null || user.isBlank()) throw new IllegalStateException("无法确定服务器操作系统用户");
        return user;
    }

    private record InventorySnapshot(long stockRows, BigDecimal quantity, BigDecimal lockedQuantity,
                                     long ledgerRows) { }
}
