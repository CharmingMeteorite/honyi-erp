package com.haucheng.erp.importer;

import com.haucheng.erp.entity.AssetDevice;
import com.haucheng.erp.entity.InvStock;
import com.haucheng.erp.entity.MdBrand;
import com.haucheng.erp.entity.MdCategory;
import com.haucheng.erp.entity.MdProduct;
import com.haucheng.erp.entity.MdUnit;
import com.haucheng.erp.entity.SysDepartment;
import com.haucheng.erp.entity.SysUser;
import com.haucheng.erp.entity.WhWarehouse;
import lombok.Data;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 只读对账快照。所有查询在事务外完成，不含任何写操作。
 */
@Data
public class TeachingAidSnapshot {
    private SysDepartment departmentByCode;
    private SysDepartment departmentByName;
    private boolean departmentNameAmbiguous;
    private MdCategory categoryByCode;
    private MdCategory categoryByName;
    private boolean categoryNameAmbiguous;
    private MdBrand brandByCode;
    private MdBrand brandByName;
    private boolean brandNameAmbiguous;
    private MdUnit unitByCode;
    private MdUnit unitByName;
    private boolean unitNameAmbiguous;
    private MdProduct productByCode;
    private List<MdProduct> productsByName = new ArrayList<>();
    private Map<String, WhWarehouse> warehouseByCode = new HashMap<>();
    private Map<String, WhWarehouse> warehouseByName = new HashMap<>();
    private Map<String, List<SysUser>> usersByName = new HashMap<>();
    private Map<String, AssetDevice> devicesByCode = new HashMap<>();
    private Map<Long, MdProduct> productsById = new HashMap<>();
    private Map<Long, WhWarehouse> warehousesById = new HashMap<>();
    private Map<String, InvStock> stocksByWarehouseProduct = new HashMap<>();
    private Map<String, Integer> stockDeviceCounts = new HashMap<>();

    public static String stockKey(Long warehouseId, Long productId) {
        return warehouseId + ":" + productId;
    }
}
