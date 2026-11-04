package com.haucheng.erp.mapper;

import com.haucheng.erp.entity.TeachingAidImportBatch;
import com.haucheng.erp.importer.TeachingAidImportReport;
import com.haucheng.erp.vo.DeviceLocationPreviewView.PreviewRow;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface TeachingAidAuditMapper {
    @Select("SELECT * FROM imp_teaching_aid_batch WHERE request_key=#{requestKey}")
    TeachingAidImportBatch selectByRequestKey(@Param("requestKey") String requestKey);

    @Insert("""
            INSERT INTO imp_teaching_aid_batch
            (batch_no,request_key,source_sha256,mode,status,total_rows,importable_rows,held_rows,
             existing_rows,new_rows,conflict_rows,created_devices,reused_devices,created_openings,
             completed_openings,operator_user_id,operator_os_user,snapshot_date,snapshot_scope,product_id,product_confirmation_ref,
             authorized_source_display_values)
            VALUES (#{batchNo},#{requestKey},#{sourceSha256},'LOCATION_SNAPSHOT','RUNNING',
                    #{totalRows},#{importableRows},#{heldRows},#{existingRows},#{newRows},
                    #{conflictRows},0,0,0,0,#{operatorUserId},#{operatorOsUser},#{snapshotDate},#{snapshotScope},#{productId},
                    #{productConfirmationRef},#{authorizedSourceDisplayValues})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertSnapshotBatch(TeachingAidImportBatch batch);

    @Insert("""
            INSERT INTO imp_teaching_aid_row
            (batch_id,source_row_no,seq_no,school_name,manager_name,source_code,normalized_code,
             result_status,message,device_id,source_product_name,stored_code,code_cell_type,
             before_manager_name,before_location_name,resolved_code,confirmation_status,
             confirmation_evidence,confirmation_operator_user_id,confirmation_at)
            VALUES (#{batchId},#{row.excelRow},#{row.rawSequence},#{row.rawLocation},#{row.rawManager},
                    #{row.rawCode},LEFT(#{row.candidateCode},64),#{row.classification},#{row.reason},
                    #{row.matchedDeviceId},#{row.rawProductName},#{row.storedCode},#{row.codeCellType},
                    #{row.currentManager},#{row.currentLocation},#{row.resolvedCode},#{row.confirmationStatus},
                    #{row.confirmationEvidence},#{row.confirmationOperatorUserId},#{row.confirmationAt})
            """)
    int insertSnapshotRow(@Param("batchId") Long batchId, @Param("row") PreviewRow row);

    @Update("""
            UPDATE imp_teaching_aid_batch SET status='COMPLETED',created_devices=#{created},
                conflict_rows=#{conflicts},failed_rows=#{failed},
                completed_at=CURRENT_TIMESTAMP WHERE id=#{id} AND status='RUNNING'
            """)
    int completeSnapshot(@Param("id") Long id, @Param("created") int created,
                         @Param("conflicts") int conflicts, @Param("failed") int failed);

    @Select("""
            SELECT source_row_no AS excel_row,seq_no AS raw_sequence,school_name AS raw_location,
                   manager_name AS raw_manager,source_code AS raw_code,normalized_code AS candidate_code,
                   source_product_name AS raw_product_name,stored_code,code_cell_type,resolved_code,
                   confirmation_status,confirmation_evidence,confirmation_operator_user_id,confirmation_at,
                   result_status AS classification,message AS reason,device_id AS matched_device_id,
                   before_manager_name AS current_manager,before_location_name AS current_location
            FROM imp_teaching_aid_row WHERE batch_id=#{batchId} ORDER BY source_row_no
            """)
    List<PreviewRow> selectSnapshotRows(@Param("batchId") Long batchId);
    @Select("""
            SELECT COUNT(*) FROM information_schema.tables
            WHERE table_schema=DATABASE()
              AND table_name IN ('imp_teaching_aid_batch','imp_teaching_aid_row')
            """)
    int countAuditTables();

    @Insert("""
            INSERT INTO imp_teaching_aid_batch(
                batch_no,source_path,source_sha256,mode,status,total_rows,importable_rows,held_rows,
                existing_rows,new_rows,conflict_rows,created_devices,reused_devices,created_openings,
                completed_openings,operator_user_id,report_json,error_message
            ) VALUES(
                #{batchNo},#{sourcePath},#{sourceSha256},#{mode},#{status},#{totalRows},#{importableRows},#{heldRows},
                #{existingRows},#{newRows},#{conflictRows},#{createdDevices},#{reusedDevices},#{createdOpenings},
                #{completedOpenings},#{operatorUserId},#{reportJson},#{errorMessage}
            )
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertBatch(TeachingAidImportBatch batch);

    @Update("""
            UPDATE imp_teaching_aid_batch
            SET status='COMPLETED',created_devices=#{createdDevices},reused_devices=#{reusedDevices},
                created_openings=#{createdOpenings},completed_openings=#{completedOpenings},
                conflict_rows=#{conflictRows},report_json=#{reportJson},error_message=NULL,
                completed_at=CURRENT_TIMESTAMP
            WHERE id=#{id} AND status='RUNNING'
            """)
    int complete(@Param("id") Long id, @Param("createdDevices") int createdDevices,
                 @Param("reusedDevices") int reusedDevices, @Param("createdOpenings") int createdOpenings,
                 @Param("completedOpenings") int completedOpenings, @Param("conflictRows") int conflictRows,
                 @Param("reportJson") String reportJson);

    @Update("""
            UPDATE imp_teaching_aid_batch
            SET status='FAILED',error_message=#{errorMessage},report_json=#{reportJson},completed_at=CURRENT_TIMESTAMP
            WHERE id=#{id}
            """)
    int fail(@Param("id") Long id, @Param("errorMessage") String errorMessage, @Param("reportJson") String reportJson);

    @Insert("""
            <script>
            INSERT INTO imp_teaching_aid_row(
                batch_id,source_row_no,seq_no,school_code,school_name,manager_name,source_code,normalized_code,
                result_status,message,device_id,warehouse_id,opening_id
            ) VALUES
            <foreach collection='rows' item='row' separator=','>
                (#{batchId},#{row.sourceRow},#{row.seq},#{row.schoolCode},#{row.schoolName},#{row.managerName},
                 #{row.sourceCode},#{row.normalizedCode},#{row.finalStatus},LEFT(#{row.message},500),
                 #{row.deviceId},#{row.warehouseId},#{row.openingId})
            </foreach>
            </script>
            """)
    int insertRows(@Param("batchId") Long batchId, @Param("rows") List<TeachingAidImportReport.RowResult> rows);
}
