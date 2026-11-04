package com.haucheng.erp.service;

import com.haucheng.erp.auth.CurrentUserContext;
import com.haucheng.erp.dto.DeviceCodeConfirmationRequest;
import com.haucheng.erp.entity.AssetDevice;
import com.haucheng.erp.entity.MdBrand;
import com.haucheng.erp.entity.MdCategory;
import com.haucheng.erp.entity.MdProduct;
import com.haucheng.erp.entity.MdUnit;
import com.haucheng.erp.entity.TeachingAidImportBatch;
import com.haucheng.erp.exception.BusinessException;
import com.haucheng.erp.mapper.AssetDeviceMapper;
import com.haucheng.erp.mapper.BrandMapper;
import com.haucheng.erp.mapper.CategoryMapper;
import com.haucheng.erp.mapper.ProductMapper;
import com.haucheng.erp.mapper.TeachingAidAuditMapper;
import com.haucheng.erp.mapper.UnitMapper;
import com.haucheng.erp.utils.BusinessTime;
import com.haucheng.erp.vo.DeviceLocationPreviewView;
import com.haucheng.erp.vo.DeviceLocationPreviewView.PreviewRow;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.NoTransactionException;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
@RequiredArgsConstructor
public class DeviceLocationImportService {
    private final DeviceLocationPreviewService parser;
    private final AssetDeviceService deviceService;
    private final AssetDeviceMapper devices;
    private final ProductMapper products;
    private final BrandMapper brands;
    private final CategoryMapper categories;
    private final UnitMapper units;
    private final TeachingAidAuditMapper audit;

    public DeviceLocationPreviewView reconcile(MultipartFile file, Long productId,
                                               String productConfirmationRef,
                                               List<DeviceCodeConfirmationRequest> confirmations,
                                               boolean useAuthorizedSourceDisplayValues) {
        requireGlobalScope();
        return reconcileParsed(parser.preview(file), productId, productConfirmationRef,
                confirmations, useAuthorizedSourceDisplayValues);
    }

    public DeviceLocationPreviewView reconcilePath(Path file, Long productId,
                                                   String productConfirmationRef,
                                                   List<DeviceCodeConfirmationRequest> confirmations,
                                                   boolean useAuthorizedSourceDisplayValues) {
        requireGlobalScope();
        return reconcileParsed(parser.preview(file), productId, productConfirmationRef,
                confirmations, useAuthorizedSourceDisplayValues);
    }

    private DeviceLocationPreviewView reconcileParsed(DeviceLocationPreviewView result, Long productId,
                                                      String productConfirmationRef,
                                                      List<DeviceCodeConfirmationRequest> confirmations,
                                                      boolean useAuthorizedSourceDisplayValues) {
        result.setCheckedAgainstErp(true);
        result.setProductId(productId);
        ProductCheck product = checkProduct(productId, productConfirmationRef, false);
        result.setProductBlockReason(product.reason());
        result.setAuthorizedSourceDisplayValues(useAuthorizedSourceDisplayValues);
        applyConfirmations(result.getRows(), confirmations, useAuthorizedSourceDisplayValues);
        for (PreviewRow row : result.getRows()) {
            classify(row, productId, product);
            count(result, row);
        }
        result.setImportEnabled(product.reason() == null && result.getRecordCount() > 0);
        return result;
    }

    public DeviceLocationPreviewView reconcile(MultipartFile file, Long productId,
                                               String productConfirmationRef,
                                               List<DeviceCodeConfirmationRequest> confirmations) {
        return reconcile(file, productId, productConfirmationRef, confirmations, false);
    }

    @Transactional
    public DeviceLocationPreviewView apply(MultipartFile file, Long productId, LocalDate snapshotDate,
                                           String expectedSha256, String requestKey, String productConfirmationRef,
                                           List<DeviceCodeConfirmationRequest> confirmations,
                                           boolean useAuthorizedSourceDisplayValues) {
        ensureRequestKeyAvailable(requestKey);
        return applyParsed(parser.preview(file), productId, snapshotDate, expectedSha256, requestKey,
                productConfirmationRef, confirmations, useAuthorizedSourceDisplayValues, null);
    }

    @Transactional
    public DeviceLocationPreviewView apply(Path file, LocalDate snapshotDate, String expectedSha256,
                                           String requestKey, boolean useAuthorizedSourceDisplayValues,
                                           String operatorOsUser) {
        ensureRequestKeyAvailable(requestKey);
        return applyParsed(parser.preview(file), null, snapshotDate, expectedSha256, requestKey,
                null, List.of(), useAuthorizedSourceDisplayValues, operatorOsUser);
    }

    private DeviceLocationPreviewView applyParsed(DeviceLocationPreviewView source, Long productId,
                                                  LocalDate snapshotDate, String expectedSha256,
                                                  String requestKey, String productConfirmationRef,
                                                  List<DeviceCodeConfirmationRequest> confirmations,
                                                  boolean useAuthorizedSourceDisplayValues, String operatorOsUser) {
        requireGlobalScope();
        if (snapshotDate == null || snapshotDate.isAfter(BusinessTime.today())) {
            throw BusinessException.badRequest("请提供已确认且不晚于今天的台账截止日期");
        }
        DeviceLocationPreviewView result = reconcileParsed(source, productId, productConfirmationRef,
                confirmations, useAuthorizedSourceDisplayValues);
        if (!Objects.equals(expectedSha256, result.getFileSha256())) {
            throw BusinessException.conflict("文件与预览时不一致，请重新核对");
        }
        ProductCheck lockedProduct = checkProduct(productId, productConfirmationRef, true);
        if (lockedProduct.reason() != null || (productId != null && result.getRows().stream().anyMatch(row ->
                "NEW".equals(row.getClassification()) && !lockedProduct.brandName().equals(row.getRawProductName())))) {
            throw BusinessException.conflict("产品档案或确认依据已变化，请重新预览");
        }
        if (result.getRecordCount() == 0) {
            throw BusinessException.conflict("工作簿没有有效设备记录");
        }

        TeachingAidImportBatch batch = new TeachingAidImportBatch();
        batch.setBatchNo("LOC-" + UUID.randomUUID());
        batch.setRequestKey(requestKey);
        batch.setSourceSha256(result.getFileSha256());
        batch.setTotalRows(result.getRecordCount());
        batch.setImportableRows(result.getImportableRows());
        batch.setHeldRows(result.getRecordCount() - result.getImportableRows() - result.getExistingRows());
        batch.setExistingRows(result.getExistingRows());
        batch.setNewRows(result.getImportableRows());
        batch.setConflictRows(result.getConflictRows());
        batch.setFailedRows(0);
        batch.setOperatorUserId(CurrentUserContext.require().getUserId());
        batch.setOperatorOsUser(operatorOsUser);
        batch.setSnapshotDate(snapshotDate);
        batch.setSnapshotScope("LISTED_DEVICES_ONLY");
        batch.setProductId(productId);
        batch.setProductConfirmationRef(productConfirmationRef == null ? null : productConfirmationRef.trim());
        batch.setAuthorizedSourceDisplayValues(useAuthorizedSourceDisplayValues);
        try {
            audit.insertSnapshotBatch(batch);
        } catch (DataIntegrityViolationException ex) {
            throw BusinessException.conflict("请求编号已被并发使用，请查询导入批次");
        }
        result.setBatchNo(batch.getBatchNo());
        result.setSnapshotDate(snapshotDate);
        for (PreviewRow row : result.getRows()) {
            if ("NEW".equals(row.getClassification())) {
                TransactionStatus transactionStatus = currentTransactionStatusOrNull();
                Object savepoint = transactionStatus == null ? null : transactionStatus.createSavepoint();
                try {
                    var created = deviceService.createFromLocationSnapshot(row.getResolvedCode(), productId,
                            row.getRawProductName(), row.getRawManager(), row.getRawLocation(),
                            batch.getBatchNo(), row.getExcelRow(),
                            useAuthorizedSourceDisplayValues && "USER_AUTHORIZED_SOURCE_VALUE".equals(row.getConfirmationStatus()));
                    row.setMatchedDeviceId(created.getId());
                    row.setClassification("CREATED");
                    row.setReason("已按位置快照登记；未生成库存或借用流水");
                    result.setImportedRows(result.getImportedRows() + 1);
                    releaseSavepoint(transactionStatus, savepoint);
                } catch (DataIntegrityViolationException ex) {
                    rollbackSavepoint(transactionStatus, savepoint);
                    row.setMatchedDeviceId(null);
                    if (isDuplicateKey(ex)) {
                        row.setClassification("CONFLICT");
                        row.setReason("设备编号触发数据库唯一约束冲突，未写入该行");
                        result.setConflictRows(result.getConflictRows() + 1);
                    } else {
                        row.setClassification("FAILED");
                        row.setReason("数据库完整性约束冲突，未写入该行");
                        result.setFailedRows(result.getFailedRows() + 1);
                    }
                } catch (BusinessException ex) {
                    rollbackSavepoint(transactionStatus, savepoint);
                    if (ex.getStatus() != HttpStatus.CONFLICT) throw ex;
                    row.setMatchedDeviceId(null);
                    row.setClassification("CONFLICT");
                    row.setReason("设备编号在导入期间发生冲突，未写入该行");
                    result.setConflictRows(result.getConflictRows() + 1);
                }
            }
            audit.insertSnapshotRow(batch.getId(), row);
        }
        if (audit.completeSnapshot(batch.getId(), result.getImportedRows(), result.getConflictRows(),
                result.getFailedRows()) != 1) {
            throw BusinessException.conflict("批次审计未完成，整个批次已回滚");
        }
        for (PreviewRow row : result.getRows()) {
            if (!"CREATED".equals(row.getClassification())) continue;
            AssetDevice saved = devices.selectById(row.getMatchedDeviceId());
            if (saved == null || !row.getResolvedCode().equals(saved.getDeviceCode())
                    || !Objects.equals(productId, saved.getProductId()) || !"BORROWED".equals(saved.getStatus())
                    || !Objects.equals(nullableSourceValue(row.getRawManager()), saved.getReportedManagerName())
                    || !Objects.equals(nullableSourceValue(row.getRawLocation()), saved.getReportedLocationName())) {
                throw BusinessException.conflict("写后设备核对失败，整个批次已回滚");
            }
        }
        return result;
    }

    @Transactional
    public DeviceLocationPreviewView apply(MultipartFile file, Long productId, LocalDate snapshotDate,
                                           String expectedSha256, String requestKey, String productConfirmationRef,
                                           List<DeviceCodeConfirmationRequest> confirmations) {
        return apply(file, productId, snapshotDate, expectedSha256, requestKey, productConfirmationRef,
                confirmations, false);
    }

    public DeviceLocationPreviewView getBatch(String requestKey) {
        requireGlobalScope();
        TeachingAidImportBatch batch = audit.selectByRequestKey(requestKey);
        if (batch == null || !"LOCATION_SNAPSHOT".equals(batch.getMode())) {
            throw BusinessException.notFound("位置快照批次不存在");
        }
        DeviceLocationPreviewView result = new DeviceLocationPreviewView();
        result.setBatchNo(batch.getBatchNo());
        result.setFileSha256(batch.getSourceSha256());
        result.setSnapshotDate(batch.getSnapshotDate());
        result.setProductId(batch.getProductId());
        result.setAuthorizedSourceDisplayValues(Boolean.TRUE.equals(batch.getAuthorizedSourceDisplayValues()));
        result.setRecordCount(batch.getTotalRows());
        result.setImportableRows(batch.getImportableRows());
        result.setExistingRows(batch.getExistingRows());
        result.setConflictRows(batch.getConflictRows());
        result.setFailedRows(batch.getFailedRows() == null ? 0 : batch.getFailedRows());
        result.setImportedRows(batch.getCreatedDevices());
        result.setCheckedAgainstErp(true);
        result.setRows(audit.selectSnapshotRows(batch.getId()));
        for (PreviewRow row : result.getRows()) {
            if ("INVALID".equals(row.getClassification())) result.setInvalidRows(result.getInvalidRows() + 1);
            if ("SUSPECT".equals(row.getClassification())) result.setSuspectRows(result.getSuspectRows() + 1);
            if ("MASTER_DATA_MISSING".equals(row.getClassification())) result.setMissingMasterRows(result.getMissingMasterRows() + 1);
        }
        return result;
    }

    private void ensureRequestKeyAvailable(String requestKey) {
        requireGlobalScope();
        if (requestKey == null || !requestKey.matches("(?i)[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")) {
            throw BusinessException.badRequest("请求编号必须是UUID");
        }
        TeachingAidImportBatch prior = audit.selectByRequestKey(requestKey);
        if (prior != null) throw BusinessException.conflict("请求已处理，批次：" + prior.getBatchNo());
    }

    private ProductCheck checkProduct(Long productId, String confirmationRef, boolean lock) {
        if (productId == null) return new ProductCheck(null, null);
        if (confirmationRef == null || confirmationRef.isBlank() || confirmationRef.length() > 500) {
            return new ProductCheck(null, "请填写产品档案的业务确认依据（不超过500字）");
        }
        MdProduct product = lock ? products.selectByIdForUpdate(productId) : products.selectById(productId);
        if (product == null) return new ProductCheck(null, "所选产品不存在");
        if (!Boolean.TRUE.equals(product.getStatus())) return new ProductCheck(null, "所选产品已停用");
        if (product.getProductCode() == null || product.getProductCode().isBlank()
                || product.getProductName() == null || product.getProductName().isBlank()
                || product.getBrandId() == null || product.getCategoryId() == null || product.getUnitId() == null) {
            return new ProductCheck(null, "所选产品缺少正式名称、业务编码、品牌、分类或单位");
        }
        if (!"DEVICE".equals(product.getProductType())
                || Boolean.TRUE.equals(product.getTrackSn()) || Boolean.TRUE.equals(product.getTrackMac())) {
            return new ProductCheck(null, "所选产品不是适用于此台账的单件设备产品");
        }
        MdBrand brand = brands.selectById(product.getBrandId());
        MdCategory category = categories.selectById(product.getCategoryId());
        MdUnit unit = units.selectById(product.getUnitId());
        if (brand == null || !Boolean.TRUE.equals(brand.getStatus())
                || blank(brand.getBrandCode()) || blank(brand.getBrandName())
                || category == null || !Boolean.TRUE.equals(category.getStatus())
                || blank(category.getCategoryCode()) || blank(category.getCategoryName())
                || unit == null || !Boolean.TRUE.equals(unit.getStatus())
                || blank(unit.getUnitCode()) || blank(unit.getUnitName())) {
            return new ProductCheck(null, "所选产品关联的品牌、分类或单位不存在、已停用或缺少编码名称");
        }
        return new ProductCheck(brand.getBrandName(), null);
    }

    private TransactionStatus currentTransactionStatusOrNull() {
        try {
            return TransactionAspectSupport.currentTransactionStatus();
        } catch (NoTransactionException ex) {
            return null;
        }
    }

    private void rollbackSavepoint(TransactionStatus status, Object savepoint) {
        if (status == null || savepoint == null) return;
        status.rollbackToSavepoint(savepoint);
        status.releaseSavepoint(savepoint);
    }

    private void releaseSavepoint(TransactionStatus status, Object savepoint) {
        if (status != null && savepoint != null) status.releaseSavepoint(savepoint);
    }

    private boolean isDuplicateKey(DataIntegrityViolationException exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof DuplicateKeyException) return true;
            if (cause instanceof SQLException sqlException && sqlException.getErrorCode() == 1062) return true;
        }
        return false;
    }

    private boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private String nullableSourceValue(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private void classify(PreviewRow row, Long productId, ProductCheck product) {
        if (row.getIssues().stream().anyMatch(x -> "ERROR".equals(x.getSeverity())
                && !("CONFIRMED_CORRECTED".equals(row.getConfirmationStatus())
                && "DEVICE_CODE_FORMAT".equals(x.getCode()))
                && !("USER_AUTHORIZED_SOURCE_VALUE".equals(row.getConfirmationStatus())
                && "DEVICE_CODE_FORMAT".equals(x.getCode())))) {
            row.setClassification("INVALID");
            row.setReason("源行校验失败");
            return;
        }
        if (row.getResolvedCode() == null) {
            row.setClassification("SUSPECT");
            row.setReason("编号待人工确认或暂缓导入");
            return;
        }
        if (product.reason() != null) {
            row.setClassification("MASTER_DATA_MISSING");
            row.setReason(product.reason());
            return;
        }
        if (product.brandName() != null && !product.brandName().equals(row.getRawProductName())) {
            row.setClassification("CONFLICT");
            row.setReason("来源品牌与所选产品品牌不一致");
            return;
        }
        String code = row.getResolvedCode();
        List<AssetDevice> matches = devices.selectIdentityCandidates(code, code);
        if (!code.equals(row.getRawCode())) {
            Map<Long, AssetDevice> merged = new HashMap<>();
            matches.forEach(device -> merged.put(device.getId(), device));
            devices.selectIdentityCandidates(row.getRawCode(), row.getCandidateCode())
                    .forEach(device -> merged.put(device.getId(), device));
            matches = List.copyOf(merged.values());
        }
        List<AssetDevice> exact = matches.stream().filter(x -> code.equals(x.getDeviceCode())).toList();
        if (exact.size() > 1 || matches.size() > 1) {
            row.setClassification("SUSPECT");
            row.setReason("多个ERP设备编号或其他身份字段可能匹配");
        } else if (row.getIssues().stream().anyMatch(x -> "REVIEW".equals(x.getSeverity())
                && !("NUMERIC_CODE_CELL".equals(x.getCode()) || "EDGE_WHITESPACE".equals(x.getCode())))) {
            row.setClassification("SUSPECT");
            row.setReason("编号单元格类型或空白字符需要人工确认");
        } else if (exact.size() == 1) {
            AssetDevice device = exact.get(0);
            row.setMatchedDeviceId(device.getId());
            row.setCurrentManager(device.getReportedManagerName());
            row.setCurrentLocation(device.getReportedLocationName());
            if (!Objects.equals(productId, device.getProductId())
                    || !"BORROWED".equals(device.getStatus())
                    || !Objects.equals(nullableSourceValue(row.getRawManager()), device.getReportedManagerName())
                    || !Objects.equals(nullableSourceValue(row.getRawLocation()), device.getReportedLocationName())) {
                row.setClassification("CONFLICT");
                row.setReason("产品、借出状态、管理人员或位置与现有设备不一致");
            } else {
                row.setClassification("EXISTING");
                row.setReason("精确编号及快照信息一致");
            }
        } else if (!matches.isEmpty()) {
            row.setClassification("SUSPECT");
            row.setReason("仅有大小写、空白或其他身份字段候选匹配");
        } else {
            row.setClassification("NEW");
            row.setReason("编号在ERP中无候选匹配，可增量登记");
        }
    }

    private void applyConfirmations(List<PreviewRow> rows, List<DeviceCodeConfirmationRequest> confirmations,
                                   boolean useAuthorizedSourceDisplayValues) {
        Map<Integer, DeviceCodeConfirmationRequest> byRow = new HashMap<>();
        if (confirmations != null) {
            for (DeviceCodeConfirmationRequest confirmation : confirmations) {
                if (confirmation == null || confirmation.getExcelRow() == null
                        || byRow.putIfAbsent(confirmation.getExcelRow(), confirmation) != null) {
                    throw BusinessException.badRequest("编号确认包含空行号或重复源行");
                }
            }
        }
        for (PreviewRow row : rows) {
            boolean needsReview = row.getIssues().stream().anyMatch(x -> "NUMERIC_CODE_CELL".equals(x.getCode())
                    || "EDGE_WHITESPACE".equals(x.getCode()) || "DEVICE_CODE_FORMAT".equals(x.getCode()));
            DeviceCodeConfirmationRequest confirmation = byRow.remove(row.getExcelRow());
            if (!needsReview) {
                if (confirmation != null) throw BusinessException.badRequest("无需确认的源行不能提交编号决定");
                row.setResolvedCode(row.getRawCode());
                continue;
            }
            row.setConfirmationStatus("PENDING");
            if (useAuthorizedSourceDisplayValues) {
                if (row.getRawCode().isBlank() || row.getRawCode().length() > 64) {
                    row.getIssues().add(new DeviceLocationPreviewView.Issue("ERROR", "编号", "SOURCE_VALUE_NOT_STORABLE",
                            "Excel原始显示值为空或超过设备编号字段容量"));
                    continue;
                }
                row.setConfirmationStatus("USER_AUTHORIZED_SOURCE_VALUE");
                row.setConfirmationEvidence("按用户授权使用Excel原始显示值；不做空白清洗或补零");
                row.setConfirmationOperatorUserId(CurrentUserContext.require().getUserId());
                row.setConfirmationAt(BusinessTime.now());
                row.setResolvedCode(row.getRawCode());
                continue;
            }
            if (confirmation == null || "PENDING".equals(confirmation.getStatus())) continue;
            if (!Objects.equals(row.getRawCode(), confirmation.getRawCode())
                    || !Objects.equals(row.getStoredCode(), confirmation.getStoredCode())
                    || !Objects.equals(row.getCodeCellType(), confirmation.getCodeCellType())) {
                throw BusinessException.conflict("编号确认与上传文件的原始单元格不一致");
            }
            String status = confirmation.getStatus();
            if (status == null || !List.of("CONFIRMED_ORIGINAL", "CONFIRMED_CORRECTED", "HOLD").contains(status)
                    || confirmation.getEvidence() == null || confirmation.getEvidence().isBlank()
                    || confirmation.getEvidence().length() > 500) {
                throw BusinessException.badRequest("编号确认状态或依据不完整");
            }
            row.setConfirmationStatus(status);
            row.setConfirmationEvidence(confirmation.getEvidence().trim());
            row.setConfirmationOperatorUserId(CurrentUserContext.require().getUserId());
            row.setConfirmationAt(BusinessTime.now());
            if ("HOLD".equals(status)) continue;
            String resolved = "CONFIRMED_ORIGINAL".equals(status) ? row.getRawCode() : confirmation.getConfirmedCode();
            if ("CONFIRMED_CORRECTED".equals(status) && Objects.equals(resolved, row.getRawCode())) {
                throw BusinessException.badRequest("修正编号必须与原始编号不同");
            }
            if (!validDeviceCode(resolved)) throw BusinessException.badRequest("人工确认编号不符合ERP设备编号规则");
            row.setResolvedCode(resolved);
        }
        if (!byRow.isEmpty()) throw BusinessException.badRequest("编号确认包含Excel中不存在的源行");
        Map<String, List<PreviewRow>> sourceCodes = new HashMap<>();
        for (PreviewRow row : rows) {
            if (!row.getRawCode().isBlank()) {
                sourceCodes.computeIfAbsent(row.getRawCode().toUpperCase(Locale.ROOT), ignored -> new ArrayList<>()).add(row);
            }
            if (!row.getCandidateCode().isBlank() && !row.getCandidateCode().equalsIgnoreCase(row.getRawCode())) {
                sourceCodes.computeIfAbsent(row.getCandidateCode().toUpperCase(Locale.ROOT), ignored -> new ArrayList<>()).add(row);
            }
        }
        Map<String, PreviewRow> resolved = new HashMap<>();
        for (PreviewRow row : rows) {
            if (row.getResolvedCode() == null) continue;
            String key = row.getResolvedCode().toUpperCase(Locale.ROOT);
            PreviewRow prior = resolved.putIfAbsent(key, row);
            if (prior != null) {
                prior.getIssues().add(new DeviceLocationPreviewView.Issue("ERROR", "编号", "RESOLVED_CODE_DUPLICATE", "确认后设备编号重复"));
                row.getIssues().add(new DeviceLocationPreviewView.Issue("ERROR", "编号", "RESOLVED_CODE_DUPLICATE", "确认后设备编号重复"));
            }
            if (sourceCodes.getOrDefault(key, List.of()).stream().anyMatch(other -> other != row)) {
                row.getIssues().add(new DeviceLocationPreviewView.Issue("ERROR", "编号", "SOURCE_CODE_COLLISION", "确认编号与其他来源行的原值或候选值相同"));
            }
        }
    }

    private boolean validDeviceCode(String code) {
        return code != null && code.matches("[A-Za-z0-9._-]{1,64}")
                && !code.toUpperCase(Locale.ROOT).startsWith("DEV")
                && !code.toUpperCase(Locale.ROOT).startsWith("TMP-");
    }

    private record ProductCheck(String brandName, String reason) { }

    private void count(DeviceLocationPreviewView result, PreviewRow row) {
        switch (row.getClassification()) {
            case "NEW" -> result.setImportableRows(result.getImportableRows() + 1);
            case "EXISTING" -> result.setExistingRows(result.getExistingRows() + 1);
            case "CONFLICT" -> result.setConflictRows(result.getConflictRows() + 1);
            case "FAILED" -> result.setFailedRows(result.getFailedRows() + 1);
            case "MASTER_DATA_MISSING" -> result.setMissingMasterRows(result.getMissingMasterRows() + 1);
            case "INVALID" -> result.setInvalidRows(result.getInvalidRows() + 1);
            case "SUSPECT" -> result.setSuspectRows(result.getSuspectRows() + 1);
            default -> { }
        }
    }

    private void requireGlobalScope() {
        if (!"ALL".equals(CurrentUserContext.require().getDataScope())) {
            throw BusinessException.forbidden("位置快照全局编号核对需要全部数据范围");
        }
    }
}
