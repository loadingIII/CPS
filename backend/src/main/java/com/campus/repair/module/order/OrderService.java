package com.campus.repair.module.order;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.campus.repair.common.AuthContext;
import com.campus.repair.common.BusinessException;
import com.campus.repair.common.LoginUser;
import com.campus.repair.common.PageVO;
import com.campus.repair.common.Role;
import com.campus.repair.module.auth.SysUser;
import com.campus.repair.module.auth.UserMapper;
import com.campus.repair.module.kb.KbArticle;
import com.campus.repair.module.kb.KbArticleMapper;
import com.campus.repair.module.material.MaterialService;
import com.campus.repair.module.dict.Campus;
import com.campus.repair.module.dict.Skill;
import com.campus.repair.module.dict.SkillMapper;
import com.campus.repair.module.order.dto.AssignReq;
import com.campus.repair.module.order.dto.AuditReq;
import com.campus.repair.module.order.dto.DispatchInfoVO;
import com.campus.repair.module.order.dto.EvaluationReq;
import com.campus.repair.module.order.dto.FinishReq;
import com.campus.repair.module.order.dto.MapOrderVO;
import com.campus.repair.module.order.dto.MergeReq;
import com.campus.repair.module.order.dto.OrderCreatedVO;
import com.campus.repair.module.order.dto.PartReq;
import com.campus.repair.module.order.dto.ReasonReq;
import com.campus.repair.module.order.dto.ResubmitReq;
import com.campus.repair.module.order.dto.SubmitReq;
import com.campus.repair.module.notice.NotificationService;
import com.campus.repair.module.order.statemachine.OrderAction;
import com.campus.repair.module.order.statemachine.OrderStateMachine;
import com.campus.repair.module.order.statemachine.OrderStatus;
import com.campus.repair.module.worker.WorkerMapper;
import com.campus.repair.module.worker.WorkerProfile;
import com.campus.repair.module.worker.WorkerProfileMapper;
import com.campus.repair.module.worker.WorkerService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class OrderService {

    private final RepairOrderMapper orderMapper;
    private final AttachmentMapper attachmentMapper;
    private final OrderLogMapper logMapper;
    private final EvaluationMapper evaluationMapper;
    private final OrderStateMachine stateMachine;
    private final OrderLogService logService;
    private final SkillMapper skillMapper;
    private final UserMapper userMapper;
    private final WorkerMapper workerMapper;
    private final WorkerService workerService;
    private final WorkerProfileMapper profileMapper;
    private final IdempotentStore idempotentStore;
    private final DispatchProperties props;
    private final NotificationService notificationService;
    private final PartUsageMapper partUsageMapper;
    private final RevisitTaskMapper revisitTaskMapper;
    private final KbArticleMapper kbArticleMapper;
    private final MaterialService materialService;
    private final boolean aiAuditEnabled;

    public OrderService(RepairOrderMapper orderMapper, AttachmentMapper attachmentMapper,
                        OrderLogMapper logMapper, EvaluationMapper evaluationMapper,
                        OrderStateMachine stateMachine, OrderLogService logService,
                        SkillMapper skillMapper, UserMapper userMapper,
                        WorkerMapper workerMapper, WorkerService workerService,
                        WorkerProfileMapper profileMapper,
                        IdempotentStore idempotentStore, DispatchProperties props,
                        NotificationService notificationService,
                        PartUsageMapper partUsageMapper, RevisitTaskMapper revisitTaskMapper,
                        KbArticleMapper kbArticleMapper, MaterialService materialService,
                        @Value("${order-ai-audit.enabled:false}") boolean aiAuditEnabled) {
        this.orderMapper = orderMapper;
        this.attachmentMapper = attachmentMapper;
        this.logMapper = logMapper;
        this.evaluationMapper = evaluationMapper;
        this.stateMachine = stateMachine;
        this.logService = logService;
        this.skillMapper = skillMapper;
        this.userMapper = userMapper;
        this.workerMapper = workerMapper;
        this.workerService = workerService;
        this.profileMapper = profileMapper;
        this.idempotentStore = idempotentStore;
        this.props = props;
        this.notificationService = notificationService;
        this.partUsageMapper = partUsageMapper;
        this.revisitTaskMapper = revisitTaskMapper;
        this.kbArticleMapper = kbArticleMapper;
        this.materialService = materialService;
        this.aiAuditEnabled = aiAuditEnabled;
    }

    // ==================================================================
    // F2 报修提交
    // ==================================================================

    @Transactional
    public OrderCreatedVO submit(SubmitReq req) {
        if (StringUtils.hasText(req.clientToken())) {
            return idempotentStore.computeIfAbsent("order:token:" + req.clientToken(),
                    Duration.ofMinutes(5), () -> doSubmit(req));
        }
        return doSubmit(req);
    }

    private OrderCreatedVO doSubmit(SubmitReq req) {
        Long uid = AuthContext.userId();

        Campus campus = Campus.of(req.campus());
        if (campus == null) {
            throw BusinessException.param("校区无效");
        }
        Long skillCount = skillMapper.selectCount(new LambdaQueryWrapper<Skill>()
                .eq(Skill::getName, req.faultType())
                .eq(Skill::getEnabled, true));
        if (skillCount == null || skillCount == 0) {
            throw BusinessException.param("故障类型无效: " + req.faultType());
        }

        RepairOrder o = new RepairOrder();
        o.setReporterId(uid);
        o.setCampus(campus.name());
        o.setLocationText(Campus.format(campus.name(), req.locationDetail()));
        // 地图选点补充定位（选填，DB-02）：范围校验后保存
        if (req.mapLng() != null && req.mapLat() != null) {
            if (req.mapLng() < -180 || req.mapLng() > 180 || req.mapLat() < -90 || req.mapLat() > 90) {
                throw BusinessException.param("地图选点坐标超出范围");
            }
            o.setMapName(StringUtils.hasText(req.mapName()) ? req.mapName() : "地图选点");
            o.setMapLng(req.mapLng());
            o.setMapLat(req.mapLat());
        }
        o.setFaultType(req.faultType());
        o.setUrgency(req.urgency());
        o.setDescription(req.description());
        // R3：知识库来源与 AI 建议只做记录，不影响工单状态机
        o.setSourceKbId(req.sourceKbId());
        if (StringUtils.hasText(req.aiSuggestedType())) {
            o.setAiSuggestedType(req.aiSuggestedType().trim());
            o.setAiSuggestedUrgency("URGENT".equalsIgnoreCase(req.aiSuggestedUrgency())
                    ? "URGENT" : "NORMAL");
            o.setAiSuggestionUsed(Boolean.TRUE.equals(req.aiSuggestionUsed()));
        }
        o.setStatus(OrderStatus.PENDING_AUDIT);
        o.setIsOverdue(false);
        o.setVersion(0);
        o.setDispatchCount(0);
        o.setRejectCount(0);
        o.setSubmittedAt(LocalDateTime.now());
        if (aiAuditEnabled) {
            AiAuditResult screening = OrderAiAuditPolicy.screen(o, false);
            if (screening == null) {
                o.setAiAuditDecision(AiAuditDecision.QUEUED);
            } else {
                recordAiAudit(o, screening);
            }
        }

        // 工单号：BX+yyyyMMdd+4位序号，唯一键冲突重试（§2.3，Redis 降级为查库 max+1）
        String prefix = "BX" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        for (int attempt = 1; attempt <= 3; attempt++) {
            int seq = orderMapper.selectMaxSeqToday(prefix) + 1;
            if (seq > 9999) {
                throw new BusinessException(com.campus.repair.common.ErrorCode.SYSTEM_ERROR, "当日工单量已达上限");
            }
            o.setOrderNo(prefix + String.format("%04d", seq));
            try {
                orderMapper.insert(o);
                break;
            } catch (DuplicateKeyException e) {
                if (attempt == 3) {
                    throw new BusinessException(com.campus.repair.common.ErrorCode.SYSTEM_ERROR, "工单号生成冲突，请重试");
                }
            }
        }
        saveAttachments(o.getId(), req.imageUrls(), AttachmentType.REPORT);
        logService.log(o.getId(), OrderAction.SUBMIT, uid, AuthContext.role(), null);
        if (o.getAiAuditDecision() == AiAuditDecision.REVIEW) {
            logService.log(o.getId(), OrderAction.AI_REVIEW, null, null, o.getAiAuditReason());
        }
        return new OrderCreatedVO(o.getId(), o.getOrderNo());
    }

    @Transactional
    public void resubmit(Long orderId, ResubmitReq req) {
        RepairOrder o = load(orderId);

        Campus campus = Campus.of(req.campus());
        if (campus == null) {
            throw BusinessException.param("校区无效");
        }
        Long skillCount = skillMapper.selectCount(new LambdaQueryWrapper<Skill>()
                .eq(Skill::getName, req.faultType())
                .eq(Skill::getEnabled, true));
        if (skillCount == null || skillCount == 0) {
            throw BusinessException.param("故障类型无效: " + req.faultType());
        }

        String newLocation = Campus.format(campus.name(), req.locationDetail());
        // 位置变了，旧地图选点坐标会指错地方，一并清空
        if (!newLocation.equals(o.getLocationText())) {
            o.setMapName(null);
            o.setMapLng(null);
            o.setMapLat(null);
        }
        o.setCampus(campus.name());
        o.setLocationText(newLocation);
        o.setFaultType(req.faultType());
        o.setUrgency(req.urgency());
        o.setDescription(req.description());
        boolean needsRecheck = aiAuditEnabled || o.getAiAuditDecision() != null;
        o.setAiAuditDecision(needsRecheck ? AiAuditDecision.REVIEW : null);
        o.setAiAuditReason(needsRecheck ? "工单已补充重报，交由人工复核" : null);
        o.setAiAuditConfidence(null);
        o.setAiAuditedAt(null);

        attachmentMapper.delete(new LambdaQueryWrapper<Attachment>()
                .eq(Attachment::getOrderId, orderId)
                .eq(Attachment::getType, AttachmentType.REPORT));
        transition(o, OrderAction.RESUBMIT, null, null);
        saveAttachments(orderId, req.imageUrls(), AttachmentType.REPORT);
    }

    // ==================================================================
    // 查询
    // ==================================================================

    /** 我的报修（F6-2） */
    public PageVO<OrderListVO> pageMy(OrderStatus status, long page, long pageSize) {
        Page<RepairOrder> p = orderMapper.selectPage(new Page<>(page, pageSize),
                new LambdaQueryWrapper<RepairOrder>()
                        .eq(RepairOrder::getReporterId, AuthContext.userId())
                        .eq(status != null, RepairOrder::getStatus, status)
                        .orderByDesc(RepairOrder::getSubmittedAt));
        return new PageVO<>(toListVOs(p.getRecords()), p.getTotal());
    }

    /**
     * 管理视角工单列表（F3-1 审核队列复用）。
     * dispatchState 用于把「待派单」与「已派待接」拆成两个队列。
     */
    public PageVO<OrderListVO> pageAdmin(OrderStatus status, Urgency urgency, String faultType,
                                         String keyword, DispatchState dispatchState, AiAuditDecision aiAuditDecision,
                                         Boolean approved, long page, long pageSize) {
        LambdaQueryWrapper<RepairOrder> w = new LambdaQueryWrapper<RepairOrder>()
                .eq(status != null, RepairOrder::getStatus, status)
                .in(Boolean.TRUE.equals(approved), RepairOrder::getStatus,
                        OrderStatus.PENDING, OrderStatus.PROCESSING, OrderStatus.COMPLETED,
                        OrderStatus.EVALUATED)
                .eq(urgency != null, RepairOrder::getUrgency, urgency)
                .eq(aiAuditDecision != null, RepairOrder::getAiAuditDecision, aiAuditDecision)
                .eq(StringUtils.hasText(faultType), RepairOrder::getFaultType, faultType);
        if (dispatchState != null) {
            switch (dispatchState) {
                case POOL -> w.eq(RepairOrder::getStatus, OrderStatus.PENDING)
                        .isNull(RepairOrder::getWorkerId);
                case OFFERED -> w.eq(RepairOrder::getStatus, OrderStatus.PENDING)
                        .isNotNull(RepairOrder::getWorkerId);
                case TAKEN -> w.isNotNull(RepairOrder::getWorkerId);
                default -> { }
            }
        }
        if (StringUtils.hasText(keyword)) {
            List<Long> reporterIds = userMapper.selectList(new LambdaQueryWrapper<SysUser>()
                            .like(SysUser::getName, keyword))
                    .stream().map(SysUser::getId).toList();
            w.and(x -> {
                x.like(RepairOrder::getOrderNo, keyword)
                        .or().like(RepairOrder::getLocationText, keyword);
                if (!reporterIds.isEmpty()) {
                    x.or().in(RepairOrder::getReporterId, reporterIds);
                }
            });
        }
        if (dispatchState == DispatchState.OFFERED) {
            w.orderByAsc(RepairOrder::getAssignExpiresAt);
        } else if (status == OrderStatus.PENDING_AUDIT || status == OrderStatus.PENDING) {
            w.orderByDesc(RepairOrder::getUrgency).orderByAsc(RepairOrder::getSubmittedAt);
        } else {
            w.orderByDesc(RepairOrder::getSubmittedAt);
        }
        Page<RepairOrder> p = orderMapper.selectPage(new Page<>(page, pageSize), w);
        return new PageVO<>(toListVOs(p.getRecords()), p.getTotal());
    }

    /** 管理工作台统计：全量状态、近 7 日趋势与近 30 日故障类型分布。 */
    public OrderStatisticsVO statistics() {
        List<Map<String, Object>> statusRows = orderMapper.countByStatus();
        List<OrderStatisticsVO.StatusCount> statuses = statusRows.stream()
                .map(row -> new OrderStatisticsVO.StatusCount(
                        String.valueOf(row.get("status")), countValue(row.get("total"))))
                .toList();
        long total = statuses.stream().mapToLong(OrderStatisticsVO.StatusCount::count).sum();

        LocalDate today = LocalDate.now();
        LocalDateTime tomorrow = today.plusDays(1).atStartOfDay();
        LocalDateTime weekStart = today.minusDays(6).atStartOfDay();
        Map<String, Long> dailyCounts = orderMapper.countBySubmittedDay(weekStart, tomorrow).stream()
                .collect(Collectors.toMap(row -> String.valueOf(row.get("day")),
                        row -> countValue(row.get("total"))));
        List<OrderStatisticsVO.DailyCount> daily = new ArrayList<>(7);
        for (int offset = 6; offset >= 0; offset--) {
            String day = today.minusDays(offset).toString();
            daily.add(new OrderStatisticsVO.DailyCount(day, dailyCounts.getOrDefault(day, 0L)));
        }

        LocalDateTime monthStart = today.minusDays(29).atStartOfDay();
        List<OrderStatisticsVO.FaultTypeCount> faultTypes = orderMapper.countByFaultType(monthStart, tomorrow).stream()
                .map(row -> new OrderStatisticsVO.FaultTypeCount(
                        row.get("faultType") == null ? "未分类" : String.valueOf(row.get("faultType")),
                        countValue(row.get("total"))))
                .toList();

        return new OrderStatisticsVO(total, orderMapper.countPendingPool(), statuses, daily, faultTypes);
    }

    private long countValue(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }

    /**
     * 维修工：我的工单（F5-1）。
     * 已完成页签同时返回 EVALUATED，避免评价后记录从师傅列表消失。
     */
    public PageVO<OrderListVO> mineAssigned(OrderStatus status, long page, long pageSize) {
        OrderStatus st = status == null ? OrderStatus.PENDING : status;
        Long me = AuthContext.userId();
        // 「已结束」= 我完工的 + 我转出的（转单会清空 worker_id，只按 worker_id 查会漏单）
        if (st == OrderStatus.COMPLETED) {
            return myEndedOrders(me, page, pageSize);
        }
        LambdaQueryWrapper<RepairOrder> w = new LambdaQueryWrapper<RepairOrder>()
                .eq(RepairOrder::getWorkerId, me)
                .eq(RepairOrder::getStatus, st);
        if (st == OrderStatus.PENDING) {
            w.orderByDesc(RepairOrder::getUrgency).orderByAsc(RepairOrder::getAssignedAt);
        } else {
            w.orderByDesc(RepairOrder::getSubmittedAt);
        }
        Page<RepairOrder> p = orderMapper.selectPage(new Page<>(page, pageSize), w);
        return new PageVO<>(toListVOs(p.getRecords()), p.getTotal());
    }

    /** 已结束列表：完工/已评价（我的）+ 我转出的单，按结束时间倒序；endKind 区分两种结束方式 */
    private PageVO<OrderListVO> myEndedOrders(Long me, long page, long pageSize) {
        Map<Long, String> kind = new HashMap<>();
        Map<Long, LocalDateTime> endAt = new HashMap<>();
        List<RepairOrder> orders = new ArrayList<>();

        List<RepairOrder> done = orderMapper.selectList(new LambdaQueryWrapper<RepairOrder>()
                .eq(RepairOrder::getWorkerId, me)
                .in(RepairOrder::getStatus, OrderStatus.COMPLETED, OrderStatus.EVALUATED));
        for (RepairOrder o : done) {
            kind.put(o.getId(), "COMPLETED");
            LocalDateTime t = o.getCompletedAt() != null ? o.getCompletedAt()
                    : (o.getRatedAt() != null ? o.getRatedAt() : o.getSubmittedAt());
            endAt.put(o.getId(), t);
            orders.add(o);
        }

        List<OrderLog> transfers = logMapper.selectList(new LambdaQueryWrapper<OrderLog>()
                .eq(OrderLog::getOperatorId, me)
                .eq(OrderLog::getAction, OrderAction.TRANSFER.label())
                .orderByDesc(OrderLog::getCreatedAt));
        for (OrderLog l : transfers) {
            if (kind.containsKey(l.getOrderId())) {
                continue;
            }
            RepairOrder o = orderMapper.selectById(l.getOrderId());
            if (o == null) {
                continue;
            }
            kind.put(o.getId(), "TRANSFERRED");
            endAt.put(o.getId(), l.getCreatedAt());
            orders.add(o);
        }

        orders.sort((a, b) -> {
            LocalDateTime ta = endAt.get(a.getId());
            LocalDateTime tb = endAt.get(b.getId());
            if (ta == null) {
                return tb == null ? 0 : 1;
            }
            return tb == null ? -1 : tb.compareTo(ta);
        });

        long total = orders.size();
        int from = (int) Math.min(total, Math.max(0L, (page - 1) * pageSize));
        int to = (int) Math.min(total, from + pageSize);
        List<OrderListVO> rows = toListVOs(orders.subList(from, to));
        for (OrderListVO v : rows) {
            v.setEndKind(kind.get(v.getId()));
            v.setEndedAt(endAt.get(v.getId()));
        }
        return new PageVO<>(rows, total);
    }

    /** 工单详情（本人相关单/管理员） */
    public OrderDetailVO detail(Long orderId) {
        RepairOrder o = load(orderId);
        checkReadPermission(o);
        return buildDetail(o);
    }

    /** 状态时间线（F6-1） */
    public List<OrderLogVO> logs(Long orderId) {
        RepairOrder o = load(orderId);
        checkReadPermission(o);
        return logMapper.selectByOrderId(orderId);
    }

    // ==================================================================
    // 状态机动作
    // ==================================================================

    @Transactional
    public void audit(Long orderId, AuditReq req) {
        RepairOrder o = load(orderId);
        boolean pass = Boolean.TRUE.equals(req.pass());
        transition(o, pass ? OrderAction.AUDIT_PASS : OrderAction.AUDIT_REJECT,
                pass ? null : req.reason(), null);
        notifyAudit(o, pass, req.reason());
    }

    @Transactional
    public void applyAiAudit(Long orderId, int expectedVersion, AiAuditResult result) {
        RepairOrder o = orderMapper.selectById(orderId);
        if (o == null || o.getVersion() != expectedVersion || o.getStatus() != OrderStatus.PENDING_AUDIT
                || o.getAiAuditDecision() != AiAuditDecision.QUEUED) {
            return;
        }
        recordAiAudit(o, result);
        OrderAction action = switch (result.decision()) {
            case APPROVED -> OrderAction.AUDIT_PASS;
            case REJECTED -> OrderAction.AUDIT_REJECT;
            case REVIEW -> OrderAction.AI_REVIEW;
            case QUEUED -> throw new IllegalArgumentException("排队中不是审核结果");
        };
        transition(o, action, result.reason(), null, Role.SYS_ADMIN, null, null, null);
        if (action != OrderAction.AI_REVIEW) {
            notifyAudit(o, action == OrderAction.AUDIT_PASS, result.reason());
        }
    }

    private void recordAiAudit(RepairOrder order, AiAuditResult result) {
        order.setAiAuditDecision(result.decision());
        order.setAiAuditReason(result.reason());
        order.setAiAuditConfidence(result.confidence());
        order.setAiAuditedAt(LocalDateTime.now());
    }

    private void notifyAudit(RepairOrder o, boolean pass, String reason) {
        if (pass) {
            notificationService.notifyUser(o.getReporterId(), NotificationService.AUDIT_PASS,
                    "工单 " + o.getOrderNo() + " 审核通过，已进入待派单", o.getId());
        } else {
            notificationService.notifyUser(o.getReporterId(), NotificationService.AUDIT_REJECT,
                    "工单 " + o.getOrderNo() + " 被驳回：" + reason, o.getId());
        }
    }

    @Transactional
    public void cancel(Long orderId) {
        RepairOrder o = load(orderId);
        Long reporterId = o.getReporterId();
        Long workerId = o.getWorkerId();
        String orderNo = o.getOrderNo();
        transition(o, OrderAction.CANCEL, null, null);

        LoginUser op = AuthContext.get();
        // 管理员作废：报修人和（若已派单）师傅都要知道，避免白跑
        if (!op.userId().equals(reporterId)) {
            notificationService.notifyUser(reporterId, NotificationService.CANCEL,
                    "工单 " + orderNo + " 已被管理员作废", orderId);
        }
        if (workerId != null) {
            notificationService.notifyUser(workerId, NotificationService.CANCEL,
                    "工单 " + orderNo + " 已作废，请停止上门处理", orderId);
        }
    }

    @Transactional
    public void abandon(Long orderId) {
        transition(load(orderId), OrderAction.ABANDON, null, null);
    }

    public List<com.campus.repair.module.worker.dto.EligibleWorkerVO> eligibleWorkers(Long orderId) {
        return workerService.eligibleWorkersForOrder(load(orderId));
    }

    /**
     * 手动派单（F4-2，支持改派）。
     *
     * <p>并发安全：先锁目标师傅的容量行（worker_profile FOR UPDATE），再校验负载、条件更新工单。
     * 锁序固定 worker → order，事务内只锁一个师傅，避免死锁。
     */
    @Transactional
    public void assign(Long orderId, AssignReq req) {
        WorkerProfile target = profileMapper.selectForUpdate(req.workerId());
        if (target == null) {
            throw BusinessException.param("所选维修工不存在或未建立档案");
        }

        RepairOrder o = load(orderId);
        if (o.getStatus() != OrderStatus.PENDING) {
            throw BusinessException.conflict("工单当前状态[" + o.getStatus().label() + "]不允许派单");
        }
        if (req.workerId().equals(o.getWorkerId())) {
            return; // 重复派给同一人：幂等，不重置接单倒计时
        }
        boolean reassign = o.getWorkerId() != null;
        Long previousWorkerId = o.getWorkerId();
        if (reassign && !StringUtils.hasText(req.reason())) {
            throw BusinessException.param("改派必须填写理由");
        }

        List<String> reasons = workerService.failReasons(req.workerId(), o, false);
        if (!reasons.isEmpty()) {
            throw BusinessException.param("该维修工不可派单：" + String.join("；", reasons));
        }
        long load = orderMapper.countActiveByWorker(req.workerId(), orderId);
        if (load >= target.getLoadLimit()) {
            throw BusinessException.conflict("负载已满（" + load + "/" + target.getLoadLimit() + "）");
        }

        String remark = reassign
                ? "改派自 " + workerName(o.getWorkerId())
                    + (StringUtils.hasText(req.reason()) ? "：" + req.reason() : "")
                : "派给 " + workerName(req.workerId())
                    + (StringUtils.hasText(req.reason()) ? "：" + req.reason() : "");

        o.setDispatchSource(DispatchSource.MANUAL);
        o.setDispatchCount(nvl(o.getDispatchCount()) + 1);
        o.setAssignExpiresAt(LocalDateTime.now()
                .plusMinutes(props.acceptTimeoutMinutes(o.getUrgency())));
        transition(o, OrderAction.ASSIGN, remark, req.workerId());
        notificationService.notifyUser(req.workerId(), NotificationService.ASSIGN,
                "新工单 " + o.getOrderNo() + "（" + o.getLocationText() + "）已派给你，请及时接单",
                o.getId());
        // 改派：原师傅必须收到通知，否则可能已经在上门路上
        if (reassign && previousWorkerId != null && !previousWorkerId.equals(req.workerId())) {
            notificationService.notifyUser(previousWorkerId, NotificationService.REASSIGN,
                    "工单 " + o.getOrderNo() + " 已改派给其他师傅，无需继续处理", o.getId());
        }
    }

    @Transactional
    public void accept(Long orderId) {
        RepairOrder o = load(orderId);
        o.setDueAt(LocalDateTime.now().plusHours(props.slaHours(o.getUrgency())));
        // 超时回收后重新派单：新一轮从接单时刻重新计时，清掉上一轮的迟到标记
        o.setIsOverdue(false);
        transition(o, OrderAction.ACCEPT, null, null);
        notificationService.notifyUser(o.getReporterId(), NotificationService.ACCEPT,
                "维修工 " + workerName(o.getWorkerId()) + " 已接单，工单 " + o.getOrderNo() + " 处理中",
                o.getId());
    }

    /** 维修工工单地图：仅本人已承接（待接/在办）的坐标点 */
    public List<MapOrderVO> workerMap() {
        Long uid = AuthContext.userId();
        List<RepairOrder> mine = orderMapper.selectList(new LambdaQueryWrapper<RepairOrder>()
                .eq(RepairOrder::getWorkerId, uid)
                .in(RepairOrder::getStatus, OrderStatus.PENDING, OrderStatus.PROCESSING)
                .orderByDesc(RepairOrder::getUrgency));

        List<MapOrderVO> result = new ArrayList<>();
        for (RepairOrder o : mine) {
            addMapPoint(result, o, "MINE");
        }
        return result;
    }

    /** 组装地图点：工单自带选点坐标优先，否则回退校区默认中心坐标；无有效校区则跳过 */
    private void addMapPoint(List<MapOrderVO> list, RepairOrder o, String kind) {
        Double lng = o.getMapLng();
        Double lat = o.getMapLat();
        if (lng == null || lat == null) {
            Map<String, Object> geo = Campus.geo(o.getCampus());
            if (geo == null) {
                return;
            }
            lng = ((Number) geo.get("lng")).doubleValue();
            lat = ((Number) geo.get("lat")).doubleValue();
        }
        list.add(new MapOrderVO(o.getId(), o.getOrderNo(), o.getStatus().label(),
                o.getUrgency().name(), o.getLocationText(), o.getFaultType(),
                o.getMapName(), lng, lat, kind));
    }

    @Transactional
    public void rejectAssign(Long orderId, ReasonReq req) {
        RepairOrder o = load(orderId);
        o.setRejectCount(nvl(o.getRejectCount()) + 1);
        transition(o, OrderAction.REJECT_ASSIGN, req.reason(), null);
        notificationService.notifyAdmins(NotificationService.REJECT,
                "工单 " + o.getOrderNo() + " 被拒单：" + req.reason() + "，已回待派单池", o.getId());
    }

    @Transactional
    public void finish(Long orderId, FinishReq req) {
        RepairOrder o = load(orderId);
        // 超时回收任务每 2 分钟跑一次，两分钟窗口内仍可能迟到完工，这里兜底留超时标记
        boolean late = o.getDueAt() != null && LocalDateTime.now().isAfter(o.getDueAt())
                && !Boolean.TRUE.equals(o.getIsOverdue());
        if (late) {
            o.setIsOverdue(true);
        }
        o.setFinishSummary(req.summary());
        transition(o, OrderAction.FINISH, req.summary(), null);
        saveAttachments(orderId, req.finishImageUrls(), AttachmentType.FINISH);
        saveParts(orderId, req.parts());
        if (late) {
            logService.log(orderId, OrderAction.OVERDUE, AuthContext.userId(), AuthContext.role(),
                    "完工时已超过处理截止时间，标记超时");
        }
        notificationService.notifyUser(o.getReporterId(), NotificationService.FINISH,
                "工单 " + o.getOrderNo() + " 已完工，请查看完工照片并评价", o.getId());
    }

    /**
     * 处理超时回收（由 {@link DispatchScheduler} 调用）：处理中且已过 due_at 的工单回到待派单池，
     * 清空承接信息、保留 is_overdue 供派单池标红，由管理员重新派给其他师傅。
     *
     * @return 真正回收了返回 true；工单已完工/已改派/未到截止时间返回 false
     */
    @Transactional
    public boolean recycleOverdue(Long orderId) {
        RepairOrder o = orderMapper.selectById(orderId);
        if (o == null || o.getStatus() != OrderStatus.PROCESSING) {
            return false;
        }
        if (o.getDueAt() == null || LocalDateTime.now().isBefore(o.getDueAt())) {
            return false;
        }
        Long workerId = o.getWorkerId();
        String orderNo = o.getOrderNo();
        // 记在超时师傅名下（角色 SYSTEM）：时间线显示"张三（系统）"，并进入该单 24 小时冷却名单
        transition(o, OrderAction.RECYCLE_OVERDUE, "处理超时自动回收，工单已回到待派单池",
                null, Role.SYS_ADMIN, null, workerId, null);

        notificationService.notifyAdmins(NotificationService.OVERDUE,
                "工单 " + orderNo + " 处理超时，已回收至待派单池，请重新派单", orderId);
        if (workerId != null) {
            notificationService.notifyUser(workerId, NotificationService.OVERDUE,
                    "工单 " + orderNo + " 处理超时，已从你的任务中回收", orderId);
        }
        notificationService.notifyUser(o.getReporterId(), NotificationService.OVERDUE,
                "工单 " + orderNo + " 未能按时完成，已重新安排维修师傅", orderId);
        return true;
    }

    /** 配件随完工一起落库；名称为空的行直接忽略 */
    private void saveParts(Long orderId, List<PartReq> parts) {
        if (parts == null || parts.isEmpty()) {
            return;
        }
        for (PartReq req : parts) {
            if (req == null || !StringUtils.hasText(req.partName())) {
                continue;
            }
            PartUsage part = new PartUsage();
            part.setOrderId(orderId);
            part.setPartName(req.partName().trim());
            part.setQuantity(req.quantity() == null ? 1 : Math.max(1, Math.min(99, req.quantity())));
            partUsageMapper.insert(part);
        }
    }

    @Transactional
    public void transfer(Long orderId, ReasonReq req) {
        RepairOrder o = load(orderId);
        Long workerId = o.getWorkerId();
        Integer round = o.getDispatchCount();
        transition(o, OrderAction.TRANSFER, req.reason(), null);
        // 转单联动：本轮未发放的申请自动取消；已发放的挂起「待确认归还」，由原师傅确认归还或已使用
        materialService.cancelOpenOnTransfer(orderId, workerId, round);
        int pendingReturn = materialService.markReturnPendingOnTransfer(orderId, workerId, round);
        if (pendingReturn > 0 && workerId != null) {
            notificationService.notifyUser(workerId, NotificationService.REASSIGN,
                    "工单 " + o.getOrderNo() + " 已转出：你领用的 " + pendingReturn
                            + " 项器材待确认，请选择归还或已用于本单", o.getId());
        }
        notificationService.notifyAdmins(NotificationService.REJECT,
                "工单 " + o.getOrderNo() + " 被转单：" + req.reason() + "，已回待派单池", o.getId());
    }

    @Transactional
    public void evaluate(Long orderId, EvaluationReq req) {
        RepairOrder o = load(orderId);
        Long exists = evaluationMapper.selectCount(new LambdaQueryWrapper<Evaluation>()
                .eq(Evaluation::getOrderId, orderId));
        if (exists != null && exists > 0) {
            throw BusinessException.conflict("该工单已评价");
        }
        transition(o, OrderAction.RATE, null, null);
        Evaluation e = new Evaluation();
        e.setOrderId(orderId);
        e.setRating(req.rating());
        e.setContent(req.content());
        e.setTags(req.tags() == null || req.tags().isEmpty() ? null : String.join(",", req.tags()));
        e.setIsDefault(false);
        evaluationMapper.insert(e);
        // 更新维修工综合评分（§2.6）
        if (o.getWorkerId() != null) {
            workerMapper.recalcScore(o.getWorkerId());
        }
        // R2-F7-3：差评（≤2 星）自动生成回访任务
        if (req.rating() != null && req.rating() <= 2) {
            RevisitTask task = new RevisitTask();
            task.setOrderId(orderId);
            task.setWorkerId(o.getWorkerId());
            task.setRating(req.rating());
            task.setStatus("PENDING");
            task.setCreatedAt(LocalDateTime.now());
            revisitTaskMapper.insert(task);
            notificationService.notifyAdmins(NotificationService.REVISIT,
                    "工单 " + o.getOrderNo() + " 收到 " + req.rating() + " 星差评，已生成回访任务",
                    orderId);
        }
        if (o.getWorkerId() != null) {
            notificationService.notifyUser(o.getWorkerId(), NotificationService.RATE,
                    "工单 " + o.getOrderNo() + " 收到 " + req.rating() + " 星评价", orderId);
        }
    }

    public Evaluation getEvaluation(Long orderId) {
        RepairOrder o = load(orderId);
        checkReadPermission(o);
        return evaluationMapper.selectOne(new LambdaQueryWrapper<Evaluation>()
                .eq(Evaluation::getOrderId, orderId));
    }

    /** 派单调度信息：子状态、来源、次数、剩余接单时间 */
    public DispatchInfoVO dispatchInfo(Long orderId) {
        RepairOrder o = load(orderId);
        checkReadPermission(o);
        long remain = 0;
        if (o.getAssignExpiresAt() != null) {
            remain = Math.max(0, Duration.between(LocalDateTime.now(), o.getAssignExpiresAt()).getSeconds());
        }
        return new DispatchInfoVO(
                o.getId(),
                DispatchState.of(o),
                o.getDispatchSource(),
                o.getAssignExpiresAt(),
                o.getDueAt(),
                nvl(o.getDispatchCount()),
                nvl(o.getRejectCount()),
                nvl(o.getDispatchCount()) >= props.getHardOrderThreshold(),
                remain);
    }

    // ==================================================================
    // R2 增量：催单 / 重复合并 / 配件 / 差评回访
    // ==================================================================

    /**
     * 报修人催单（R2-F6-4）：同一单 2 小时内限 1 次、每日最多 3 次。
     */
    @Transactional
    public void urge(Long orderId) {
        RepairOrder o = load(orderId);
        LoginUser op = AuthContext.get();
        if (!op.userId().equals(o.getReporterId())) {
            throw BusinessException.forbidden("只能催自己的工单");
        }
        if (o.getStatus() != OrderStatus.PENDING && o.getStatus() != OrderStatus.PROCESSING) {
            throw BusinessException.conflict("工单当前状态[" + o.getStatus().label() + "]无需催单");
        }
        LocalDateTime now = LocalDateTime.now();
        int recent = logMapper.countActionSince(orderId, OrderAction.URGE.label(), now.minusHours(2));
        if (recent > 0) {
            throw BusinessException.conflict("2 小时内已催过单，请耐心等待师傅处理");
        }
        int today = logMapper.countActionSince(orderId, OrderAction.URGE.label(), now.toLocalDate().atStartOfDay());
        if (today >= 3) {
            throw BusinessException.conflict("该工单今日催单次数已达上限");
        }
        logService.log(orderId, OrderAction.URGE, op.userId(), op.role(), "报修人催单");
        if (o.getWorkerId() != null) {
            notificationService.notifyUser(o.getWorkerId(), NotificationService.URGE,
                    "报修人催单：工单 " + o.getOrderNo() + "（" + o.getLocationText() + "）", orderId);
        }
        notificationService.notifyAdmins(NotificationService.URGE,
                "报修人催单：工单 " + o.getOrderNo() + "（" + o.getLocationText() + "）", orderId);
    }

    /**
     * 重复工单合并（R2-F3-3）：副单关联主单并作废。
     *
     * <p>业务约束：主单必须是仍在流转中的工单（待处理/处理中），避免并到已驳回或已完成的单；
     * 副单的报修图与描述摘要会补到主单，防止师傅按主单上门时漏掉信息。
     */
    @Transactional
    public void merge(Long orderId, MergeReq req) {
        if (orderId.equals(req.mainOrderId())) {
            throw BusinessException.param("不能把工单合并到自己");
        }
        RepairOrder sub = load(orderId);
        RepairOrder main = load(req.mainOrderId());
        if (!sub.getCampus().equals(main.getCampus())) {
            throw BusinessException.param("只能合并同一校区的工单");
        }
        if (sub.getStatus() == OrderStatus.CANCELLED || sub.getStatus() == OrderStatus.EVALUATED) {
            throw BusinessException.conflict("当前工单已结束，不能合并");
        }
        if (sub.getStatus() == OrderStatus.COMPLETED || sub.getStatus() == OrderStatus.REJECTED) {
            throw BusinessException.conflict("只有待审核、待处理、处理中的工单可以合并");
        }
        if (main.getStatus() != OrderStatus.PENDING && main.getStatus() != OrderStatus.PROCESSING) {
            throw BusinessException.conflict("主工单必须处于待处理或处理中，已驳回/已完成/已取消的单不能作为主单");
        }

        LoginUser op = AuthContext.get();
        Long subWorkerId = sub.getWorkerId();
        Long mainWorkerId = main.getWorkerId();

        // 副单报修图补到主单（同一 URL 复制记录，保留副单历史）
        List<Attachment> subImages = attachmentMapper.selectList(new LambdaQueryWrapper<Attachment>()
                .eq(Attachment::getOrderId, orderId)
                .eq(Attachment::getType, AttachmentType.REPORT));
        for (Attachment img : subImages) {
            Attachment copy = new Attachment();
            copy.setOrderId(main.getId());
            copy.setUrl(img.getUrl());
            copy.setType(AttachmentType.REPORT);
            attachmentMapper.insert(copy);
        }

        String remark = "合并至主单 " + main.getOrderNo()
                + (StringUtils.hasText(req.reason()) ? "：" + req.reason() : "");
        sub.setMainOrderId(main.getId());
        transition(sub, OrderAction.CANCEL, remark, null);
        logService.log(orderId, OrderAction.MERGE, op.userId(), op.role(), remark);
        logService.log(main.getId(), OrderAction.MERGE, op.userId(), op.role(),
                "合并来自 " + sub.getOrderNo() + "（" + sub.getLocationText() + "）："
                        + excerpt(sub.getDescription(), 80));

        notificationService.notifyUser(sub.getReporterId(), NotificationService.MERGE,
                "工单 " + sub.getOrderNo() + " 与 " + main.getOrderNo() + " 重复，已合并至主单", main.getId());
        notificationService.notifyUser(main.getReporterId(), NotificationService.MERGE,
                "您的工单 " + main.getOrderNo() + " 合并了一条重复报修 " + sub.getOrderNo()
                        + "，现场照片与描述已补充", main.getId());
        if (subWorkerId != null && !subWorkerId.equals(mainWorkerId)) {
            notificationService.notifyUser(subWorkerId, NotificationService.MERGE,
                    "工单 " + sub.getOrderNo() + " 已并入 " + main.getOrderNo() + "，无需继续处理该单",
                    main.getId());
        }
        if (mainWorkerId != null && !mainWorkerId.equals(subWorkerId)) {
            notificationService.notifyUser(mainWorkerId, NotificationService.MERGE,
                    "工单 " + main.getOrderNo() + " 新增了重复报修 " + sub.getOrderNo()
                            + " 的照片与描述，请查看后再上门", main.getId());
        }
    }

    private String excerpt(String text, int max) {
        if (!StringUtils.hasText(text)) {
            return "";
        }
        String oneLine = text.replaceAll("\\s+", " ").trim();
        return oneLine.length() > max ? oneLine.substring(0, max) + "…" : oneLine;
    }

    /**
     * 提交前重复报修提示（R2-F2-5）：同校区 + 同类型 + 48 小时内 + 位置相似。
     * 只提示不拦截；返回最小字段，避免把他人报修描述/姓名暴露给当前报修人。
     */
    public List<com.campus.repair.module.order.dto.DuplicateOrderVO> duplicates(String campus, String faultType,
                                                                               String locationDetail) {
        if (!StringUtils.hasText(campus) || !StringUtils.hasText(faultType)) {
            return List.of();
        }
        String keyword = locationKeyword(locationDetail);
        if (keyword == null) {
            return List.of();
        }
        List<RepairOrder> list = orderMapper.selectList(new LambdaQueryWrapper<RepairOrder>()
                .eq(RepairOrder::getCampus, campus)
                .eq(RepairOrder::getFaultType, faultType)
                .in(RepairOrder::getStatus, OrderStatus.PENDING_AUDIT, OrderStatus.PENDING,
                        OrderStatus.PROCESSING, OrderStatus.COMPLETED)
                .ge(RepairOrder::getSubmittedAt, LocalDateTime.now().minusHours(48))
                .like(RepairOrder::getLocationText, keyword)
                .orderByDesc(RepairOrder::getSubmittedAt)
                .last("LIMIT 5"));
        Long uid = AuthContext.userId();
        return list.stream().map(o -> {
            com.campus.repair.module.order.dto.DuplicateOrderVO v =
                    new com.campus.repair.module.order.dto.DuplicateOrderVO();
            v.setId(o.getId());
            v.setOrderNo(o.getOrderNo());
            v.setLocationText(o.getLocationText());
            v.setFaultType(o.getFaultType());
            v.setStatus(o.getStatus().name());
            v.setStatusLabel(o.getStatus().label());
            v.setSubmittedAt(o.getSubmittedAt());
            v.setMine(uid.equals(o.getReporterId()));
            return v;
        }).toList();
    }

    /** 从详细位置里取一个可用于 LIKE 的关键词（第一段，最多 12 字） */
    private String locationKeyword(String locationDetail) {
        if (!StringUtils.hasText(locationDetail)) {
            return null;
        }
        String first = locationDetail.trim().split("[\\s,，、;；]+")[0];
        if (first.length() < 2) {
            return null;
        }
        return first.length() > 12 ? first.substring(0, 12) : first;
    }

    /** R3：审核页同位置历史报修（同校区 + 同类型 + 位置相似，只读） */
    public List<com.campus.repair.module.order.dto.SimilarOrderVO> similarHistory(Long orderId, int days) {
        RepairOrder o = load(orderId);
        String detail = o.getLocationText() == null ? "" : o.getLocationText();
        int dot = detail.indexOf('·');
        if (dot >= 0) {
            detail = detail.substring(dot + 1);
        }
        String keyword = locationKeyword(detail);
        int window = Math.max(1, Math.min(days, 365));
        LocalDateTime from = LocalDateTime.now().minusDays(window);
        return orderMapper.selectSimilarHistory(o.getCampus(), o.getFaultType(), orderId, keyword, from)
                .stream()
                .map(row -> new com.campus.repair.module.order.dto.SimilarOrderVO(
                        ((Number) row.get("id")).longValue(),
                        String.valueOf(row.get("orderNo")),
                        String.valueOf(row.get("locationText")),
                        String.valueOf(row.get("faultType")),
                        statusLabel(row.get("status")),
                        row.get("workerName") == null ? null : String.valueOf(row.get("workerName")),
                        toDateTime(row.get("submittedAt")),
                        toDateTime(row.get("completedAt")),
                        row.get("rating") == null ? null : ((Number) row.get("rating")).intValue()))
                .toList();
    }

    private String statusLabel(Object raw) {
        if (raw == null) {
            return null;
        }
        try {
            return OrderStatus.valueOf(String.valueOf(raw)).label();
        } catch (Exception e) {
            return String.valueOf(raw);
        }
    }

    private LocalDateTime toDateTime(Object raw) {
        if (raw instanceof LocalDateTime dt) {
            return dt;
        }
        if (raw instanceof java.sql.Timestamp ts) {
            return ts.toLocalDateTime();
        }
        return null;
    }

    /** 维修工登记配件（R2-F5-5）：仅承接人，且只能在处理中补录；完工时应随完工请求一次提交 */
    @Transactional
    public void addPart(Long orderId, PartReq req) {
        RepairOrder o = load(orderId);
        LoginUser op = AuthContext.get();
        if (op.role() != Role.REPAIRER || !op.userId().equals(o.getWorkerId())) {
            throw BusinessException.forbidden("只有承接该单的维修工可以登记配件");
        }
        if (o.getStatus() != OrderStatus.PROCESSING) {
            throw BusinessException.conflict("只有在处理中的工单可以补录配件");
        }
        PartUsage part = new PartUsage();
        part.setOrderId(orderId);
        part.setPartName(req.partName().trim());
        part.setQuantity(req.quantity() == null ? 1 : req.quantity());
        partUsageMapper.insert(part);
    }

    public List<PartUsage> parts(Long orderId) {
        RepairOrder o = load(orderId);
        checkReadPermission(o);
        return partUsageMapper.selectList(new LambdaQueryWrapper<PartUsage>()
                .eq(PartUsage::getOrderId, orderId)
                .orderByAsc(PartUsage::getId));
    }

    // ==================================================================
    // 内部：乐观锁状态转移 + 时间线（§2.2 实现硬性要求）
    // ==================================================================

    /**
     * 校验 + 条件更新（版本号乐观锁）+ 同事务写 order_log；失败抛 40901。
     *
     * <p>所有可变字段都从内存实体整体写回（含 null），解决「回池时清不掉时间戳」的问题；
     * 并发安全由 version + 状态条件保证，ACCEPT 再叠加「仍派给本人」的业务条件。
     */
    private RepairOrder transition(RepairOrder o, OrderAction action, String remark, Long extraWorkerId) {
        LoginUser op = AuthContext.get();
        return transition(o, action, remark, extraWorkerId, op.role(), op.userId(), op.userId(), op.role());
    }

    /**
     * 系统动作入口：role 用于状态机校验；logOperatorId / logRole 决定时间线记在谁名下。
     * 超时回收记在超时师傅名下、角色为 SYSTEM，冷却名单才能据此排除他。
     */
    private RepairOrder transition(RepairOrder o, OrderAction action, String remark, Long extraWorkerId,
                                   Role role, Long operatorId, Long logOperatorId, Role logRole) {
        OrderStatus beforeStatus = o.getStatus();
        Integer beforeVersion = o.getVersion();

        stateMachine.fire(o, action, role, operatorId, remark, extraWorkerId);
        if (o.getAiAuditDecision() == AiAuditDecision.QUEUED && o.getStatus() != OrderStatus.PENDING_AUDIT) {
            o.setAiAuditDecision(null);
        }

        int newVersion = beforeVersion + 1;
        o.setVersion(newVersion);
        LambdaUpdateWrapper<RepairOrder> w = new LambdaUpdateWrapper<RepairOrder>()
                .eq(RepairOrder::getId, o.getId())
                .eq(RepairOrder::getVersion, beforeVersion)
                .eq(RepairOrder::getStatus, beforeStatus)
                .set(RepairOrder::getStatus, o.getStatus())
                .set(RepairOrder::getVersion, newVersion)
                .set(RepairOrder::getWorkerId, o.getWorkerId())
                .set(RepairOrder::getCampus, o.getCampus())
                .set(RepairOrder::getLocationText, o.getLocationText())
                .set(RepairOrder::getMapName, o.getMapName())
                .set(RepairOrder::getMapLng, o.getMapLng())
                .set(RepairOrder::getMapLat, o.getMapLat())
                .set(RepairOrder::getFaultType, o.getFaultType())
                .set(RepairOrder::getUrgency, o.getUrgency())
                .set(RepairOrder::getIsOverdue, o.getIsOverdue())
                .set(RepairOrder::getDescription, o.getDescription())
                .set(RepairOrder::getAuditedAt, o.getAuditedAt())
                .set(RepairOrder::getAssignedAt, o.getAssignedAt())
                .set(RepairOrder::getAcceptedAt, o.getAcceptedAt())
                .set(RepairOrder::getCompletedAt, o.getCompletedAt())
                .set(RepairOrder::getRatedAt, o.getRatedAt())
                .set(RepairOrder::getFinishSummary, o.getFinishSummary())
                .set(RepairOrder::getDispatchSource, o.getDispatchSource())
                .set(RepairOrder::getAssignExpiresAt, o.getAssignExpiresAt())
                .set(RepairOrder::getDueAt, o.getDueAt())
                .set(RepairOrder::getDispatchCount, o.getDispatchCount())
                .set(RepairOrder::getRejectCount, o.getRejectCount())
                .set(RepairOrder::getMainOrderId, o.getMainOrderId())
                .set(RepairOrder::getAiAuditDecision, o.getAiAuditDecision())
                .set(RepairOrder::getAiAuditReason, o.getAiAuditReason())
                .set(RepairOrder::getAiAuditConfidence, o.getAiAuditConfidence())
                .set(RepairOrder::getAiAuditedAt, o.getAiAuditedAt());
        // 并发接单幂等：必须仍是被派给本人
        if (action == OrderAction.ACCEPT) {
            w.eq(RepairOrder::getWorkerId, operatorId);
        }
        int rows = orderMapper.update(null, w);
        if (rows != 1) {
            throw BusinessException.conflict("工单状态已变化，请刷新后重试");
        }
        logService.log(o.getId(), action, logOperatorId, logRole, remark);
        return o;
    }

    private RepairOrder load(Long orderId) {
        RepairOrder o = orderMapper.selectById(orderId);
        if (o == null) {
            throw BusinessException.notFound("工单不存在");
        }
        return o;
    }

    /** 详情/时间线读权限：报修人本人、被派维修工、管理员 */
    private void checkReadPermission(RepairOrder o) {
        LoginUser u = AuthContext.get();
        switch (u.role()) {
            case ADMIN, SYS_ADMIN -> { }
            case REPORTER -> {
                if (!u.userId().equals(o.getReporterId())) {
                    throw BusinessException.notFound("工单不存在");
                }
            }
            case REPAIRER -> {
                if (u.userId().equals(o.getWorkerId())) {
                    return;
                }
                // 已转出的单：承接人被清空，但本人在该单留过操作痕迹（转单/接单），允许只读查看
                Long mine = logMapper.selectCount(new LambdaQueryWrapper<OrderLog>()
                        .eq(OrderLog::getOrderId, o.getId())
                        .eq(OrderLog::getOperatorId, u.userId()));
                if (mine != null && mine > 0) {
                    return;
                }
                throw BusinessException.notFound("工单不存在");
            }
        }
    }

    private void saveAttachments(Long orderId, List<String> urls, AttachmentType type) {
        if (urls == null || urls.isEmpty()) {
            return;
        }
        for (String url : urls) {
            Attachment a = new Attachment();
            a.setOrderId(orderId);
            a.setUrl(url);
            a.setType(type);
            attachmentMapper.insert(a);
        }
    }

    private String workerName(Long workerId) {
        SysUser u = userMapper.selectById(workerId);
        return u == null ? String.valueOf(workerId) : u.getName();
    }

    private int nvl(Integer v) {
        return v == null ? 0 : v;
    }

    // ==================================================================
    // VO 组装
    // ==================================================================

    private OrderListVO toListVO(RepairOrder o) {
        OrderListVO v = new OrderListVO();
        v.setId(o.getId());
        v.setOrderNo(o.getOrderNo());
        v.setLocationText(o.getLocationText());
        v.setFaultType(o.getFaultType());
        v.setUrgency(o.getUrgency());
        v.setStatus(o.getStatus());
        v.setIsOverdue(o.getIsOverdue());
        v.setDescription(o.getDescription());
        v.setSubmittedAt(o.getSubmittedAt());
        v.setWorkerId(o.getWorkerId());
        v.setDispatchState(DispatchState.of(o));
        v.setAssignExpiresAt(o.getAssignExpiresAt());
        v.setDueAt(o.getDueAt());
        v.setMainOrderId(o.getMainOrderId());
        v.setDispatchCount(o.getDispatchCount());
        v.setRejectCount(o.getRejectCount());
        if (isAuditAdmin()) {
            v.setAiAuditDecision(o.getAiAuditDecision());
            v.setAiAuditReason(o.getAiAuditReason());
        }
        return v;
    }

    /** 批量组装列表 VO 并补充报修人/维修工姓名 */
    private List<OrderListVO> toListVOs(List<RepairOrder> orders) {
        Set<Long> uids = new HashSet<>();
        for (RepairOrder o : orders) {
            uids.add(o.getReporterId());
            if (o.getWorkerId() != null) {
                uids.add(o.getWorkerId());
            }
        }
        Map<Long, String> names = uids.isEmpty() ? Map.of()
                : userMapper.selectBatchIds(uids).stream()
                        .collect(Collectors.toMap(SysUser::getId, SysUser::getName));
        return orders.stream().map(o -> {
            OrderListVO v = toListVO(o);
            v.setReporterName(names.get(o.getReporterId()));
            if (o.getWorkerId() != null) {
                v.setWorkerName(names.get(o.getWorkerId()));
            }
            return v;
        }).toList();
    }

    private OrderDetailVO buildDetail(RepairOrder o) {
        OrderDetailVO v = new OrderDetailVO();
        v.setId(o.getId());
        v.setOrderNo(o.getOrderNo());
        v.setReporterId(o.getReporterId());
        v.setWorkerId(o.getWorkerId());
        v.setCampus(o.getCampus());
        v.setCampusName(Campus.labelOf(o.getCampus()));
        v.setLocationText(o.getLocationText());
        // 导航坐标：报修时地图选点优先，否则回退到校区默认中心坐标
        if (o.getMapLng() != null && o.getMapLat() != null) {
            v.setLocationLng(o.getMapLng());
            v.setLocationLat(o.getMapLat());
            v.setMapName(o.getMapName());
        } else {
            Map<String, Object> geo = Campus.geo(o.getCampus());
            if (geo != null) {
                v.setLocationLng(((Number) geo.get("lng")).doubleValue());
                v.setLocationLat(((Number) geo.get("lat")).doubleValue());
            }
        }
        v.setFaultType(o.getFaultType());
        v.setUrgency(o.getUrgency());
        v.setDescription(o.getDescription());
        v.setStatus(o.getStatus());
        v.setIsOverdue(o.getIsOverdue());
        v.setSubmittedAt(o.getSubmittedAt());
        v.setAuditedAt(o.getAuditedAt());
        v.setAssignedAt(o.getAssignedAt());
        v.setAcceptedAt(o.getAcceptedAt());
        v.setCompletedAt(o.getCompletedAt());
        v.setRatedAt(o.getRatedAt());

        v.setFinishSummary(o.getFinishSummary());
        v.setDispatchState(DispatchState.of(o));
        v.setDispatchSource(o.getDispatchSource());
        v.setAssignExpiresAt(o.getAssignExpiresAt());
        v.setDueAt(o.getDueAt());
        v.setDispatchCount(o.getDispatchCount());
        v.setRejectCount(o.getRejectCount());
        v.setSourceKbId(o.getSourceKbId());
        v.setAiSuggestedType(o.getAiSuggestedType());
        v.setAiSuggestedUrgency(o.getAiSuggestedUrgency());
        v.setAiSuggestionUsed(o.getAiSuggestionUsed());
        if (isAuditAdmin()) {
            v.setAiAuditDecision(o.getAiAuditDecision());
            v.setAiAuditReason(o.getAiAuditReason());
            v.setAiAuditConfidence(o.getAiAuditConfidence());
            v.setAiAuditedAt(o.getAiAuditedAt());
        }
        if (o.getSourceKbId() != null) {
            KbArticle kb = kbArticleMapper.selectById(o.getSourceKbId());
            if (kb != null) {
                v.setSourceKbTitle(kb.getTitle());
            }
        }

        List<Long> uids = new ArrayList<>();
        uids.add(o.getReporterId());
        if (o.getWorkerId() != null) {
            uids.add(o.getWorkerId());
        }
        Map<Long, SysUser> users = userMapper.selectBatchIds(uids).stream()
                .collect(Collectors.toMap(SysUser::getId, Function.identity()));
        SysUser reporter = users.get(o.getReporterId());
        if (reporter != null) {
            v.setReporterName(reporter.getName());
            v.setReporterJobNo(reporter.getJobNo());
            v.setReporterPhone(reporter.getPhone());
        }
        if (o.getWorkerId() != null) {
            SysUser worker = users.get(o.getWorkerId());
            if (worker != null) {
                v.setWorkerName(worker.getName());
                v.setWorkerJobNo(worker.getJobNo());
                v.setWorkerPhone(worker.getPhone());
            }
        }

        List<Attachment> attachments = attachmentMapper.selectList(new LambdaQueryWrapper<Attachment>()
                .eq(Attachment::getOrderId, o.getId()));
        v.setReportImages(attachments.stream()
                .filter(a -> a.getType() == AttachmentType.REPORT).map(Attachment::getUrl).toList());
        v.setFinishImages(attachments.stream()
                .filter(a -> a.getType() == AttachmentType.FINISH).map(Attachment::getUrl).toList());

        v.setEvaluation(evaluationMapper.selectOne(new LambdaQueryWrapper<Evaluation>()
                .eq(Evaluation::getOrderId, o.getId())));
        v.setParts(partUsageMapper.selectList(new LambdaQueryWrapper<PartUsage>()
                .eq(PartUsage::getOrderId, o.getId())
                .orderByAsc(PartUsage::getId)));
        v.setMainOrderId(o.getMainOrderId());
        if (o.getMainOrderId() != null) {
            RepairOrder main = orderMapper.selectById(o.getMainOrderId());
            if (main != null) {
                v.setMainOrderNo(main.getOrderNo());
            }
        }
        return v;
    }

    private boolean isAuditAdmin() {
        Role role = AuthContext.role();
        return role == Role.ADMIN || role == Role.SYS_ADMIN;
    }
}
