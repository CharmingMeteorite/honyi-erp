package com.haucheng.erp;

import com.haucheng.erp.auth.CurrentUserContext;
import com.haucheng.erp.dto.BrandRequest;
import com.haucheng.erp.dto.CategoryRequest;
import com.haucheng.erp.dto.DepartmentRequest;
import com.haucheng.erp.dto.ProductRequest;
import com.haucheng.erp.dto.RoleRequest;
import com.haucheng.erp.dto.UnitRequest;
import com.haucheng.erp.dto.WarehouseRequest;
import com.haucheng.erp.entity.SysUser;
import com.haucheng.erp.mapper.UserMapper;
import com.haucheng.erp.service.BrandService;
import com.haucheng.erp.service.CategoryService;
import com.haucheng.erp.service.DepartmentService;
import com.haucheng.erp.service.ProductService;
import com.haucheng.erp.service.RoleService;
import com.haucheng.erp.service.UnitService;
import com.haucheng.erp.service.WarehouseService;
import com.haucheng.erp.vo.CurrentUserView;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "ERP_MYSQL_TEST", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=${DB_URL}", "spring.datasource.username=${DB_USERNAME}",
        "spring.datasource.password=${DB_PASSWORD:}", "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.flyway.enabled=true", "erp.auth.seed-username=", "erp.auth.seed-password=",
        "mybatis.configuration.map-underscore-to-camel-case=true"
})
@Transactional
class AutoCodeMySqlTests {
    @Autowired private UserMapper users;
    @Autowired private WarehouseService warehouses;
    @Autowired private CategoryService categories;
    @Autowired private BrandService brands;
    @Autowired private UnitService units;
    @Autowired private ProductService products;
    @Autowired private DepartmentService departments;
    @Autowired private RoleService roles;

    @BeforeEach
    void setUp() {
        SysUser operator = new SysUser();
        operator.setUsername("AUTO_" + UUID.randomUUID().toString().replace("-", ""));
        operator.setRealName("自动编码测试");
        operator.setPasswordHash("test-hash");
        operator.setStatus(true);
        users.insert(operator);
        CurrentUserView current = new CurrentUserView();
        current.setUserId(operator.getId());
        current.setRoles(List.of("SYSTEM_ADMIN"));
        current.setDataScope("ALL");
        CurrentUserContext.set(current);
    }

    @AfterEach
    void clearContext() {
        CurrentUserContext.clear();
    }

    @Test
    void createsEveryMasterDataRecordWithGeneratedReadableCode() {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 10);

        WarehouseRequest warehouse = new WarehouseRequest();
        warehouse.setWarehouseName("自动仓" + suffix);
        var savedWarehouse = warehouses.create(warehouse);
        assertTrue(savedWarehouse.getWarehouseCode().matches("CK\\d{6,}(?:-\\d+)?"));

        CategoryRequest category = new CategoryRequest();
        category.setCategoryName("自动分类" + suffix);
        var savedCategory = categories.create(category);
        assertTrue(savedCategory.getCategoryCode().matches("FL\\d{6,}(?:-\\d+)?"));

        BrandRequest brand = new BrandRequest();
        brand.setBrandName("自动品牌" + suffix);
        var savedBrand = brands.create(brand);
        assertTrue(savedBrand.getBrandCode().matches("PP\\d{6,}(?:-\\d+)?"));

        UnitRequest unit = new UnitRequest();
        unit.setUnitName("自动单位" + suffix);
        unit.setPrecisionScale(2);
        var savedUnit = units.create(unit);
        assertTrue(savedUnit.getUnitCode().matches("DW\\d{6,}(?:-\\d+)?"));

        ProductRequest product = new ProductRequest();
        product.setProductName("自动物资" + suffix);
        product.setCategoryId(savedCategory.getId());
        product.setBrandId(savedBrand.getId());
        product.setUnitId(savedUnit.getId());
        product.setProductType("QUANTITY");
        var savedProduct = products.create(product);
        assertTrue(savedProduct.getProductCode().matches("WL\\d{6,}(?:-\\d+)?"));

        product.setProductCode("CLIENT_MUST_NOT_CHANGE_CODE");
        product.setProductName("自动物资更新" + suffix);
        assertEquals(savedProduct.getProductCode(), products.update(savedProduct.getId(), product).getProductCode());

        DepartmentRequest department = new DepartmentRequest();
        department.setDepartmentName("自动部门" + suffix);
        var savedDepartment = departments.create(department);
        assertTrue(savedDepartment.getDepartmentCode().matches("BM\\d{6,}(?:-\\d+)?"));

        RoleRequest role = new RoleRequest();
        role.setRoleName("自动角色" + suffix);
        role.setDataScope("SELF");
        var savedRole = roles.create(role);
        assertTrue(savedRole.getRoleCode().matches("JS\\d{6,}(?:-\\d+)?"));
    }
}
