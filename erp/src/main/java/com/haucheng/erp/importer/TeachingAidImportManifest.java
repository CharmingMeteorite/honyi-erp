package com.haucheng.erp.importer;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 弘毅教具外部清单。清单是导入的唯一数据源，Excel 行号、原始编号和原始学校/保管人
 * 均保留在此对象中，后续报告和审计表不得只保存规范化后的值。
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class TeachingAidImportManifest {
    private Source source = new Source();
    private Summary summary = new Summary();
    private Plan plan = new Plan();
    private List<UserSpec> users = new ArrayList<>();
    private List<School> schools = new ArrayList<>();
    private List<Device> devices = new ArrayList<>();

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Source {
        private String path;
        private String sha256;
        private int rows;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Summary {
        private int totalDevices;
        private int schools;
        private int importDevices;
        private int holdDevices;
        private int pilotDevices;
        private int managers;
        private int placeholderManagerDevices;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Plan {
        private DepartmentSpec department = new DepartmentSpec();
        private CategorySpec category = new CategorySpec();
        private BrandSpec brand = new BrandSpec();
        private UnitSpec unit = new UnitSpec();
        private ProductSpec product = new ProductSpec();
        private String pilotSchool;
        private String pilotWarehouseCode;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class DepartmentSpec {
        private String code;
        private String name;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class CategorySpec {
        private String code;
        private String name;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class BrandSpec {
        private String code;
        private String name;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class UnitSpec {
        private String code;
        private String name;
        private Integer precisionScale = 0;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ProductSpec {
        private String code;
        private String name;
        private String model;
        private String specification;
        private Boolean enableQrcode = Boolean.TRUE;
        private String remark;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class UserSpec {
        private String realName;
        private String username;
        private String employeeNo;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class School {
        private String code;
        private String school;
        private String warehouseName;
        private int deviceCount;
        private int importCount;
        private int holdCount;
        private List<String> managers = new ArrayList<>();
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Device {
        private int row;
        private String seq;
        private String schoolCode;
        private String school;
        private String schoolRaw;
        private String warehouseName;
        private String product;
        private String managerRaw;
        private String manager;
        private String codeRaw;
        private String code;
        private String codeStatus;
        @JsonProperty("import")
        private Boolean importable;
        private String batch;
        private String note;

        public boolean isImportable() {
            return Boolean.TRUE.equals(importable);
        }
    }
}
