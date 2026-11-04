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
import com.haucheng.erp.vo.CurrentUserView;
import com.haucheng.erp.vo.DeviceLocationPreviewView;
import com.haucheng.erp.vo.DeviceLocationPreviewView.Issue;
import com.haucheng.erp.vo.DeviceLocationPreviewView.PreviewRow;
import com.haucheng.erp.vo.DeviceView;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.mock.web.MockMultipartFile;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DeviceLocationImportServiceTest {
    private static final String PRODUCT_REF = "approved-product-record";
    private final DeviceLocationPreviewService parser = mock(DeviceLocationPreviewService.class);
    private final AssetDeviceService deviceService = mock(AssetDeviceService.class);
    private final AssetDeviceMapper devices = mock(AssetDeviceMapper.class);
    private final ProductMapper products = mock(ProductMapper.class);
    private final BrandMapper brands = mock(BrandMapper.class);
    private final CategoryMapper categories = mock(CategoryMapper.class);
    private final UnitMapper units = mock(UnitMapper.class);
    private final TeachingAidAuditMapper audit = mock(TeachingAidAuditMapper.class);
    private final DeviceLocationImportService service = new DeviceLocationImportService(
            parser, deviceService, devices, products, brands, categories, units, audit);
    private final MockMultipartFile file = new MockMultipartFile("file", "source.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[] {1});
    private final String requestKey = UUID.randomUUID().toString();

    @BeforeEach
    void setUp() {
        CurrentUserView user = new CurrentUserView();
        user.setUserId(7L);
        user.setDataScope("ALL");
        CurrentUserContext.set(user);
        MdProduct product = readyProduct();
        when(products.selectById(9L)).thenReturn(product);
        when(products.selectByIdForUpdate(9L)).thenReturn(product);
        MdBrand brand = new MdBrand();
        brand.setBrandCode("BR-DEMO");
        brand.setBrandName("可旺");
        when(brands.selectById(3L)).thenReturn(brand);
        MdCategory category = new MdCategory();
        category.setCategoryCode("CAT-DEMO");
        category.setCategoryName("合成分类");
        when(categories.selectById(4L)).thenReturn(category);
        MdUnit unit = new MdUnit();
        unit.setUnitCode("UNIT-DEMO");
        unit.setUnitName("合成单位");
        when(units.selectById(5L)).thenReturn(unit);
    }

    @AfterEach
    void tearDown() {
        CurrentUserContext.clear();
    }

    @Test
    void classifiesNewExistingConflictAndSuspectWithoutChangingDevices() {
        PreviewRow fresh = row(3, "A01");
        PreviewRow same = row(4, "A02");
        PreviewRow conflict = row(5, "A03");
        PreviewRow spaced = row(6, "A04 ");
        spaced.setCandidateCode("A04");
        spaced.getIssues().add(new Issue("REVIEW", "编号", "EDGE_WHITESPACE", "核对空白"));
        when(parser.preview(file)).thenReturn(preview(fresh, same, conflict, spaced));
        when(devices.selectIdentityCandidates("A02", "A02")).thenReturn(List.of(existing(21L, "A02", "张三", "学校甲")));
        when(devices.selectIdentityCandidates("A03", "A03")).thenReturn(List.of(existing(22L, "A03", "张三", "学校乙")));
        when(devices.selectIdentityCandidates("A04 ", "A04")).thenReturn(List.of(existing(23L, "A04", "张三", "学校甲")));

        DeviceLocationPreviewView result = service.reconcile(file, 9L, PRODUCT_REF, List.of());

        assertEquals(List.of("NEW", "EXISTING", "CONFLICT", "SUSPECT"), result.getRows().stream().map(PreviewRow::getClassification).toList());
        assertEquals(1, result.getImportableRows());
        assertEquals(1, result.getExistingRows());
        assertEquals(1, result.getConflictRows());
        assertNull(spaced.getMatchedDeviceId());
        verifyNoInteractions(deviceService, audit);
    }

    @Test
    void allowsMissingProductAndKeepsInvalidNumberRowsHeld() {
        PreviewRow missing = row(3, "A01");
        PreviewRow invalid = row(4, "A 02");
        invalid.getIssues().add(new Issue("ERROR", "编号", "DEVICE_CODE_FORMAT", "格式错误"));
        when(parser.preview(file)).thenReturn(preview(missing, invalid));

        DeviceLocationPreviewView result = service.reconcile(file, null, null, List.of());

        assertEquals("NEW", missing.getClassification());
        assertEquals("INVALID", invalid.getClassification());
        assertEquals("A 02", invalid.getRawCode());
        assertEquals(0, result.getMissingMasterRows());
        assertTrue(result.isImportEnabled());
        verifyNoInteractions(products, brands, categories, units);
    }

    @Test
    void importsUnlinkedSnapshotRowsAndStoresBlankOptionalValuesAsNull() {
        PreviewRow row = row(3, "A01");
        row.setRawSequence("");
        row.setRawManager("");
        row.setRawLocation("");
        when(parser.preview(file)).thenReturn(preview(row));
        doAnswer(invocation -> {
            ((TeachingAidImportBatch) invocation.getArgument(0)).setId(41L);
            return 1;
        }).when(audit).insertSnapshotBatch(any());
        when(deviceService.createFromLocationSnapshot(eq("A01"), isNull(), eq("可旺"), eq(""), eq(""), anyString(), eq(3), eq(false)))
                .thenReturn(deviceView(51L));
        when(devices.selectById(51L)).thenReturn(existingUnlinked(51L, "A01", null, null));
        when(audit.completeSnapshot(41L, 1, 0, 0)).thenReturn(1);

        DeviceLocationPreviewView result = service.apply(file, null, LocalDate.of(2026, 10, 23),
                "hash", requestKey, null, List.of());

        assertEquals("CREATED", row.getClassification());
        assertEquals("可旺", row.getRawProductName());
        assertEquals(1, result.getImportedRows());
        ArgumentCaptor<TeachingAidImportBatch> batch = ArgumentCaptor.forClass(TeachingAidImportBatch.class);
        verify(audit).insertSnapshotBatch(batch.capture());
        assertNull(batch.getValue().getProductId());
        assertNull(batch.getValue().getProductConfirmationRef());
        verifyNoInteractions(products, brands, categories, units);
    }

    @Test
    void rerunTreatsBlankOptionalValuesAsMatchingStoredNulls() {
        PreviewRow row = row(3, "A01");
        row.setRawManager("");
        row.setRawLocation("");
        when(parser.preview(file)).thenReturn(preview(row));
        when(devices.selectIdentityCandidates("A01", "A01"))
                .thenReturn(List.of(existingUnlinked(51L, "A01", null, null)));

        DeviceLocationPreviewView result = service.reconcile(file, null, null, List.of());

        assertEquals("EXISTING", row.getClassification());
        assertEquals(1, result.getExistingRows());
        assertEquals(0, result.getImportableRows());
        verifyNoInteractions(deviceService, audit);
    }

    @Test
    void requiresAnExistingEnabledCompleteConfirmedProduct() {
        when(parser.preview(file)).thenAnswer(invocation -> preview(row(3, "A01")));
        assertEquals("MASTER_DATA_MISSING", service.reconcile(file, 9L, null, List.of())
                .getRows().get(0).getClassification());
        when(products.selectById(9L)).thenReturn(null);
        assertEquals("所选产品不存在", service.reconcile(file, 9L, PRODUCT_REF, List.of()).getProductBlockReason());
        MdProduct disabled = readyProduct();
        disabled.setStatus(false);
        when(products.selectById(9L)).thenReturn(disabled);
        assertEquals("所选产品已停用", service.reconcile(file, 9L, PRODUCT_REF, List.of()).getProductBlockReason());
        MdProduct incomplete = readyProduct();
        incomplete.setProductName(" ");
        when(products.selectById(9L)).thenReturn(incomplete);
        DeviceLocationPreviewView result = service.reconcile(file, 9L, PRODUCT_REF, List.of());
        assertEquals("MASTER_DATA_MISSING", result.getRows().get(0).getClassification());
        assertEquals(0, result.getImportableRows());
        assertFalse(result.isImportEnabled());
        verifyNoInteractions(deviceService, audit);
    }

    @Test
    void acceptsOptionalOrDifferentModelWithoutGuessingProductName() {
        when(parser.preview(file)).thenAnswer(invocation -> preview(row(3, "A01")));
        MdProduct product = readyProduct();
        product.setModel(null);
        when(products.selectById(9L)).thenReturn(product);
        assertEquals("NEW", service.reconcile(file, 9L, PRODUCT_REF, List.of()).getRows().get(0).getClassification());
        product.setModel("其他已登记型号");
        assertEquals("NEW", service.reconcile(file, 9L, PRODUCT_REF, List.of()).getRows().get(0).getClassification());
        MdBrand differentBrand = new MdBrand();
        differentBrand.setBrandCode("BR-OTHER");
        differentBrand.setBrandName("其他品牌");
        when(brands.selectById(3L)).thenReturn(differentBrand);
        assertEquals("CONFLICT", service.reconcile(file, 9L, PRODUCT_REF, List.of()).getRows().get(0).getClassification());
    }

    @Test
    void blocksIncompleteOrDisabledReferenceData() {
        when(parser.preview(file)).thenAnswer(invocation -> preview(row(3, "A01")));
        MdCategory incomplete = new MdCategory();
        incomplete.setCategoryCode("CAT-DEMO");
        when(categories.selectById(4L)).thenReturn(incomplete);
        assertEquals(0, service.reconcile(file, 9L, PRODUCT_REF, List.of()).getImportableRows());
        MdUnit disabled = new MdUnit();
        disabled.setUnitCode("UNIT-DEMO");
        disabled.setUnitName("合成单位");
        disabled.setStatus(false);
        when(units.selectById(5L)).thenReturn(disabled);
        assertFalse(service.reconcile(file, 9L, PRODUCT_REF, List.of()).isImportEnabled());
        verifyNoInteractions(deviceService, audit);
    }

    @Test
    void pendingCodeReviewRowsRemainHeldEvenWhenProductIsReady() {
        PreviewRow[] rows = new PreviewRow[15];
        for (int i = 0; i < rows.length; i++) {
            rows[i] = row(i + 3, "N" + i);
            rows[i].setCodeCellType("NUMERIC");
            rows[i].getIssues().add(new Issue("REVIEW", "编号", "NUMERIC_CODE_CELL", "待确认"));
        }
        when(parser.preview(file)).thenReturn(preview(rows));
        DeviceLocationPreviewView result = service.reconcile(file, 9L, PRODUCT_REF, List.of());
        assertEquals(15, result.getSuspectRows());
        assertEquals(0, result.getImportableRows());
        assertTrue(result.isImportEnabled());
        assertTrue(result.getRows().stream().allMatch(x -> "PENDING".equals(x.getConfirmationStatus())));
    }

    @Test
    void confirmedOriginalNumericCodeAndHoldRemainDistinct() {
        PreviewRow numeric = row(27, "7102");
        numeric.setCodeCellType("NUMERIC");
        numeric.getIssues().add(new Issue("REVIEW", "编号", "NUMERIC_CODE_CELL", "待确认"));
        PreviewRow held = row(58, "A04 ");
        held.setCandidateCode("A04");
        held.getIssues().add(new Issue("REVIEW", "编号", "EDGE_WHITESPACE", "待确认"));
        when(parser.preview(file)).thenReturn(preview(numeric, held));

        DeviceLocationPreviewView result = service.reconcile(file, 9L, PRODUCT_REF, List.of(
                confirmation(numeric, "CONFIRMED_ORIGINAL", null, "实物标签核实"),
                confirmation(held, "HOLD", null, "等待复核")));

        assertEquals("NEW", result.getRows().get(0).getClassification());
        assertEquals("7102", result.getRows().get(0).getResolvedCode());
        assertEquals("SUSPECT", result.getRows().get(1).getClassification());
        assertNull(result.getRows().get(1).getResolvedCode());
        assertEquals(1, result.getImportableRows());
    }

    @Test
    void correctedCodePreservesRawValueAndAuditDecision() {
        PreviewRow suspect = row(58, "A04 ");
        suspect.setCandidateCode("A04");
        suspect.getIssues().add(new Issue("REVIEW", "编号", "EDGE_WHITESPACE", "待确认"));
        when(parser.preview(file)).thenReturn(preview(suspect));
        DeviceCodeConfirmationRequest decision = confirmation(suspect, "CONFIRMED_CORRECTED", "A04", "实物标签核对记录");
        doAnswer(invocation -> {
            ((TeachingAidImportBatch) invocation.getArgument(0)).setId(41L);
            return 1;
        }).when(audit).insertSnapshotBatch(any());
        DeviceView created = new DeviceView();
        created.setId(51L);
        when(deviceService.createFromLocationSnapshot(eq("A04"), eq(9L), eq("可旺"), anyString(), anyString(), anyString(), eq(58), eq(false)))
                .thenReturn(created);
        when(devices.selectById(51L)).thenReturn(existing(51L, "A04", "张三", "学校甲"));
        when(audit.completeSnapshot(41L, 1, 0, 0)).thenReturn(1);

        DeviceLocationPreviewView result = service.apply(file, 9L, LocalDate.of(2026, 10, 23),
                "hash", requestKey, PRODUCT_REF, List.of(decision));
        PreviewRow audited = result.getRows().get(0);
        assertEquals("A04 ", audited.getRawCode());
        assertEquals("A04", audited.getResolvedCode());
        assertEquals("CONFIRMED_CORRECTED", audited.getConfirmationStatus());
        assertEquals("实物标签核对记录", audited.getConfirmationEvidence());
        assertEquals(7L, audited.getConfirmationOperatorUserId());
        assertNotNull(audited.getConfirmationAt());
        verify(audit).insertSnapshotRow(41L, audited);
        ArgumentCaptor<TeachingAidImportBatch> batch = ArgumentCaptor.forClass(TeachingAidImportBatch.class);
        verify(audit).insertSnapshotBatch(batch.capture());
        assertEquals(PRODUCT_REF, batch.getValue().getProductConfirmationRef());
        verify(deviceService).createFromLocationSnapshot(eq("A04"), eq(9L), eq("可旺"), anyString(), anyString(), anyString(), eq(58), eq(false));
    }

    @Test
    void rejectsUnverifiedOrDuplicateCorrectedIdentities() {
        PreviewRow first = row(18, "A 01");
        first.getIssues().add(new Issue("ERROR", "编号", "DEVICE_CODE_FORMAT", "待确认"));
        PreviewRow second = row(19, "A01");
        when(parser.preview(file)).thenAnswer(invocation -> preview(first, second));
        DeviceLocationPreviewView pending = service.reconcile(file, 9L, PRODUCT_REF, List.of());
        assertEquals("INVALID", pending.getRows().get(0).getClassification());
        assertEquals(1, pending.getImportableRows());
        DeviceCodeConfirmationRequest wrongSource = confirmation(first, "CONFIRMED_CORRECTED", "A01", "核对记录");
        wrongSource.setRawCode("other");
        assertThrows(BusinessException.class, () -> service.reconcile(file, 9L, PRODUCT_REF, List.of(wrongSource)));
        DeviceCodeConfirmationRequest decision = confirmation(first, "CONFIRMED_CORRECTED", "A01", "核对记录");
        DeviceLocationPreviewView duplicate = service.reconcile(file, 9L, PRODUCT_REF, List.of(decision));
        assertEquals(0, duplicate.getImportableRows());
        assertEquals(2, duplicate.getInvalidRows());
        verifyNoInteractions(deviceService, audit);
    }

    @Test
    void correctedCodeCannotReusePendingRowsCandidate() {
        PreviewRow corrected = row(18, "A 01");
        corrected.getIssues().add(new Issue("ERROR", "编号", "DEVICE_CODE_FORMAT", "待确认"));
        PreviewRow pending = row(58, "A01 ");
        pending.setCandidateCode("A01");
        pending.getIssues().add(new Issue("REVIEW", "编号", "EDGE_WHITESPACE", "待确认"));
        when(parser.preview(file)).thenReturn(preview(corrected, pending));

        DeviceLocationPreviewView result = service.reconcile(file, 9L, PRODUCT_REF, List.of(
                confirmation(corrected, "CONFIRMED_CORRECTED", "A01", "标签照片核对")));

        assertEquals("INVALID", result.getRows().get(0).getClassification());
        assertEquals("SUSPECT", result.getRows().get(1).getClassification());
        assertEquals(0, result.getImportableRows());
    }

    @Test
    void realWorkbookPreviewAndApplyUseTheSameRowRules() throws Exception {
        MockMultipartFile workbook = locationWorkbook();
        DeviceLocationImportService integrated = new DeviceLocationImportService(
                new DeviceLocationPreviewService(), deviceService, devices, products, brands, categories, units, audit);
        DeviceLocationPreviewView preview = integrated.reconcile(workbook, 9L, PRODUCT_REF, List.of());

        assertEquals(3, preview.getRecordCount());
        assertEquals(1, preview.getSkippedBlankRows());
        assertEquals(List.of("NEW", "SUSPECT", "SUSPECT"), preview.getRows().stream()
                .map(PreviewRow::getClassification).toList());
        PreviewRow numeric = preview.getRows().get(1);
        PreviewRow spaced = preview.getRows().get(2);
        assertEquals("NUMERIC", numeric.getCodeCellType());
        assertEquals(5, numeric.getExcelRow());
        assertEquals(6, spaced.getExcelRow());
        DeviceCodeConfirmationRequest numericDecision = confirmation(
                numeric, "CONFIRMED_ORIGINAL", null, "标签核查记录");
        DeviceCodeConfirmationRequest holdDecision = confirmation(spaced, "HOLD", null, "待现场复核");
        DeviceLocationPreviewView reviewed = integrated.reconcile(workbook, 9L, PRODUCT_REF,
                List.of(numericDecision, holdDecision));
        assertEquals(List.of("NEW", "NEW", "SUSPECT"), reviewed.getRows().stream()
                .map(PreviewRow::getClassification).toList());

        doAnswer(invocation -> {
            ((TeachingAidImportBatch) invocation.getArgument(0)).setId(41L);
            return 1;
        }).when(audit).insertSnapshotBatch(any());
        DeviceView first = new DeviceView();
        first.setId(51L);
        DeviceView second = new DeviceView();
        second.setId(52L);
        when(deviceService.createFromLocationSnapshot(anyString(), anyLong(), anyString(), anyString(), anyString(), anyString(), anyInt(), anyBoolean()))
                .thenReturn(first, second);
        when(devices.selectById(51L)).thenReturn(existing(51L, "A01", "张三", "学校甲"));
        when(devices.selectById(52L)).thenReturn(existing(52L, "7102", "李四", "学校乙"));
        when(audit.completeSnapshot(41L, 2, 0, 0)).thenReturn(1);

        DeviceLocationPreviewView applied = integrated.apply(workbook, 9L, LocalDate.of(2026, 10, 23),
                reviewed.getFileSha256(), requestKey, PRODUCT_REF, List.of(numericDecision, holdDecision));

        assertEquals(List.of("CREATED", "CREATED", "SUSPECT"), applied.getRows().stream()
                .map(PreviewRow::getClassification).toList());
        assertEquals(2, applied.getImportedRows());
        assertEquals("7102", applied.getRows().get(1).getRawCode());
        assertEquals(numeric.getStoredCode(), applied.getRows().get(1).getStoredCode());
        assertEquals("CONFIRMED_ORIGINAL", applied.getRows().get(1).getConfirmationStatus());
        assertEquals("HOLD", applied.getRows().get(2).getConfirmationStatus());
        verify(audit, times(3)).insertSnapshotRow(eq(41L), any());
        verify(deviceService, times(2)).createFromLocationSnapshot(anyString(), eq(9L), anyString(),
                anyString(), anyString(), anyString(), anyInt(), eq(false));
    }

    @Test
    void sourceDisplayAuthorizationIsExplicitAndLimitedToOneBatch() throws Exception {
        MockMultipartFile workbook = locationWorkbook();
        DeviceLocationImportService integrated = new DeviceLocationImportService(
                new DeviceLocationPreviewService(), deviceService, devices, products, brands, categories, units, audit);
        DeviceLocationPreviewView safeDefault = integrated.reconcile(workbook, 9L, PRODUCT_REF, List.of());
        assertEquals("SUSPECT", safeDefault.getRows().get(1).getClassification());
        DeviceLocationPreviewView authorized = integrated.reconcile(workbook, 9L, PRODUCT_REF, List.of(), true);
        assertEquals("NEW", authorized.getRows().get(1).getClassification());
        assertEquals("USER_AUTHORIZED_SOURCE_VALUE", authorized.getRows().get(1).getConfirmationStatus());
        assertEquals("USER_AUTHORIZED_SOURCE_VALUE", authorized.getRows().get(2).getConfirmationStatus());

        doAnswer(invocation -> {
            ((TeachingAidImportBatch) invocation.getArgument(0)).setId(41L);
            return 1;
        }).when(audit).insertSnapshotBatch(any());
        DeviceView first = new DeviceView();
        first.setId(51L);
        DeviceView second = new DeviceView();
        second.setId(52L);
        DeviceView third = new DeviceView();
        third.setId(53L);
        when(deviceService.createFromLocationSnapshot(anyString(), anyLong(), anyString(), anyString(), anyString(), anyString(), anyInt(), anyBoolean()))
                .thenReturn(first, second, third);
        when(devices.selectById(51L)).thenReturn(existing(51L, "A01", "张三", "学校甲"));
        when(devices.selectById(52L)).thenReturn(existing(52L, "7102", "李四", "学校乙"));
        when(devices.selectById(53L)).thenReturn(existing(53L, "B02 ", "王五", "学校丙"));
        when(audit.completeSnapshot(41L, 3, 0, 0)).thenReturn(1);

        DeviceLocationPreviewView result = integrated.apply(workbook, 9L, LocalDate.of(2026, 10, 23),
                authorized.getFileSha256(), requestKey, PRODUCT_REF, List.of(), true);
        assertEquals(3, result.getImportedRows());
        assertEquals("B02 ", result.getRows().get(2).getResolvedCode());
        ArgumentCaptor<TeachingAidImportBatch> batch = ArgumentCaptor.forClass(TeachingAidImportBatch.class);
        verify(audit).insertSnapshotBatch(batch.capture());
        assertTrue(batch.getValue().getAuthorizedSourceDisplayValues());
        verify(deviceService).createFromLocationSnapshot(eq("B02 "), eq(9L), eq("可旺"), anyString(), anyString(), anyString(), eq(6), eq(true));
    }

    @Test
    void importsOnlyValidRowsAndPersistsSourceAudit() {
        PreviewRow valid = row(3, "A01");
        PreviewRow invalid = row(4, "A 02");
        invalid.getIssues().add(new Issue("ERROR", "编号", "DEVICE_CODE_FORMAT", "格式错误"));
        when(parser.preview(file)).thenReturn(preview(valid, invalid));
        doAnswer(invocation -> {
            TeachingAidImportBatch batch = invocation.getArgument(0);
            batch.setId(41L);
            return 1;
        }).when(audit).insertSnapshotBatch(any());
        DeviceView created = new DeviceView();
        created.setId(51L);
        when(deviceService.createFromLocationSnapshot(eq("A01"), eq(9L), eq("可旺"), eq("张三"), eq("学校甲"), anyString(), eq(3), eq(false))).thenReturn(created);
        when(devices.selectById(51L)).thenReturn(existing(51L, "A01", "张三", "学校甲"));
        when(audit.completeSnapshot(41L, 1, 0, 0)).thenReturn(1);

        DeviceLocationPreviewView result = service.apply(file, 9L, LocalDate.of(2026, 10, 23), "hash", requestKey, PRODUCT_REF, List.of());

        assertEquals(1, result.getImportedRows());
        assertEquals("CREATED", valid.getClassification());
        assertEquals("INVALID", invalid.getClassification());
        verify(audit, times(2)).insertSnapshotRow(eq(41L), any());
        verify(deviceService, times(1)).createFromLocationSnapshot(anyString(), anyLong(), anyString(), anyString(), anyString(), anyString(), anyInt(), eq(false));
    }

    @Test
    void repeatedRequestIsRejectedBeforeCreatingAnything() {
        TeachingAidImportBatch prior = new TeachingAidImportBatch();
        prior.setBatchNo("LOC-prior");
        when(audit.selectByRequestKey(requestKey)).thenReturn(prior);

        assertThrows(BusinessException.class, () -> service.apply(file, 9L, LocalDate.of(2026, 10, 23), "hash", requestKey, PRODUCT_REF, List.of()));
        verifyNoInteractions(parser, deviceService);
    }

    @Test
    void newRequestForAlreadyMatchingDeviceRecordsSkipOnlyBatch() {
        PreviewRow same = row(3, "A01");
        when(parser.preview(file)).thenReturn(preview(same));
        when(devices.selectIdentityCandidates("A01", "A01"))
                .thenReturn(List.of(existing(21L, "A01", "张三", "学校甲")));
        doAnswer(invocation -> {
            ((TeachingAidImportBatch) invocation.getArgument(0)).setId(41L);
            return 1;
        }).when(audit).insertSnapshotBatch(any());
        when(audit.completeSnapshot(41L, 0, 0, 0)).thenReturn(1);

        DeviceLocationPreviewView result = service.apply(file, 9L, LocalDate.of(2026, 10, 23), "hash", requestKey, PRODUCT_REF, List.of());

        assertEquals(0, result.getImportedRows());
        assertEquals(1, result.getExistingRows());
        verify(audit).insertSnapshotRow(41L, same);
        verifyNoInteractions(deviceService);
    }

    @Test
    void concurrentRequestKeyCollisionNeverStartsDeviceCreation() {
        when(parser.preview(file)).thenReturn(preview(row(3, "A01")));
        when(audit.insertSnapshotBatch(any())).thenThrow(new DataIntegrityViolationException("duplicate"));

        assertThrows(BusinessException.class, () -> service.apply(file, 9L, LocalDate.of(2026, 10, 23), "hash", requestKey, PRODUCT_REF, List.of()));
        verifyNoInteractions(deviceService);
    }

    @Test
    void singleDatabaseConflictIsAuditedAndLaterRowsStillImport() {
        PreviewRow conflict = row(3, "A01");
        PreviewRow valid = row(4, "A02");
        when(parser.preview(file)).thenReturn(preview(conflict, valid));
        doAnswer(invocation -> {
            ((TeachingAidImportBatch) invocation.getArgument(0)).setId(41L);
            return 1;
        }).when(audit).insertSnapshotBatch(any());
        when(deviceService.createFromLocationSnapshot(anyString(), anyLong(), anyString(), anyString(), anyString(), anyString(), anyInt(), anyBoolean()))
                .thenThrow(new DuplicateKeyException("duplicate"))
                .thenReturn(deviceView(52L));
        when(devices.selectById(52L)).thenReturn(existing(52L, "A02", "张三", "学校甲"));
        when(audit.completeSnapshot(41L, 1, 1, 0)).thenReturn(1);

        DeviceLocationPreviewView result = service.apply(file, 9L, LocalDate.of(2026, 10, 23),
                "hash", requestKey, PRODUCT_REF, List.of());

        assertEquals("CONFLICT", conflict.getClassification());
        assertEquals("CREATED", valid.getClassification());
        assertEquals(1, result.getImportedRows());
        assertEquals(1, result.getConflictRows());
        verify(audit).insertSnapshotRow(41L, conflict);
        verify(audit).insertSnapshotRow(41L, valid);
        verify(audit).completeSnapshot(41L, 1, 1, 0);
    }

    @Test
    void singleNonUniqueConstraintFailureIsAuditedAndLaterRowsStillImport() {
        PreviewRow failed = row(3, "A01");
        PreviewRow valid = row(4, "A02");
        when(parser.preview(file)).thenAnswer(invocation -> preview(failed, valid));
        doAnswer(invocation -> {
            ((TeachingAidImportBatch) invocation.getArgument(0)).setId(41L);
            return 1;
        }).when(audit).insertSnapshotBatch(any());
        when(deviceService.createFromLocationSnapshot(anyString(), anyLong(), anyString(), anyString(), anyString(), anyString(), anyInt(), anyBoolean()))
                .thenThrow(new DataIntegrityViolationException("foreign key"))
                .thenReturn(deviceView(52L));
        when(devices.selectById(52L)).thenReturn(existing(52L, "A02", "张三", "学校甲"));
        when(audit.completeSnapshot(41L, 1, 0, 1)).thenReturn(1);

        DeviceLocationPreviewView result = service.apply(file, 9L, LocalDate.of(2026, 10, 23),
                "hash", requestKey, PRODUCT_REF, List.of());

        assertEquals("FAILED", failed.getClassification());
        assertEquals("CREATED", valid.getClassification());
        assertEquals(1, result.getImportedRows());
        assertEquals(1, result.getFailedRows());
        verify(audit).insertSnapshotRow(41L, failed);
        verify(audit).insertSnapshotRow(41L, valid);
        verify(audit).completeSnapshot(41L, 1, 0, 1);
    }

    @Test
    void rejectsFileChangedAfterPreview() {
        when(parser.preview(file)).thenReturn(preview(row(3, "A01")));

        assertThrows(BusinessException.class, () -> service.apply(file, 9L, LocalDate.of(2026, 10, 23), "other", requestKey, PRODUCT_REF, List.of()));
        verify(audit, never()).insertSnapshotBatch(any());
    }

    @Test
    void rejectsRestrictedDataScope() {
        CurrentUserContext.require().setDataScope("SELF");
        assertThrows(BusinessException.class, () -> service.reconcile(file, 9L, PRODUCT_REF, List.of()));
        verifyNoInteractions(parser, devices);
    }

    private DeviceLocationPreviewView preview(PreviewRow... rows) {
        DeviceLocationPreviewView result = new DeviceLocationPreviewView();
        result.setFileSha256("hash");
        result.setRecordCount(rows.length);
        result.setRows(new ArrayList<>(List.of(rows)));
        return result;
    }

    private DeviceView deviceView(Long id) {
        DeviceView view = new DeviceView();
        view.setId(id);
        return view;
    }

    private PreviewRow row(int sourceRow, String code) {
        PreviewRow row = new PreviewRow();
        row.setExcelRow(sourceRow);
        row.setRawSequence(String.valueOf(sourceRow - 2));
        row.setRawProductName("可旺");
        row.setRawCode(code);
        row.setCandidateCode(code);
        row.setCodeCellType("STRING");
        row.setStoredCode(code);
        row.setRawManager("张三");
        row.setRawLocation("学校甲");
        return row;
    }

    private MdProduct readyProduct() {
        MdProduct product = new MdProduct();
        product.setId(9L);
        product.setProductCode("DEMO-001");
        product.setProductName("合成测试产品");
        product.setBrandId(3L);
        product.setCategoryId(4L);
        product.setUnitId(5L);
        product.setModel("机器狗");
        product.setProductType("DEVICE");
        return product;
    }

    private DeviceCodeConfirmationRequest confirmation(PreviewRow row, String status, String code, String evidence) {
        DeviceCodeConfirmationRequest result = new DeviceCodeConfirmationRequest();
        result.setExcelRow(row.getExcelRow());
        result.setRawCode(row.getRawCode());
        result.setStoredCode(row.getStoredCode());
        result.setCodeCellType(row.getCodeCellType());
        result.setStatus(status);
        result.setConfirmedCode(code);
        result.setEvidence(evidence);
        return result;
    }

    private MockMultipartFile locationWorkbook() throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("工作表1");
            sheet.createRow(0).createCell(0).setCellValue("合成台账");
            var header = sheet.createRow(1);
            String[] names = {"序号", "产品名称", "编号", "管理人员", "存放位置"};
            for (int i = 0; i < names.length; i++) header.createCell(i).setCellValue(names[i]);
            var first = sheet.createRow(2);
            first.createCell(0).setCellValue(1);
            first.createCell(1).setCellValue("可旺");
            first.createCell(2).setCellValue("A01");
            first.createCell(3).setCellValue("张三");
            first.createCell(4).setCellValue("学校甲");
            var numeric = sheet.createRow(4);
            numeric.createCell(0).setCellValue(2);
            numeric.createCell(1).setCellValue("可旺");
            numeric.createCell(2).setCellValue(7102);
            numeric.createCell(3).setCellValue("李四");
            numeric.createCell(4).setCellValue("学校乙");
            var spaced = sheet.createRow(5);
            spaced.createCell(0).setCellValue(3);
            spaced.createCell(1).setCellValue("可旺");
            spaced.createCell(2).setCellValue("B02 ");
            spaced.createCell(3).setCellValue("王五");
            spaced.createCell(4).setCellValue("学校丙");
            workbook.write(output);
            return new MockMultipartFile("file", "synthetic.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", output.toByteArray());
        }
    }

    private AssetDevice existing(Long id, String code, String manager, String location) {
        AssetDevice device = new AssetDevice();
        device.setId(id);
        device.setDeviceCode(code);
        device.setProductId(9L);
        device.setStatus("BORROWED");
        device.setReportedManagerName(manager);
        device.setReportedLocationName(location);
        return device;
    }

    private AssetDevice existingUnlinked(Long id, String code, String manager, String location) {
        AssetDevice device = existing(id, code, manager, location);
        device.setProductId(null);
        device.setStatus("BORROWED");
        return device;
    }
}
