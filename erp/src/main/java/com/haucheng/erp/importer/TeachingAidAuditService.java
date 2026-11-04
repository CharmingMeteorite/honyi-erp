package com.haucheng.erp.importer;

import com.haucheng.erp.entity.TeachingAidImportBatch;
import com.haucheng.erp.mapper.TeachingAidAuditMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class TeachingAidAuditService {
    private final TeachingAidAuditMapper mapper;

    public boolean schemaReady() {
        return mapper.countAuditTables() == 2;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Long start(String batchNo, String mode, TeachingAidImportManifest manifest,
                      TeachingAidImportPlan plan, Long operatorUserId) {
        TeachingAidImportBatch batch = new TeachingAidImportBatch();
        batch.setBatchNo(batchNo);
        batch.setSourcePath(truncate(manifest.getSource().getPath(), 500));
        batch.setSourceSha256(manifest.getSource().getSha256());
        batch.setMode(mode);
        batch.setStatus("RUNNING");
        batch.setTotalRows(plan.getSummary().getTotalRows());
        batch.setImportableRows(plan.getSummary().getImportableRows());
        batch.setHeldRows(plan.getSummary().getHeldRows());
        batch.setExistingRows(plan.getSummary().getExistingDeviceMatches());
        batch.setNewRows(plan.getSummary().getNewCandidates());
        batch.setConflictRows(plan.getSummary().getConflictRows());
        batch.setCreatedDevices(0);
        batch.setReusedDevices(0);
        batch.setCreatedOpenings(0);
        batch.setCompletedOpenings(0);
        batch.setOperatorUserId(operatorUserId);
        if (mapper.insertBatch(batch) != 1) throw new IllegalStateException("创建导入审计批次失败");
        return batch.getId();
    }

    @Transactional
    public void complete(Long batchId, TeachingAidImportReport report, String reportJson) {
        int updated = mapper.complete(batchId, report.getCreatedDevices(), report.getReusedDevices(),
                report.getCreatedOpenings(), report.getCompletedOpenings(), report.getConflictRows(), reportJson);
        if (updated != 1) throw new IllegalStateException("更新导入审计批次失败，批次可能已结束");
    }

    @Transactional
    public void insertRows(Long batchId, List<TeachingAidImportReport.RowResult> rows) {
        if (rows == null || rows.isEmpty()) return;
        mapper.insertRows(batchId, rows);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void fail(Long batchId, String errorMessage, String reportJson) {
        if (batchId == null) return;
        mapper.fail(batchId, truncate(errorMessage, 1000), reportJson);
    }

    private String truncate(String value, int max) {
        if (value == null) return null;
        return value.length() <= max ? value : value.substring(0, max);
    }
}
