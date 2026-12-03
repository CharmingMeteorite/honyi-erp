package com.haucheng.erp.mapper;

import com.haucheng.erp.common.Pagination;
import com.haucheng.erp.entity.AssetBorrowItem;
import com.haucheng.erp.entity.AssetBorrowOrder;
import com.haucheng.erp.vo.BorrowDeviceOptionView;
import com.haucheng.erp.vo.BorrowOrderView;
import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
public interface BorrowMapper {
    String ORDERS = " asset_borrow_orders ";
    String ITEMS = " asset_borrow_items ";
    String SCOPE = """
            <if test='departmentIds!=null'>AND o.department_id IN
              <foreach collection='departmentIds' item='dep' open='(' separator=',' close=')'>#{dep}</foreach>
            </if>
            <if test='selfUserId!=null'>AND o.creator_user_id=#{selfUserId}</if>
            """;
    String FILTER = """
            <where>
              <if test='status!=null'>AND o.status=#{status}</if>
              <if test='keyword!=null'>AND (o.borrow_no LIKE CONCAT('%',#{keyword},'%')
                OR o.borrower_name LIKE CONCAT('%',#{keyword},'%')
                OR o.borrower_org LIKE CONCAT('%',#{keyword},'%')
                OR EXISTS(SELECT 1 FROM asset_borrow_items i WHERE i.order_id=o.id AND i.device_code LIKE CONCAT('%',#{keyword},'%')))
              </if>
              <if test='overdue!=null and overdue'>AND o.status='BORROWED' AND o.expected_return_date &lt; CURDATE()</if>
            """ + SCOPE + "</where>";
    String VIEW = " SELECT o.*, d.department_name, c.real_name creator_name, a.real_name approver_name, "
            + " e.real_name executor_name, r.real_name returned_by_name, w.warehouse_name return_warehouse_name, "
            + " (SELECT COUNT(*) FROM " + ITEMS + " i WHERE i.order_id=o.id) device_count FROM " + ORDERS + " o "
            + " LEFT JOIN sys_department d ON d.id=o.department_id "
            + " LEFT JOIN sys_user c ON c.id=o.creator_user_id "
            + " LEFT JOIN sys_user a ON a.id=o.approver_user_id "
            + " LEFT JOIN sys_user e ON e.id=o.executor_user_id "
            + " LEFT JOIN sys_user r ON r.id=o.returned_by_user_id "
            + " LEFT JOIN wh_warehouses w ON w.id=o.return_warehouse_id ";

    @Select("SELECT * FROM " + ORDERS + " WHERE id=#{id} FOR UPDATE")
    AssetBorrowOrder selectForUpdate(@Param("id") Long id);

    @Select(VIEW + " WHERE o.id=#{id}")
    BorrowOrderView selectViewById(@Param("id") Long id);

    @Select("<script>" + VIEW + FILTER + " ORDER BY o.id DESC LIMIT #{pagination.size} OFFSET #{pagination.offset}</script>")
    List<BorrowOrderView> selectPage(@Param("status") String status, @Param("keyword") String keyword,
                                     @Param("overdue") Boolean overdue,
                                     @Param("departmentIds") List<Long> departmentIds,
                                     @Param("selfUserId") Long selfUserId,
                                     @Param("pagination") Pagination pagination);

    @Select("<script>SELECT COUNT(*) FROM " + ORDERS + " o " + FILTER + "</script>")
    long count(@Param("status") String status, @Param("keyword") String keyword,
               @Param("overdue") Boolean overdue,
               @Param("departmentIds") List<Long> departmentIds,
               @Param("selfUserId") Long selfUserId);

    @Insert("""
            INSERT INTO asset_borrow_orders
            (borrow_no,client_request_id,status,borrower_user_id,borrower_name,borrower_org,borrower_phone,department_id,
             creator_user_id,approver_user_id,approved_at,approver_comment,borrow_date,expected_return_date,remark,request_id)
            VALUES(#{o.borrowNo},#{o.clientRequestId},#{o.status},#{o.borrowerUserId},#{o.borrowerName},#{o.borrowerOrg},
             #{o.borrowerPhone},#{o.departmentId},#{o.creatorUserId},#{o.approverUserId},#{o.approvedAt},#{o.approverComment},
             #{o.borrowDate},#{o.expectedReturnDate},#{o.remark},#{o.requestId})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "o.id")
    int insert(@Param("o") AssetBorrowOrder order);

    @Update("""
            UPDATE asset_borrow_orders SET version=version+1,status=#{o.status},approver_user_id=#{o.approverUserId},
              approved_at=#{o.approvedAt},approver_comment=#{o.approverComment},executor_user_id=#{o.executorUserId},
              executed_at=#{o.executedAt},returned_by_user_id=#{o.returnedByUserId},actual_return_date=#{o.actualReturnDate},
              return_warehouse_id=#{o.returnWarehouseId},return_remark=#{o.returnRemark},remark=#{o.remark},
              reject_reason=#{o.rejectReason} WHERE id=#{o.id} AND version=#{o.version}
            """)
    int update(@Param("o") AssetBorrowOrder order);

    @Insert("""
            INSERT INTO asset_borrow_items
            (order_id,device_id,device_code,product_name,previous_status,previous_warehouse_id,previous_department_id,
             previous_user_id,previous_custodian_id)
            VALUES(#{i.orderId},#{i.deviceId},#{i.deviceCode},#{i.productName},#{i.previousStatus},#{i.previousWarehouseId},
             #{i.previousDepartmentId},#{i.previousUserId},#{i.previousCustodianId})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "i.id")
    int insertItem(@Param("i") AssetBorrowItem item);

    @Select("SELECT * FROM " + ITEMS + " WHERE order_id=#{orderId} ORDER BY id")
    List<AssetBorrowItem> selectItems(@Param("orderId") Long orderId);

    @Update("""
            UPDATE asset_borrow_items SET return_condition=#{condition},return_remark=#{remark},returned_at=CURRENT_TIMESTAMP
            WHERE order_id=#{orderId} AND device_id=#{deviceId}
            """)
    int updateItemReturn(@Param("orderId") Long orderId, @Param("deviceId") Long deviceId,
                         @Param("condition") String condition, @Param("remark") String remark);

    @Select("""
            <script>
            SELECT d.id, d.device_code, p.product_name, w.warehouse_name
            FROM asset_devices d
            LEFT JOIN md_products p ON p.id=d.product_id
            LEFT JOIN wh_warehouses w ON w.id=d.warehouse_id
            WHERE d.status='IN_STOCK'
            <if test='keyword!=null'>AND (d.device_code LIKE CONCAT('%',#{keyword},'%') OR p.product_name LIKE CONCAT('%',#{keyword},'%'))</if>
            ORDER BY d.id DESC LIMIT #{limit}
            </script>
            """)
    List<BorrowDeviceOptionView> selectAvailableDevices(@Param("keyword") String keyword, @Param("limit") int limit);

    @Select("""
            SELECT COUNT(*) FROM asset_borrow_items i JOIN asset_borrow_orders o ON o.id=i.order_id
            WHERE i.device_id=#{deviceId} AND o.status IN ('PENDING','APPROVED','BORROWED')
            """)
    int countOpenBorrow(@Param("deviceId") Long deviceId);

    @Update("UPDATE asset_devices SET version=version+1,status='BORROWED',warehouse_id=NULL WHERE id=#{id} AND status='IN_STOCK'")
    int borrowDevice(@Param("id") Long id);

    @Update("UPDATE asset_devices SET version=version+1,status='IN_STOCK',warehouse_id=#{warehouseId} WHERE id=#{id} AND status='BORROWED'")
    int returnToWarehouse(@Param("id") Long id, @Param("warehouseId") Long warehouseId);

    @Update("UPDATE asset_devices SET version=version+1,status='MISSING',warehouse_id=NULL WHERE id=#{id} AND status='BORROWED'")
    int markMissing(@Param("id") Long id);
}
