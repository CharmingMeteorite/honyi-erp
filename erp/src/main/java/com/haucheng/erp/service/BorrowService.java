package com.haucheng.erp.service;

import com.haucheng.erp.auth.CurrentUserContext;
import com.haucheng.erp.common.PageResult;
import com.haucheng.erp.common.Pagination;
import com.haucheng.erp.dto.BorrowCreateRequest;
import com.haucheng.erp.dto.BorrowReturnRequest;
import com.haucheng.erp.dto.InventoryOrderActionRequest;
import com.haucheng.erp.entity.AssetBorrowItem;
import com.haucheng.erp.entity.AssetBorrowOrder;
import com.haucheng.erp.entity.AssetDevice;
import com.haucheng.erp.entity.AssetDeviceHistory;
import com.haucheng.erp.entity.MdProduct;
import com.haucheng.erp.entity.SysUser;
import com.haucheng.erp.entity.WhWarehouse;
import com.haucheng.erp.exception.BusinessException;
import com.haucheng.erp.mapper.AssetDeviceMapper;
import com.haucheng.erp.mapper.BorrowMapper;
import com.haucheng.erp.mapper.DepartmentMapper;
import com.haucheng.erp.mapper.ProductMapper;
import com.haucheng.erp.mapper.UserMapper;
import com.haucheng.erp.mapper.WarehouseMapper;
import com.haucheng.erp.utils.BusinessTime;
import com.haucheng.erp.vo.BorrowDeviceOptionView;
import com.haucheng.erp.vo.BorrowOrderView;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class BorrowService {
    private static final Set<String> STATUSES = Set.of("PENDING", "APPROVED", "REJECTED", "BORROWED", "RETURNED", "CANCELLED");
    private static final Set<String> CANCELABLE = Set.of("PENDING", "APPROVED");

    private final BorrowMapper borrows;
    private final AssetDeviceMapper devices;
    private final DepartmentMapper departments;
    private final UserMapper users;
    private final WarehouseMapper warehouses;
    private final ProductMapper products;
    private final InventoryScopeService scope;
    private final OperationLogService operationLog;

    public PageResult<BorrowOrderView> getPage(String status, String keyword, Boolean overdue, Integer page, Integer size) {
        Pagination pagination = Pagination.of(page, size);
        String normalizedStatus = trim(status);
        if (normalizedStatus != null && !STATUSES.contains(normalizedStatus)) throw BusinessException.badRequest("借用状态不正确");
        String normalizedKeyword = trim(keyword);
        Long self = "SELF".equals(CurrentUserContext.require().getDataScope()) ? CurrentUserContext.require().getUserId() : null;
        List<Long> departmentIds = self == null ? scope.departmentIds() : null;
        List<BorrowOrderView> rows = borrows.selectPage(normalizedStatus, normalizedKeyword, overdue,
                departmentIds, self, pagination);
        rows.forEach(this::decorate);
        long total = borrows.count(normalizedStatus, normalizedKeyword, overdue, departmentIds, self);
        return new PageResult<>(rows, pagination.page(), pagination.size(), total);
    }

    public BorrowOrderView getById(Long id) {
        BorrowOrderView view = borrows.selectViewById(id);
        if (view == null) throw BusinessException.notFound("借用单不存在");
        ensureReadable(view);
        decorate(view);
        view.setItems(borrows.selectItems(id).stream().map(this::toItemView).toList());
        return view;
    }

    public List<BorrowDeviceOptionView> getDeviceOptions(String keyword) {
        CurrentUserContext.require();
        return borrows.selectAvailableDevices(trim(keyword), 200);
    }

    @Transactional
    public BorrowOrderView create(BorrowCreateRequest request) {
        if (request.getBorrowDate() == null || request.getExpectedReturnDate() == null) {
            throw BusinessException.badRequest("借用日期和预计归还日期不能为空");
        }
        if (request.getExpectedReturnDate().isBefore(request.getBorrowDate())) {
            throw BusinessException.badRequest("预计归还日期不能早于借用日期");
        }
        List<Long> deviceIds = new ArrayList<>(new LinkedHashSet<>(request.getDeviceIds()));
        if (deviceIds.size() != request.getDeviceIds().size()) throw BusinessException.badRequest("借用设备不能重复");
        if (deviceIds.size() > 50) throw BusinessException.badRequest("单张借用单最多50台设备");

        String borrowerName;
        Long borrowerUserId = request.getBorrowerUserId();
        Long departmentId = request.getDepartmentId();
        if (borrowerUserId != null) {
            SysUser user = users.selectById(borrowerUserId);
            if (user == null || !Boolean.TRUE.equals(user.getStatus())) throw BusinessException.badRequest("借用人不存在或已停用");
            borrowerName = user.getRealName();
            if (departmentId == null) departmentId = user.getDepartmentId();
        } else {
            String org = trim(request.getBorrowerOrg());
            if (org == null) throw BusinessException.badRequest("请选择内部员工或填写借用单位");
            borrowerName = trim(request.getBorrowerName()) == null ? org : trim(request.getBorrowerName());
        }
        if (departmentId != null && departments.countActive(departmentId) == 0) {
            throw BusinessException.badRequest("借用部门不存在或已停用");
        }
        if (departmentId != null) scope.ensureDepartment(departmentId);

        List<AssetDevice> selected = new ArrayList<>();
        for (Long deviceId : deviceIds) {
            AssetDevice device = devices.selectById(deviceId);
            if (device == null) throw BusinessException.notFound("设备不存在");
            if (!"IN_STOCK".equals(device.getStatus())) throw BusinessException.conflict("设备" + device.getDeviceCode() + "不在库，不能借出");
            if (borrows.countOpenBorrow(deviceId) > 0) throw BusinessException.conflict("设备" + device.getDeviceCode() + "已在其他借用单中");
            selected.add(device);
        }

        AssetBorrowOrder order = new AssetBorrowOrder();
        order.setBorrowNo("BRW-" + UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT));
        order.setClientRequestId(trim(request.getClientRequestId()));
        order.setBorrowerName(borrowerName);
        order.setBorrowerUserId(borrowerUserId);
        order.setBorrowerOrg(trim(request.getBorrowerOrg()));
        order.setBorrowerPhone(trim(request.getBorrowerPhone()));
        order.setDepartmentId(departmentId);
        order.setBorrowDate(request.getBorrowDate());
        order.setExpectedReturnDate(request.getExpectedReturnDate());
        order.setRemark(trim(request.getRemark()));
        order.setCreatorUserId(CurrentUserContext.require().getUserId());
        order.setRequestId(operationLog.currentRequestId());
        boolean autoApprove = canApprove();
        order.setStatus(autoApprove ? "APPROVED" : "PENDING");
        if (autoApprove) {
            order.setApproverUserId(CurrentUserContext.require().getUserId());
            order.setApprovedAt(BusinessTime.now());
            order.setApproverComment("创建人具备借用审批权限，系统自动通过");
        }
        borrows.insert(order);
        for (AssetDevice device : selected) {
            AssetBorrowItem item = new AssetBorrowItem();
            item.setOrderId(order.getId());
            item.setDeviceId(device.getId());
            item.setDeviceCode(device.getDeviceCode());
            item.setProductName(productNameOf(device));
            item.setPreviousStatus(device.getStatus());
            item.setPreviousWarehouseId(device.getWarehouseId());
            item.setPreviousDepartmentId(device.getDepartmentId());
            item.setPreviousUserId(device.getUserId());
            item.setPreviousCustodianId(device.getCustodianId());
            borrows.insertItem(item);
        }
        operationLog.record("BORROW_CREATE", String.valueOf(order.getId()), "创建借用单" + order.getBorrowNo());
        return getById(order.getId());
    }

    @Transactional
    public BorrowOrderView approve(Long id, InventoryOrderActionRequest request) {
        AssetBorrowOrder order = requireLocked(id);
        ensureReadable(borrows.selectViewById(id));
        requireVersion(order, request.getVersion());
        if (!"PENDING".equals(order.getStatus())) throw BusinessException.conflict("只有待审批的借用单可以审批");
        order.setStatus("APPROVED");
        order.setApproverUserId(CurrentUserContext.require().getUserId());
        order.setApprovedAt(BusinessTime.now());
        order.setApproverComment(trim(request.getReason()));
        update(order);
        operationLog.record("BORROW_APPROVE", String.valueOf(id), "审批通过借用单" + order.getBorrowNo());
        return getById(id);
    }

    @Transactional
    public BorrowOrderView reject(Long id, InventoryOrderActionRequest request) {
        AssetBorrowOrder order = requireLocked(id);
        ensureReadable(borrows.selectViewById(id));
        requireVersion(order, request.getVersion());
        if (!"PENDING".equals(order.getStatus())) throw BusinessException.conflict("只有待审批的借用单可以驳回");
        String reason = trim(request.getReason());
        if (reason == null) throw BusinessException.badRequest("请填写驳回原因");
        order.setStatus("REJECTED");
        order.setRejectReason(reason);
        order.setApproverUserId(CurrentUserContext.require().getUserId());
        order.setApprovedAt(BusinessTime.now());
        update(order);
        operationLog.record("BORROW_REJECT", String.valueOf(id), "驳回借用单" + order.getBorrowNo());
        return getById(id);
    }

    @Transactional
    public BorrowOrderView execute(Long id, InventoryOrderActionRequest request) {
        AssetBorrowOrder order = requireLocked(id);
        ensureReadable(borrows.selectViewById(id));
        requireVersion(order, request.getVersion());
        if (!"APPROVED".equals(order.getStatus())) throw BusinessException.conflict("只有已审批的借用单可以发放");
        String borrowNo = order.getBorrowNo();
        for (AssetBorrowItem item : borrows.selectItems(id)) {
            AssetDevice device = devices.selectById(item.getDeviceId());
            if (device == null || !"IN_STOCK".equals(device.getStatus())) {
                throw BusinessException.conflict("设备" + item.getDeviceCode() + "已不在库，无法借出");
            }
            if (borrows.borrowDevice(item.getDeviceId()) != 1) {
                throw BusinessException.conflict("设备" + item.getDeviceCode() + "状态已变化，请刷新后重试");
            }
            insertHistory(item.getDeviceId(), "BORROW", "BORROWED", borrowNo,
                    "借用发放：借用单" + borrowNo + "，借用人" + order.getBorrowerName());
        }
        order.setStatus("BORROWED");
        order.setExecutorUserId(CurrentUserContext.require().getUserId());
        order.setExecutedAt(BusinessTime.now());
        update(order);
        operationLog.record("BORROW_EXECUTE", String.valueOf(id), "发放借用单" + borrowNo);
        return getById(id);
    }

    @Transactional
    public BorrowOrderView returnDevices(Long id, BorrowReturnRequest request) {
        AssetBorrowOrder order = requireLocked(id);
        ensureReadable(borrows.selectViewById(id));
        requireVersion(order, request.getVersion());
        if (!"BORROWED".equals(order.getStatus())) throw BusinessException.conflict("只有已借出的借用单可以归还");
        LocalDate returnDate = request.getActualReturnDate();
        if (returnDate == null || returnDate.isBefore(order.getBorrowDate())) {
            throw BusinessException.badRequest("归还日期不能早于借用日期");
        }
        List<AssetBorrowItem> orderItems = borrows.selectItems(id);
        Map<Long, BorrowReturnRequest.ReturnItem> decisions = request.getItems().stream()
                .collect(Collectors.toMap(BorrowReturnRequest.ReturnItem::getDeviceId, Function.identity(), (a, b) -> b));
        if (decisions.size() != orderItems.size()) throw BusinessException.badRequest("请确认全部借用设备的归还状况");
        boolean needsWarehouse = request.getItems().stream().anyMatch(i -> !"MISSING".equals(i.getCondition()));
        if (needsWarehouse) {
            if (request.getWarehouseId() == null) throw BusinessException.badRequest("请选择归还入库的仓库");
            if (warehouses.selectById(request.getWarehouseId()) == null
                    || !Boolean.TRUE.equals(warehouses.selectById(request.getWarehouseId()).getStatus())) {
                throw BusinessException.badRequest("归还仓库不存在或已停用");
            }
            WhWarehouse warehouse = warehouses.selectById(request.getWarehouseId());
            scope.ensureDepartment(warehouse.getDepartmentId());
        }
        for (AssetBorrowItem item : orderItems) {
            BorrowReturnRequest.ReturnItem decision = decisions.get(item.getDeviceId());
            if (decision == null) throw BusinessException.badRequest("借用设备" + item.getDeviceCode() + "缺少归还状况");
            borrows.updateItemReturn(id, item.getDeviceId(), decision.getCondition(), trim(decision.getRemark()));
            if ("MISSING".equals(decision.getCondition())) {
                if (borrows.markMissing(item.getDeviceId()) != 1) throw BusinessException.conflict("设备" + item.getDeviceCode() + "状态已变化");
                insertHistory(item.getDeviceId(), "RETURN", "MISSING", order.getBorrowNo(),
                        "借用归还：设备缺失，借用单" + order.getBorrowNo());
            } else {
                if (borrows.returnToWarehouse(item.getDeviceId(), request.getWarehouseId()) != 1) {
                    throw BusinessException.conflict("设备" + item.getDeviceCode() + "状态已变化");
                }
                String condition = "DAMAGED".equals(decision.getCondition()) ? "设备损坏" : "设备正常";
                insertHistory(item.getDeviceId(), "RETURN", "IN_STOCK", order.getBorrowNo(),
                        "借用归还：" + condition + "，入库仓库" + request.getWarehouseId() + "，借用单" + order.getBorrowNo());
            }
        }
        order.setStatus("RETURNED");
        order.setReturnedByUserId(CurrentUserContext.require().getUserId());
        order.setActualReturnDate(returnDate);
        order.setReturnWarehouseId(request.getWarehouseId());
        order.setReturnRemark(trim(request.getRemark()));
        update(order);
        operationLog.record("BORROW_RETURN", String.valueOf(id), "归还借用单" + order.getBorrowNo());
        return getById(id);
    }

    @Transactional
    public BorrowOrderView cancel(Long id, InventoryOrderActionRequest request) {
        AssetBorrowOrder order = requireLocked(id);
        ensureReadable(borrows.selectViewById(id));
        requireVersion(order, request.getVersion());
        if (!CANCELABLE.contains(order.getStatus())) throw BusinessException.conflict("当前状态不能取消");
        order.setStatus("CANCELLED");
        String reason = trim(request.getReason());
        if (reason != null) order.setRemark((order.getRemark() == null ? "" : order.getRemark() + "；") + "取消原因：" + reason);
        update(order);
        operationLog.record("BORROW_CANCEL", String.valueOf(id), "取消借用单" + order.getBorrowNo());
        return getById(id);
    }

    private void decorate(BorrowOrderView view) {
        boolean overdue = "BORROWED".equals(view.getStatus())
                && view.getExpectedReturnDate() != null
                && view.getExpectedReturnDate().isBefore(BusinessTime.today());
        view.setOverdue(overdue);
        if (view.getDeviceCount() == null) view.setDeviceCount(0);
    }

    private BorrowOrderView.BorrowItemView toItemView(AssetBorrowItem item) {
        BorrowOrderView.BorrowItemView view = new BorrowOrderView.BorrowItemView();
        view.setId(item.getId());
        view.setDeviceId(item.getDeviceId());
        view.setDeviceCode(item.getDeviceCode());
        view.setProductName(item.getProductName());
        view.setPreviousStatus(item.getPreviousStatus());
        view.setPreviousWarehouseId(item.getPreviousWarehouseId());
        view.setReturnCondition(item.getReturnCondition());
        view.setReturnRemark(item.getReturnRemark());
        view.setReturnedAt(item.getReturnedAt());
        return view;
    }

    private void insertHistory(Long deviceId, String eventType, String toStatus, String businessNo, String detail) {
        AssetDeviceHistory history = new AssetDeviceHistory();
        history.setDeviceId(deviceId);
        history.setEventType(eventType);
        history.setToStatus(toStatus);
        history.setDetail(detail);
        history.setOperatorUserId(CurrentUserContext.require().getUserId());
        history.setRequestId(operationLog.currentRequestId());
        history.setBusinessType("BORROW");
        history.setBusinessNo(businessNo);
        devices.insertHistory(history);
    }

    private String productNameOf(AssetDevice device) {
        if (device.getProductId() != null) {
            MdProduct product = products.selectById(device.getProductId());
            if (product != null) return product.getProductName();
        }
        return device.getSourceProductName();
    }

    private void update(AssetBorrowOrder order) {
        if (borrows.update(order) != 1) throw BusinessException.conflict("借用单状态已变化，请刷新后重试");
    }

    private void requireVersion(AssetBorrowOrder order, Long version) {
        Long stored = order.getVersion() == null ? null : order.getVersion().longValue();
        if (version == null || !Objects.equals(stored, version)) {
            throw BusinessException.conflict("借用单已被其他人更新，请刷新后重试");
        }
    }

    private AssetBorrowOrder requireLocked(Long id) {
        AssetBorrowOrder order = borrows.selectForUpdate(id);
        if (order == null) throw BusinessException.notFound("借用单不存在");
        return order;
    }

    private void ensureReadable(BorrowOrderView view) {
        var current = CurrentUserContext.require();
        if ("ALL".equals(current.getDataScope())) return;
        if ("SELF".equals(current.getDataScope())) {
            if (!Objects.equals(current.getUserId(), view.getCreatorUserId())) {
                throw BusinessException.forbidden("没有访问该借用单的权限");
            }
            return;
        }
        List<Long> allowed = scope.departmentIds();
        if (view.getDepartmentId() == null || allowed == null || !allowed.contains(view.getDepartmentId())) {
            throw BusinessException.forbidden("没有访问该借用单的权限");
        }
    }

    private boolean canApprove() {
        var current = CurrentUserContext.require();
        return current.getRoles().contains("SYSTEM_ADMIN") || current.getPermissions().contains("asset.borrow.approve");
    }

    private String trim(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
