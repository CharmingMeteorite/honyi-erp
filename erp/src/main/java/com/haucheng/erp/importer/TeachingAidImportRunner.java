package com.haucheng.erp.importer;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 管理命令行入口。默认 dry-run，只有显式 apply=true 才写库。
 * 生产启动时该 runner 因 enabled=false 不会执行。
 */
@Component
@Profile("!location-snapshot-import")
@RequiredArgsConstructor
public class TeachingAidImportRunner implements ApplicationRunner {
    private final TeachingAidImportProperties properties;
    private final TeachingAidImportService importService;
    private final ObjectMapper objectMapper;

    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (!properties.isEnabled()) return;
        if (properties.getManifest() == null || properties.getManifest().isBlank()) {
            throw new IllegalArgumentException("缺少 --erp.import.teaching-aid.manifest 清单路径");
        }
        Path manifest = Path.of(properties.getManifest());
        TeachingAidImportReport report;
        try {
            report = importService.preview(manifest);
        } catch (TeachingAidImportException ex) {
            writeReport(ex.getReport());
            printSummary(ex.getReport());
            throw ex;
        } catch (RuntimeException ex) {
            System.err.println("读取或对账失败: " + ex.getMessage());
            throw ex;
        }
        writeReport(report);
        printSummary(report);
        if (!report.getBlockers().isEmpty()) {
            throw new IllegalStateException("对账存在阻塞冲突，已停止；详见报告 " + reportPath());
        }
        if (!properties.isApply()) return;

        try {
            report = importService.apply(manifest, properties.isAllowUnresolvedCustodian());
            writeReport(report);
            printSummary(report);
        } catch (TeachingAidImportException ex) {
            writeReport(ex.getReport());
            printSummary(ex.getReport());
            throw ex;
        }
    }

    private void writeReport(TeachingAidImportReport report) throws Exception {
        if (report == null) return;
        Path path = reportPath();
        if (path.getParent() != null) Files.createDirectories(path.getParent());
        objectMapper.writerWithDefaultPrettyPrinter().writeValue(path.toFile(), report);
    }

    private Path reportPath() {
        String configured = properties.getReport();
        if (configured == null || configured.isBlank()) configured = "teaching-aid-import-report.json";
        return Path.of(configured).toAbsolutePath().normalize();
    }

    private void printSummary(TeachingAidImportReport report) {
        if (report == null) return;
        System.out.println("弘毅教具导入报告");
        System.out.println("模式: " + report.getMode() + "，状态: " + report.getStatus()
                + "，源哈希: " + report.getSourceSha256());
        System.out.println("总行数: " + report.getTotalRows() + "，可导入: " + report.getImportableRows()
                + "，待核对: " + report.getHeldRows() + "，试点: " + report.getPilotRows());
        System.out.println("现有设备精确匹配: " + report.getExistingDeviceMatches()
                + "（目标仓库 " + report.getExistingInTargetWarehouse()
                + "，未归属仓库 " + report.getExistingUnassigned() + "）");
        System.out.println("新增候选: " + report.getNewCandidates() + "，冲突行: " + report.getConflictRows()
                + "，保管人未解析: " + report.getUnresolvedCustodianRows()
                + "，缺账号: " + report.getMissingManagerAccounts());
        System.out.println("已创建设备: " + report.getCreatedDevices() + "，复用设备: " + report.getReusedDevices()
                + "，新建期初单: " + report.getCreatedOpenings() + "，完成期初单: " + report.getCompletedOpenings());
        if (!report.getBlockers().isEmpty()) {
            System.out.println("阻塞项:");
            report.getBlockers().forEach(item -> System.out.println("  - " + item));
        }
        if (!report.getWarnings().isEmpty()) {
            System.out.println("警告项:");
            report.getWarnings().forEach(item -> System.out.println("  - " + item));
        }
        System.out.println("报告文件: " + reportPath());
    }
}
