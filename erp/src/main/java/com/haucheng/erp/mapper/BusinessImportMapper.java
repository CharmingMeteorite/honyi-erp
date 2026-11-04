package com.haucheng.erp.mapper;

import com.haucheng.erp.common.Pagination;
import com.haucheng.erp.entity.BusinessImportBatch;
import com.haucheng.erp.entity.BusinessImportRow;
import com.haucheng.erp.vo.BusinessImportView;
import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface BusinessImportMapper {
    @Insert("""
            INSERT INTO imp_business_batch(
                batch_no,request_key,source_sha256,template_version,snapshot_date,operator_user_id,status,
                total_rows,create_rows,skip_rows,conflict_rows,permission_denied_rows,
                dependency_blocked_rows,failed_rows,completed_rows
            ) VALUES(
                #{batchNo},#{requestKey},#{sourceSha256},#{templateVersion},#{snapshotDate},#{operatorUserId},#{status},
                #{totalRows},#{createRows},#{skipRows},#{conflictRows},#{permissionDeniedRows},
                #{dependencyBlockedRows},#{failedRows},#{completedRows}
            )
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertBatch(BusinessImportBatch batch);

    @Select("SELECT * FROM imp_business_batch WHERE request_key=#{requestKey}")
    BusinessImportBatch selectByRequestKey(@Param("requestKey") String requestKey);

    @Select("""
            SELECT b.*,u.real_name operator_name
            FROM imp_business_batch b LEFT JOIN sys_user u ON u.id=b.operator_user_id
            WHERE b.id=#{id}
            """)
    BusinessImportView selectViewById(@Param("id") Long id);

    @Select("""
            <script>
            SELECT b.*,u.real_name operator_name
            FROM imp_business_batch b LEFT JOIN sys_user u ON u.id=b.operator_user_id
            <where>
              <if test='operatorUserId!=null'>AND b.operator_user_id=#{operatorUserId}</if>
              <if test='keyword!=null'>AND (b.batch_no LIKE CONCAT('%',#{keyword},'%') OR b.source_sha256 LIKE CONCAT('%',#{keyword},'%'))</if>
            </where>
            ORDER BY b.id DESC LIMIT #{pagination.size} OFFSET #{pagination.offset}
            </script>
            """)
    List<BusinessImportView> selectPage(@Param("operatorUserId") Long operatorUserId,
                                        @Param("keyword") String keyword,
                                        @Param("pagination") Pagination pagination);

    @Select("""
            <script>
            SELECT COUNT(*) FROM imp_business_batch b
            <where>
              <if test='operatorUserId!=null'>AND b.operator_user_id=#{operatorUserId}</if>
              <if test='keyword!=null'>AND (b.batch_no LIKE CONCAT('%',#{keyword},'%') OR b.source_sha256 LIKE CONCAT('%',#{keyword},'%'))</if>
            </where>
            </script>
            """)
    long count(@Param("operatorUserId") Long operatorUserId, @Param("keyword") String keyword);

    @Insert("""
            INSERT INTO imp_business_row(
                batch_id,sheet_name,excel_row,business_type,business_key,object_name,
                source_data_json,result_status,message,target_type,target_id
            ) VALUES(
                #{batchId},#{sheetName},#{excelRow},#{businessType},#{businessKey},#{objectName},
                #{sourceDataJson},#{resultStatus},#{message},#{targetType},#{targetId}
            )
            """)
    int insertRow(BusinessImportRow row);

    @Select("""
            SELECT * FROM imp_business_row WHERE batch_id=#{batchId}
            ORDER BY id LIMIT #{limit}
            """)
    List<BusinessImportRow> selectRows(@Param("batchId") Long batchId, @Param("limit") int limit);

    @Select("SELECT COUNT(*) FROM imp_business_row WHERE batch_id=#{batchId}")
    int countRows(@Param("batchId") Long batchId);

    @Select("SELECT * FROM imp_business_row WHERE batch_id=#{batchId} ORDER BY id")
    List<BusinessImportRow> selectAllRows(@Param("batchId") Long batchId);

    @Update("""
            UPDATE imp_business_batch SET
              status=#{status},total_rows=#{totalRows},create_rows=#{createRows},skip_rows=#{skipRows},
              conflict_rows=#{conflictRows},permission_denied_rows=#{permissionDeniedRows},
              dependency_blocked_rows=#{dependencyBlockedRows},failed_rows=#{failedRows},
              completed_rows=#{completedRows},error_message=#{errorMessage},completed_at=CURRENT_TIMESTAMP
            WHERE id=#{id}
            """)
    int completeBatch(BusinessImportBatch batch);
}
