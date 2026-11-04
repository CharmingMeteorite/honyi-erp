package com.haucheng.erp.importer;

import com.haucheng.erp.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 读取并严格校验外部清单。任何不满足约束的清单都必须在写库前失败，不能边导入边猜测。
 */
@Component
@RequiredArgsConstructor
public class TeachingAidManifestReader {
    private static final String DEVICE_CODE_PATTERN = "[A-Za-z0-9._-]{1,64}";

    private final ObjectMapper objectMapper;

    public TeachingAidImportManifest read(Path manifestPath) {
        if (manifestPath == null) throw BusinessException.badRequest("请提供导入清单路径");
        Path normalized = manifestPath.toAbsolutePath().normalize();
        if (!Files.isRegularFile(normalized)) throw BusinessException.badRequest("导入清单不存在: " + normalized);
        TeachingAidImportManifest manifest;
        try {
            manifest = objectMapper.readValue(normalized.toFile(), TeachingAidImportManifest.class);
        } catch (RuntimeException ex) {
            throw BusinessException.badRequest("导入清单 JSON 无法解析: " + ex.getMessage());
        }
        validate(manifest, normalized);
        return manifest;
    }

    private void validate(TeachingAidImportManifest manifest, Path manifestPath) {
        if (manifest == null) throw BusinessException.badRequest("导入清单为空");
        TeachingAidImportManifest.Source source = manifest.getSource();
        if (source == null || blank(source.getPath())) throw BusinessException.badRequest("清单缺少 source.path");
        if (source.getSha256() == null || !source.getSha256().matches("(?i)[0-9a-f]{64}")) {
            throw BusinessException.badRequest("清单 source.sha256 不是合法 SHA-256");
        }
        Path sourcePath = Path.of(source.getPath()).toAbsolutePath().normalize();
        if (!Files.isRegularFile(sourcePath)) throw BusinessException.badRequest("清单源 Excel 不存在: " + sourcePath);
        String actualHash = sha256(sourcePath);
        if (!actualHash.equalsIgnoreCase(source.getSha256())) {
            throw BusinessException.badRequest("清单源 Excel 哈希不一致，拒绝导入；清单=" + source.getSha256() + "，实际=" + actualHash);
        }
        if (source.getRows() != manifest.getDevices().size()) {
            throw BusinessException.badRequest("清单 source.rows 与设备行数不一致");
        }

        validatePlan(manifest.getPlan());
        validateUsers(manifest);
        validateSchools(manifest);
        validateDevices(manifest);
        validateSummary(manifest);
        if (manifest.getSummary().getPilotDevices() != countBatch(manifest, "PILOT")) {
            throw BusinessException.badRequest("清单 summary.pilotDevices 与 PILOT 批次数量不一致");
        }
        // manifestPath 只用于错误定位；保留参数避免调用方误以为可以省略路径。
        if (manifestPath == null) throw BusinessException.badRequest("清单路径为空");
    }

    private void validatePlan(TeachingAidImportManifest.Plan plan) {
        if (plan == null) throw BusinessException.badRequest("清单缺少 plan");
        require(plan.getDepartment() == null ? null : plan.getDepartment().getCode(), "plan.department.code");
        require(plan.getDepartment() == null ? null : plan.getDepartment().getName(), "plan.department.name");
        require(plan.getCategory() == null ? null : plan.getCategory().getCode(), "plan.category.code");
        require(plan.getCategory() == null ? null : plan.getCategory().getName(), "plan.category.name");
        require(plan.getBrand() == null ? null : plan.getBrand().getCode(), "plan.brand.code");
        require(plan.getBrand() == null ? null : plan.getBrand().getName(), "plan.brand.name");
        require(plan.getUnit() == null ? null : plan.getUnit().getCode(), "plan.unit.code");
        require(plan.getUnit() == null ? null : plan.getUnit().getName(), "plan.unit.name");
        if (plan.getUnit() == null || plan.getUnit().getPrecisionScale() == null
                || plan.getUnit().getPrecisionScale() < 0 || plan.getUnit().getPrecisionScale() > 8) {
            throw BusinessException.badRequest("plan.unit.precisionScale 必须为 0-8");
        }
        require(plan.getProduct() == null ? null : plan.getProduct().getCode(), "plan.product.code");
        require(plan.getProduct() == null ? null : plan.getProduct().getName(), "plan.product.name");
    }

    private void validateUsers(TeachingAidImportManifest manifest) {
        Set<String> names = new HashSet<>();
        Set<String> usernames = new HashSet<>();
        for (TeachingAidImportManifest.UserSpec user : manifest.getUsers()) {
            if (user == null) throw BusinessException.badRequest("清单 users 存在空行");
            require(user.getRealName(), "users.realName");
            require(user.getUsername(), "users.username");
            require(user.getEmployeeNo(), "users.employeeNo");
            if (!names.add(user.getRealName())) throw BusinessException.badRequest("清单管理员姓名重复: " + user.getRealName());
            if (!usernames.add(user.getUsername().toLowerCase(Locale.ROOT))) {
                throw BusinessException.badRequest("清单管理员账号重复: " + user.getUsername());
            }
        }
    }

    private void validateSchools(TeachingAidImportManifest manifest) {
        if (manifest.getSchools().isEmpty()) throw BusinessException.badRequest("清单 schools 不能为空");
        Set<String> codes = new HashSet<>();
        Set<String> names = new HashSet<>();
        Set<String> warehouses = new HashSet<>();
        Map<String, Integer> deviceCounts = new HashMap<>();
        Map<String, Integer> importCounts = new HashMap<>();
        Map<String, Integer> holdCounts = new HashMap<>();
        for (TeachingAidImportManifest.School school : manifest.getSchools()) {
            if (school == null) throw BusinessException.badRequest("清单 schools 存在空行");
            require(school.getCode(), "schools.code");
            require(school.getSchool(), "schools.school");
            require(school.getWarehouseName(), "schools.warehouseName");
            if (!codes.add(school.getCode().toUpperCase(Locale.ROOT))) {
                throw BusinessException.badRequest("清单学校编码重复: " + school.getCode());
            }
            if (!names.add(school.getSchool())) throw BusinessException.badRequest("清单学校名称重复: " + school.getSchool());
            if (!warehouses.add(school.getWarehouseName())) {
                throw BusinessException.badRequest("清单学校仓库名称重复: " + school.getWarehouseName());
            }
            if (school.getDeviceCount() < 0 || school.getImportCount() < 0 || school.getHoldCount() < 0) {
                throw BusinessException.badRequest("清单学校数量不能为负数: " + school.getCode());
            }
            if (school.getDeviceCount() != school.getImportCount() + school.getHoldCount()) {
                throw BusinessException.badRequest("清单学校设备数不等于可导入数加待核对数: " + school.getCode());
            }
        }
        for (TeachingAidImportManifest.Device device : manifest.getDevices()) {
            deviceCounts.merge(device.getSchoolCode(), 1, Integer::sum);
            if (device.isImportable()) importCounts.merge(device.getSchoolCode(), 1, Integer::sum);
            else holdCounts.merge(device.getSchoolCode(), 1, Integer::sum);
        }
        for (TeachingAidImportManifest.School school : manifest.getSchools()) {
            if (deviceCounts.getOrDefault(school.getCode(), 0) != school.getDeviceCount()) {
                throw BusinessException.badRequest("清单学校设备数与 devices 不一致: " + school.getCode());
            }
            if (importCounts.getOrDefault(school.getCode(), 0) != school.getImportCount()) {
                throw BusinessException.badRequest("清单学校可导入数与 devices 不一致: " + school.getCode());
            }
            if (holdCounts.getOrDefault(school.getCode(), 0) != school.getHoldCount()) {
                throw BusinessException.badRequest("清单学校待核对数与 devices 不一致: " + school.getCode());
            }
        }
    }

    private void validateDevices(TeachingAidImportManifest manifest) {
        if (manifest.getDevices().isEmpty()) throw BusinessException.badRequest("清单 devices 不能为空");
        Set<Integer> rows = new HashSet<>();
        Map<String, Integer> normalizedCodes = new HashMap<>();
        Map<String, TeachingAidImportManifest.School> schools = new HashMap<>();
        for (TeachingAidImportManifest.School school : manifest.getSchools()) {
            schools.put(school.getCode().toUpperCase(Locale.ROOT), school);
        }
        for (TeachingAidImportManifest.Device device : manifest.getDevices()) {
            if (device == null) throw BusinessException.badRequest("清单 devices 存在空行");
            if (device.getRow() <= 0) throw BusinessException.badRequest("清单设备缺少源 Excel 行号");
            if (!rows.add(device.getRow())) throw BusinessException.badRequest("清单源 Excel 行号重复: " + device.getRow());
            require(device.getSchoolCode(), "devices.schoolCode");
            require(device.getSchool(), "devices.school");
            require(device.getCodeRaw(), "devices.codeRaw");
            require(device.getCode(), "devices.code");
            TeachingAidImportManifest.School school = schools.get(device.getSchoolCode().toUpperCase(Locale.ROOT));
            if (school == null) throw BusinessException.badRequest("设备引用了不存在的学校编码: " + device.getSchoolCode());
            if (!school.getSchool().equals(device.getSchool())) {
                throw BusinessException.badRequest("设备学校名称与 schools 不一致，源行 " + device.getRow());
            }
            if (!school.getWarehouseName().equals(device.getWarehouseName())) {
                throw BusinessException.badRequest("设备仓库名称与 schools 不一致，源行 " + device.getRow());
            }
            String normalized = normalizeCode(device.getCodeRaw());
            if (!device.getCode().equals(normalized)) {
                throw BusinessException.badRequest("设备规范化编号与原始编号不一致，源行 " + device.getRow());
            }
            String key = normalized.toUpperCase(Locale.ROOT);
            Integer previous = normalizedCodes.putIfAbsent(key, device.getRow());
            if (previous != null) {
                throw BusinessException.badRequest("清单规范化编号重复: " + normalized + "（源行 " + previous + " 与 " + device.getRow() + "）");
            }
            if (device.isImportable()) {
                if (!normalized.matches(DEVICE_CODE_PATTERN)) {
                    throw BusinessException.badRequest("可导入设备编号不合法，源行 " + device.getRow() + ": " + normalized);
                }
                if (normalized.toUpperCase(Locale.ROOT).startsWith("DEV")
                        || normalized.toUpperCase(Locale.ROOT).startsWith("TMP-")) {
                    throw BusinessException.badRequest("可导入设备编号使用了系统保留前缀，源行 " + device.getRow() + ": " + normalized);
                }
            }
        }
    }

    private void validateSummary(TeachingAidImportManifest manifest) {
        TeachingAidImportManifest.Summary summary = manifest.getSummary();
        if (summary == null) throw BusinessException.badRequest("清单缺少 summary");
        int importable = (int) manifest.getDevices().stream().filter(TeachingAidImportManifest.Device::isImportable).count();
        int held = manifest.getDevices().size() - importable;
        int placeholders = (int) manifest.getDevices().stream()
                .filter(TeachingAidImportManifest.Device::isImportable)
                .filter(d -> blank(d.getManager())).count();
        if (summary.getTotalDevices() != manifest.getDevices().size()) throw BusinessException.badRequest("summary.totalDevices 不一致");
        if (summary.getSchools() != manifest.getSchools().size()) throw BusinessException.badRequest("summary.schools 不一致");
        if (summary.getImportDevices() != importable) throw BusinessException.badRequest("summary.importDevices 不一致");
        if (summary.getHoldDevices() != held) throw BusinessException.badRequest("summary.holdDevices 不一致");
        if (summary.getManagers() != manifest.getUsers().size()) throw BusinessException.badRequest("summary.managers 不一致");
        if (summary.getPlaceholderManagerDevices() != placeholders) {
            throw BusinessException.badRequest("summary.placeholderManagerDevices 不一致");
        }
    }

    private int countBatch(TeachingAidImportManifest manifest, String batch) {
        return (int) manifest.getDevices().stream()
                .filter(d -> batch.equalsIgnoreCase(d.getBatch()))
                .count();
    }

    private String normalizeCode(String value) {
        return value == null ? null : value.replaceAll("\\s+", "").trim();
    }

    private void require(String value, String field) {
        if (blank(value)) throw BusinessException.badRequest("清单缺少 " + field);
    }

    private boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private String sha256(Path file) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(Files.readAllBytes(file));
            StringBuilder result = new StringBuilder(hash.length * 2);
            for (byte b : hash) result.append(String.format("%02x", b));
            return result.toString();
        } catch (Exception ex) {
            throw BusinessException.badRequest("无法计算源 Excel 哈希: " + ex.getMessage());
        }
    }
}
