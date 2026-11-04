package com.haucheng.erp.importer;

import com.haucheng.erp.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TeachingAidManifestReaderTest {
    @TempDir
    Path tempDir;

    private final TeachingAidManifestReader reader = new TeachingAidManifestReader(new ObjectMapper());

    @Test
    void validManifestLoadsAndPreservesSourceRows() throws Exception {
        Path source = tempDir.resolve("source.xlsx");
        Files.writeString(source, "excel-content", StandardCharsets.UTF_8);
        String hash = sha256(source);
        Path manifest = writeManifest(source, hash, 3, 2, 1, 1, 0, """
                %s,
                %s,
                %s
                """.formatted(device(3, "1", "A001", "A001", true, "PILOT", ""),
                device(4, "2", "A002", "A002", true, "SAFE", ""),
                heldDevice(5, "3", "2E 99", "2E99", "编号中间有空格")));

        TeachingAidImportManifest loaded = reader.read(manifest);

        assertEquals(3, loaded.getDevices().size());
        assertEquals(2, loaded.getDevices().stream().filter(TeachingAidImportManifest.Device::isImportable).count());
        assertEquals(3, loaded.getDevices().get(0).getRow());
        assertEquals("2E 99", loaded.getDevices().get(2).getCodeRaw());
        assertEquals("2E99", loaded.getDevices().get(2).getCode());
        assertFalse(loaded.getDevices().get(2).isImportable());
        assertEquals(hash, loaded.getSource().getSha256());
    }

    @Test
    void hashMismatchIsRejected() throws Exception {
        Path source = tempDir.resolve("source.xlsx");
        Files.writeString(source, "excel-content", StandardCharsets.UTF_8);
        Path manifest = writeManifest(source, "0".repeat(64), 1, 1, 0, 1, 0, device(3, "1", "A001", "A001", true, "PILOT", ""));

        BusinessException ex = assertThrows(BusinessException.class, () -> reader.read(manifest));
        assertTrue(ex.getMessage().contains("哈希"));
    }

    @Test
    void duplicateNormalizedCodeIsRejectedEvenAcrossHeldRows() throws Exception {
        Path source = tempDir.resolve("source.xlsx");
        Files.writeString(source, "excel-content", StandardCharsets.UTF_8);
        Path manifest = writeManifest(source, sha256(source), 2, 2, 0, 1, 0, """
                %s,
                %s
                """.formatted(device(3, "1", "A001", "A001", true, "PILOT", ""),
                device(4, "2", "A 001", "A001", true, "SAFE", "")));

        BusinessException ex = assertThrows(BusinessException.class, () -> reader.read(manifest));
        assertTrue(ex.getMessage().contains("重复"));
    }

    @Test
    void reservedCodePrefixIsRejected() throws Exception {
        Path source = tempDir.resolve("source.xlsx");
        Files.writeString(source, "excel-content", StandardCharsets.UTF_8);
        Path manifest = writeManifest(source, sha256(source), 1, 1, 0, 1, 0,
                device(3, "1", "DEV-001", "DEV-001", true, "PILOT", ""));

        BusinessException ex = assertThrows(BusinessException.class, () -> reader.read(manifest));
        assertTrue(ex.getMessage().contains("保留前缀"));
    }

    private Path writeManifest(Path source, String hash, int rows, int importCount, int holdCount,
                               int pilot, int placeholders, String devices) throws Exception {
        String json = """
                {
                  "source": {"path": "%s", "sha256": "%s", "rows": %d},
                  "summary": {"totalDevices": %d, "schools": 1, "importDevices": %d,
                              "holdDevices": %d, "pilotDevices": %d, "managers": 1,
                              "placeholderManagerDevices": %d},
                  "plan": {
                    "department": {"code": "DEPT-JG", "name": "教具管理部"},
                    "category": {"code": "CAT-JG", "name": "教具"},
                    "brand": {"code": "BRAND-KW", "name": "可旺"},
                    "unit": {"code": "UNIT-TAI", "name": "台", "precisionScale": 0},
                    "product": {"code": "JG-KW-JQG-001", "name": "可旺机器狗", "model": "机器狗", "specification": "测试"},
                    "pilotSchool": "测试学校",
                    "pilotWarehouseCode": "SCH-01"
                  },
                  "users": [{"realName": "张三", "username": "hy_zhangsan", "employeeNo": "HY001"}],
                  "schools": [{"code": "SCH-01", "school": "测试学校", "warehouseName": "学校-测试学校",
                               "deviceCount": %d, "importCount": %d, "holdCount": %d,
                               "managers": ["张三"]}],
                  "devices": [%s]
                }
                """.formatted(source.toAbsolutePath().normalize().toString().replace("\\", "\\\\"), hash,
                rows, rows, importCount, holdCount, pilot, placeholders, rows, importCount, holdCount, devices);
        Path manifest = tempDir.resolve("manifest.json");
        Files.writeString(manifest, json, StandardCharsets.UTF_8);
        return manifest;
    }

    private String device(int row, String seq, String raw, String code, boolean importable, String batch, String note) {
        return """
                {"row": %d, "seq": "%s", "schoolCode": "SCH-01", "school": "测试学校",
                 "schoolRaw": "学校（测试学校）", "warehouseName": "学校-测试学校", "product": "可旺",
                 "managerRaw": "张三", "manager": "张三", "codeRaw": "%s", "code": "%s",
                 "codeStatus": "OK", "import": %s, "batch": "%s", "note": "%s"}
                """.formatted(row, seq, raw, code, importable, batch, note);
    }

    private String heldDevice(int row, String seq, String raw, String code, String note) {
        return """
                {"row": %d, "seq": "%s", "schoolCode": "SCH-01", "school": "测试学校",
                 "schoolRaw": "学校（测试学校）", "warehouseName": "学校-测试学校", "product": "可旺",
                 "managerRaw": "张三", "manager": "张三", "codeRaw": "%s", "code": "%s",
                 "codeStatus": "REVIEW_SPACE", "import": false, "batch": "HOLD", "note": "%s"}
                """.formatted(row, seq, raw, code, note);
    }

    private String sha256(Path file) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
    }
}
