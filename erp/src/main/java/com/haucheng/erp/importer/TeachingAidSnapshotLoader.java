package com.haucheng.erp.importer;

import com.haucheng.erp.entity.AssetDevice;
import com.haucheng.erp.entity.InvStock;
import com.haucheng.erp.entity.MdProduct;
import com.haucheng.erp.entity.SysUser;
import com.haucheng.erp.entity.WhWarehouse;
import com.haucheng.erp.mapper.AssetDeviceMapper;
import com.haucheng.erp.mapper.BrandMapper;
import com.haucheng.erp.mapper.CategoryMapper;
import com.haucheng.erp.mapper.DepartmentMapper;
import com.haucheng.erp.mapper.ProductMapper;
import com.haucheng.erp.mapper.StockMapper;
import com.haucheng.erp.mapper.UnitMapper;
import com.haucheng.erp.mapper.UserMapper;
import com.haucheng.erp.mapper.WarehouseMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 只读加载对账所需的现有主数据、设备、用户和库存快照。
 */
@Component
@RequiredArgsConstructor
public class TeachingAidSnapshotLoader {
    private final DepartmentMapper departments;
    private final CategoryMapper categories;
    private final BrandMapper brands;
    private final UnitMapper units;
    private final ProductMapper products;
    private final WarehouseMapper warehouses;
    private final UserMapper users;
    private final AssetDeviceMapper devices;
    private final StockMapper stocks;

    public TeachingAidSnapshot load(TeachingAidImportManifest manifest) {
        TeachingAidSnapshot snapshot = new TeachingAidSnapshot();
        TeachingAidImportManifest.Plan plan = manifest.getPlan();
        snapshot.setDepartmentByCode(departments.selectByCode(plan.getDepartment().getCode()));
        List<com.haucheng.erp.entity.SysDepartment> departmentsByName =
                departments.selectByName(plan.getDepartment().getName());
        snapshot.setDepartmentNameAmbiguous(departmentsByName.size() > 1);
        snapshot.setDepartmentByName(departmentsByName.isEmpty() ? null : departmentsByName.get(0));
        snapshot.setCategoryByCode(categories.selectByCode(plan.getCategory().getCode()));
        List<com.haucheng.erp.entity.MdCategory> categoriesByName = categories.selectByName(plan.getCategory().getName());
        snapshot.setCategoryNameAmbiguous(categoriesByName.size() > 1);
        snapshot.setCategoryByName(categoriesByName.isEmpty() ? null : categoriesByName.get(0));
        snapshot.setBrandByCode(brands.selectByCode(plan.getBrand().getCode()));
        List<com.haucheng.erp.entity.MdBrand> brandsByName = brands.selectByName(plan.getBrand().getName());
        snapshot.setBrandNameAmbiguous(brandsByName.size() > 1);
        snapshot.setBrandByName(brandsByName.isEmpty() ? null : brandsByName.get(0));
        snapshot.setUnitByCode(units.selectByCode(plan.getUnit().getCode()));
        List<com.haucheng.erp.entity.MdUnit> unitsByName = units.selectByName(plan.getUnit().getName());
        snapshot.setUnitNameAmbiguous(unitsByName.size() > 1);
        snapshot.setUnitByName(unitsByName.isEmpty() ? null : unitsByName.get(0));
        snapshot.setProductByCode(products.selectByCodeExact(plan.getProduct().getCode()));
        snapshot.setProductsByName(products.selectByNameExact(plan.getProduct().getName()));

        for (TeachingAidImportManifest.School school : manifest.getSchools()) {
            WhWarehouse byCode = warehouses.selectByCode(school.getCode(), null);
            WhWarehouse byName = warehouses.selectByName(school.getWarehouseName(), null);
            if (byCode != null) snapshot.getWarehouseByCode().put(school.getCode().toUpperCase(Locale.ROOT), byCode);
            if (byName != null) snapshot.getWarehouseByName().put(school.getWarehouseName(), byName);
        }

        Set<String> managerNames = new LinkedHashSet<>();
        for (TeachingAidImportManifest.Device device : manifest.getDevices()) {
            if (device.isImportable() && device.getManager() != null && !device.getManager().isBlank()) {
                managerNames.add(device.getManager());
            }
        }
        for (String name : managerNames) {
            snapshot.getUsersByName().put(name, users.selectByRealName(name));
        }

        Set<String> codes = new LinkedHashSet<>();
        for (TeachingAidImportManifest.Device device : manifest.getDevices()) {
            if (device.isImportable()) codes.add(device.getCode());
        }
        if (!codes.isEmpty()) {
            for (AssetDevice device : devices.selectByCodes(List.copyOf(codes))) {
                snapshot.getDevicesByCode().put(device.getDeviceCode().toUpperCase(Locale.ROOT), device);
            }
        }

        Set<Long> productIds = new HashSet<>();
        Set<Long> warehouseIds = new HashSet<>();
        for (AssetDevice device : snapshot.getDevicesByCode().values()) {
            if (device.getProductId() != null) productIds.add(device.getProductId());
            if (device.getWarehouseId() != null) warehouseIds.add(device.getWarehouseId());
        }
        for (Long productId : productIds) {
            MdProduct product = products.selectById(productId);
            if (product != null) snapshot.getProductsById().put(productId, product);
        }
        for (Long warehouseId : warehouseIds) {
            WhWarehouse warehouse = warehouses.selectById(warehouseId);
            if (warehouse != null) snapshot.getWarehousesById().put(warehouseId, warehouse);
        }

        Long productId = targetProductId(snapshot);
        if (productId != null) {
            Set<String> stockKeys = new HashSet<>();
            for (TeachingAidImportManifest.School school : manifest.getSchools()) {
                Long warehouseId = targetWarehouseId(snapshot, school);
                if (warehouseId == null) continue;
                String key = TeachingAidSnapshot.stockKey(warehouseId, productId);
                if (!stockKeys.add(key)) continue;
                InvStock stock = stocks.selectByWarehouseAndProduct(warehouseId, productId);
                if (stock != null) snapshot.getStocksByWarehouseProduct().put(key, stock);
                snapshot.getStockDeviceCounts().put(key,
                        devices.countStockByWarehouseProduct(warehouseId, productId));
            }
        }
        return snapshot;
    }

    private Long targetProductId(TeachingAidSnapshot snapshot) {
        MdProduct byCode = snapshot.getProductByCode();
        if (byCode != null) return byCode.getId();
        List<MdProduct> byName = snapshot.getProductsByName();
        return byName.size() == 1 ? byName.get(0).getId() : null;
    }

    private Long targetWarehouseId(TeachingAidSnapshot snapshot, TeachingAidImportManifest.School school) {
        WhWarehouse byCode = snapshot.getWarehouseByCode().get(school.getCode().toUpperCase(Locale.ROOT));
        WhWarehouse byName = snapshot.getWarehouseByName().get(school.getWarehouseName());
        if (byCode != null && byName != null) {
            return byCode.getId().equals(byName.getId()) ? byCode.getId() : null;
        }
        return byCode != null ? byCode.getId() : byName != null ? byName.getId() : null;
    }
}
