package com.campus.repair.module.material;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campus.repair.common.AuthContext;
import com.campus.repair.common.BusinessException;
import com.campus.repair.common.PageVO;
import com.campus.repair.common.Role;
import com.campus.repair.module.order.RepairOrder;
import com.campus.repair.module.order.RepairOrderMapper;
import com.campus.repair.module.order.statemachine.OrderStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import static com.campus.repair.module.material.MaterialRequest.Status.*;
import static com.campus.repair.module.material.MaterialStockLog.Kind.*;

@Service
@RequiredArgsConstructor
public class MaterialService {
    public enum Action { PURCHASE, RECEIVE, CANCEL_PURCHASE, ISSUE, CANCEL }

    private final MaterialItemMapper items;
    private final MaterialRequestMapper requests;
    private final MaterialStockLogMapper movements;
    private final RepairOrderMapper orders;

    public PageVO<MaterialItem> catalog(String keyword, long page, long pageSize) {
        Page<MaterialItem> result = items.selectPage(page(page, pageSize),
                new LambdaQueryWrapper<MaterialItem>()
                        .like(StringUtils.hasText(keyword), MaterialItem::getName, keyword)
                        .orderByAsc(MaterialItem::getName, MaterialItem::getId));
        return PageVO.from(result, Function.identity());
    }

    public MaterialItem create(String name, String unit) {
        MaterialItem item = new MaterialItem();
        item.setName(name.strip());
        item.setUnit(unit.strip());
        item.setStock(0);
        try {
            items.insert(item);
        } catch (DuplicateKeyException e) {
            throw BusinessException.conflict("同名器材已存在，请在名称中区分规格");
        }
        return item;
    }

    @Transactional
    public MaterialItem stockIn(Long id, int quantity, String operationKey) {
        MaterialItem item = lockItem(id);
        MaterialStockLog existing = movements.selectOne(new LambdaQueryWrapper<MaterialStockLog>()
                .eq(MaterialStockLog::getMaterialId, id)
                .eq(MaterialStockLog::getOperationKey, operationKey));
        if (existing != null) {
            if (existing.getQuantity() != quantity) {
                throw BusinessException.conflict("该入库请求已处理，数量与原记录不同");
            }
            return item;
        }
        changeStock(item, quantity, STOCK_IN, null, operationKey);
        return item;
    }

    public PageVO<MaterialStockLog> movements(Long id, long page, long pageSize) {
        if (items.selectById(id) == null) throw BusinessException.notFound("器材不存在");
        Page<MaterialStockLog> result = movements.selectPage(page(page, pageSize),
                new LambdaQueryWrapper<MaterialStockLog>().eq(MaterialStockLog::getMaterialId, id)
                        .orderByDesc(MaterialStockLog::getId));
        return PageVO.from(result, Function.identity());
    }

    @Transactional
    public MaterialRequest request(Long orderId, Long materialId, int quantity, String note, String operationKey) {
        RepairOrder order = lockOrder(orderId);
        Long workerId = order.getWorkerId();
        if (AuthContext.role() == Role.REPAIRER) requireWorker(order);
        Long creator = AuthContext.userId();
        String normalizedNote = StringUtils.hasText(note) ? note.strip() : null;
        MaterialRequest existing = requests.selectOne(new LambdaQueryWrapper<MaterialRequest>()
                .eq(MaterialRequest::getOrderId, orderId)
                .eq(MaterialRequest::getCreatedBy, creator)
                .eq(MaterialRequest::getOperationKey, operationKey));
        if (existing != null) {
            if (!Objects.equals(existing.getMaterialId(), materialId) || existing.getQuantity() != quantity
                    || !Objects.equals(existing.getNote(), normalizedNote)) {
                throw BusinessException.conflict("此申请编号已使用，请重新填写申请");
            }
            return existing;
        }
        requireActiveOrder(order, workerId);
        if (items.selectById(materialId) == null) throw BusinessException.notFound("器材不存在");

        // 同一工单的申请在工单行锁下串行检查，防止连点提交两张未发放申请。
        boolean hasOpenRequest = requests.exists(new LambdaQueryWrapper<MaterialRequest>()
                .eq(MaterialRequest::getOrderId, orderId)
                .eq(MaterialRequest::getWorkerId, workerId)
                .eq(MaterialRequest::getDispatchCount, order.getDispatchCount())
                .eq(MaterialRequest::getMaterialId, materialId)
                .in(MaterialRequest::getStatus, REQUESTED, PURCHASING));
        if (hasOpenRequest) throw BusinessException.conflict("该器材已有未发放申请");

        MaterialRequest request = new MaterialRequest();
        request.setOrderId(orderId);
        request.setMaterialId(materialId);
        request.setWorkerId(workerId);
        request.setDispatchCount(order.getDispatchCount());
        request.setCreatedBy(creator);
        request.setOperationKey(operationKey);
        request.setQuantity(quantity);
        request.setNote(normalizedNote);
        request.setStatus(REQUESTED);
        request.setVersion(0);
        request.setCreatedAt(LocalDateTime.now());
        requests.insert(request);
        return request;
    }

    public List<MaterialRequest.View> workerRequests(Long orderId) {
        RepairOrder order = orders.selectById(orderId);
        if (order == null) throw BusinessException.notFound("工单不存在");
        requireWorker(order);
        return requests.findForWorker(orderId, AuthContext.userId());
    }

    public PageVO<MaterialRequest.View> requests(Long orderId, MaterialRequest.Status status,
                                                  long page, long pageSize) {
        return PageVO.from(requests.findPage(page(page, pageSize), orderId, status), Function.identity());
    }

    @Transactional
    public MaterialRequest act(Long id, Action action, int version, Integer purchaseQuantity) {
        MaterialRequest snapshot = requests.selectById(id);
        if (snapshot == null) throw BusinessException.notFound("器材申请不存在");
        // 写入顺序固定为工单 → 申请 → 器材，避免与新申请或其他发放操作交叉加锁。
        RepairOrder order = lockOrder(snapshot.getOrderId());
        MaterialRequest request = requests.lockById(id);
        if (request.getVersion() != version) {
            throw BusinessException.conflict("申请已有更新，请刷新后重试");
        }

        switch (action) {
            case PURCHASE -> purchase(order, request, purchaseQuantity);
            case RECEIVE -> receive(request);
            case CANCEL_PURCHASE -> {
                requireStatus(request, PURCHASING, "当前申请没有进行中的采购");
                clearPurchase(request);
            }
            case ISSUE -> issue(order, request);
            case CANCEL -> {
                requireStatus(request, REQUESTED, "正在采购的申请须先处理到货或取消采购");
                request.setStatus(CANCELLED);
            }
        }
        request.setVersion(version + 1);
        requests.updateById(request);
        return request;
    }

    private void purchase(RepairOrder order, MaterialRequest request, Integer expectedQuantity) {
        requireStatus(request, REQUESTED, "当前申请不能登记采购");
        requireCurrentAssignment(order, request);
        int shortage = request.getQuantity() - lockItem(request.getMaterialId()).getStock();
        if (shortage <= 0) throw BusinessException.conflict("库存充足，可以直接发放");
        if (!Objects.equals(expectedQuantity, shortage)) {
            throw BusinessException.conflict("采购缺口已变化，请刷新数量后确认");
        }
        request.setPurchaseQuantity(shortage);
        request.setStatus(PURCHASING);
    }

    private void receive(MaterialRequest request) {
        requireStatus(request, PURCHASING, "只有采购中的申请可以到货入库");
        MaterialItem item = lockItem(request.getMaterialId());
        changeStock(item, request.getPurchaseQuantity(), PURCHASE_IN, request.getId(), null);
        clearPurchase(request);
    }

    private static void clearPurchase(MaterialRequest request) {
        request.setPurchaseQuantity(null);
        request.setStatus(REQUESTED);
    }

    private void issue(RepairOrder order, MaterialRequest request) {
        requireStatus(request, REQUESTED, "当前申请不能发放");
        requireCurrentAssignment(order, request);
        MaterialItem item = lockItem(request.getMaterialId());
        if (item.getStock() < request.getQuantity()) {
            throw BusinessException.conflict("库存不足，请登记采购或补充库存");
        }
        changeStock(item, request.getQuantity(), ISSUE, request.getId(), null);
        request.setStatus(ISSUED);
    }

    private void changeStock(MaterialItem item, int quantity, MaterialStockLog.Kind kind,
                             Long requestId, String operationKey) {
        long balance = (long) item.getStock() + (kind == ISSUE ? -quantity : quantity);
        if (balance > Integer.MAX_VALUE) throw BusinessException.conflict("器材库存超出可记录范围");
        item.setStock((int) balance);
        items.updateById(item);

        MaterialStockLog log = new MaterialStockLog();
        log.setMaterialId(item.getId());
        log.setRequestId(requestId);
        log.setOperatorId(AuthContext.userId());
        log.setKind(kind);
        log.setQuantity(quantity);
        log.setBalanceAfter(item.getStock());
        log.setOperationKey(operationKey);
        movements.insert(log);
    }

    private MaterialItem lockItem(Long id) {
        MaterialItem item = items.lockById(id);
        if (item == null) throw BusinessException.notFound("器材不存在");
        return item;
    }

    private RepairOrder lockOrder(Long id) {
        RepairOrder order = orders.selectOne(new LambdaQueryWrapper<RepairOrder>()
                .eq(RepairOrder::getId, id).last("FOR UPDATE"));
        if (order == null) throw BusinessException.notFound("工单不存在");
        return order;
    }

    private static void requireWorker(RepairOrder order) {
        if (!Objects.equals(order.getWorkerId(), AuthContext.userId())) {
            throw BusinessException.forbidden("只有当前承接维修工可以操作该工单的器材申请");
        }
    }

    private static void requireActiveOrder(RepairOrder order, Long workerId) {
        if (order.getStatus() != OrderStatus.PROCESSING || workerId == null
                || !Objects.equals(workerId, order.getWorkerId())) {
            throw BusinessException.conflict("工单已结束或承接人已变化，请核对器材申请");
        }
    }

    private static void requireCurrentAssignment(RepairOrder order, MaterialRequest request) {
        requireActiveOrder(order, request.getWorkerId());
        if (!Objects.equals(order.getDispatchCount(), request.getDispatchCount())) {
            throw BusinessException.conflict("工单已重新派单，请在本轮承接下重新申请器材");
        }
    }

    private static void requireStatus(MaterialRequest request, MaterialRequest.Status status, String message) {
        if (request.getStatus() != status) throw BusinessException.conflict(message);
    }

    private static <T> Page<T> page(long page, long size) {
        return new Page<>(Math.max(1, page), Math.max(1, Math.min(100, size)));
    }
}
