package com.campus.repair.module.order;

import com.campus.repair.common.BusinessException;
import com.campus.repair.common.PageVO;
import com.campus.repair.common.RequireRole;
import com.campus.repair.common.Result;
import com.campus.repair.common.Role;
import com.campus.repair.module.order.dto.AuditReq;
import com.campus.repair.module.order.dto.AssignReq;
import com.campus.repair.module.order.dto.BatchAuditItem;
import com.campus.repair.module.order.dto.BatchAuditReq;
import com.campus.repair.module.order.dto.DispatchInfoVO;
import com.campus.repair.module.order.dto.EvaluationReq;
import com.campus.repair.module.order.dto.FinishReq;
import com.campus.repair.module.order.dto.MapOrderVO;
import com.campus.repair.module.order.dto.MergeReq;
import com.campus.repair.module.order.dto.OrderCreatedVO;
import com.campus.repair.module.order.dto.PartReq;
import com.campus.repair.module.order.dto.ReasonReq;
import com.campus.repair.module.order.dto.ResubmitReq;
import com.campus.repair.module.order.dto.SimilarOrderVO;
import com.campus.repair.module.order.dto.SubmitReq;
import com.campus.repair.module.order.statemachine.OrderStatus;
import com.campus.repair.module.worker.dto.EligibleWorkerVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

@Tag(name = "07 工单业务")
@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orderService;
    private final OrderExportService exportService;

    public OrderController(OrderService orderService, OrderExportService exportService) {
        this.orderService = orderService;
        this.exportService = exportService;
    }

    // ---------------- 报修人 ----------------

    @Operation(summary = "提交报修（F2）")
    @RequireRole(Role.REPORTER)
    @PostMapping
    public Result<OrderCreatedVO> submit(@Valid @RequestBody SubmitReq req) {
        return Result.ok(orderService.submit(req));
    }

    @Operation(summary = "我的报修列表（F6-2）")
    @RequireRole(Role.REPORTER)
    @GetMapping("/my")
    public Result<PageVO<OrderListVO>> my(@RequestParam(required = false) OrderStatus status,
                                          @RequestParam(defaultValue = "1") long page,
                                          @RequestParam(defaultValue = "10") long pageSize) {
        return Result.ok(orderService.pageMy(status, page, pageSize));
    }

    @Operation(summary = "补充重报（已驳回单）")
    @RequireRole(Role.REPORTER)
    @PostMapping("/{id}/resubmit")
    public Result<Void> resubmit(@PathVariable Long id, @Valid @RequestBody ResubmitReq req) {
        orderService.resubmit(id, req);
        return Result.ok();
    }

    @Operation(summary = "报修人撤单（待审核/未派单的待处理）")
    @RequireRole({Role.REPORTER, Role.ADMIN, Role.SYS_ADMIN})
    @PostMapping("/{id}/cancel")
    public Result<Void> cancel(@PathVariable Long id) {
        orderService.cancel(id);
        return Result.ok();
    }

    @Operation(summary = "报修人放弃（已驳回单）")
    @RequireRole(Role.REPORTER)
    @PostMapping("/{id}/abandon")
    public Result<Void> abandon(@PathVariable Long id) {
        orderService.abandon(id);
        return Result.ok();
    }

    @Operation(summary = "提交评价（F7-1，含标签；≤2 星自动生成回访任务）")
    @RequireRole(Role.REPORTER)
    @PostMapping("/{id}/evaluation")
    public Result<Void> evaluate(@PathVariable Long id, @Valid @RequestBody EvaluationReq req) {
        orderService.evaluate(id, req);
        return Result.ok();
    }

    @Operation(summary = "催单（R2-F6-4，2 小时内限 1 次）")
    @RequireRole(Role.REPORTER)
    @PostMapping("/{id}/urge")
    public Result<Void> urge(@PathVariable Long id) {
        orderService.urge(id);
        return Result.ok();
    }

    @Operation(summary = "提交前重复报修提示（R2-F2-5，只返回最小字段）")
    @RequireRole(Role.REPORTER)
    @GetMapping("/duplicates")
    public Result<List<com.campus.repair.module.order.dto.DuplicateOrderVO>> duplicates(
            @RequestParam String campus,
            @RequestParam String faultType,
            @RequestParam(required = false) String locationDetail) {
        return Result.ok(orderService.duplicates(campus, faultType, locationDetail));
    }

    // ---------------- 维修工 ----------------

    @Operation(summary = "派给我的工单列表（F5-1）")
    @RequireRole(Role.REPAIRER)
    @GetMapping("/mine-assigned")
    public Result<PageVO<OrderListVO>> mineAssigned(@RequestParam(required = false) OrderStatus status,
                                                    @RequestParam(defaultValue = "1") long page,
                                                    @RequestParam(defaultValue = "10") long pageSize) {
        return Result.ok(orderService.mineAssigned(status, page, pageSize));
    }

    @Operation(summary = "接单（乐观锁幂等）")
    @RequireRole(Role.REPAIRER)
    @PostMapping("/{id}/accept")
    public Result<Void> accept(@PathVariable Long id) {
        orderService.accept(id);
        return Result.ok();
    }

    @Operation(summary = "维修工工单地图：本人已承接的坐标点")
    @RequireRole(Role.REPAIRER)
    @GetMapping("/worker-map")
    public Result<List<MapOrderVO>> workerMap() {
        return Result.ok(orderService.workerMap());
    }

    @Operation(summary = "拒单（回待处理池）")
    @RequireRole(Role.REPAIRER)
    @PostMapping("/{id}/reject-assign")
    public Result<Void> rejectAssign(@PathVariable Long id, @Valid @RequestBody ReasonReq req) {
        orderService.rejectAssign(id, req);
        return Result.ok();
    }

    @Operation(summary = "完工上报（F5-4）")
    @RequireRole(Role.REPAIRER)
    @PostMapping("/{id}/finish")
    public Result<Void> finish(@PathVariable Long id, @Valid @RequestBody FinishReq req) {
        orderService.finish(id, req);
        return Result.ok();
    }

    @Operation(summary = "转单（回待处理池，加分项）")
    @RequireRole(Role.REPAIRER)
    @PostMapping("/{id}/transfer")
    public Result<Void> transfer(@PathVariable Long id, @Valid @RequestBody ReasonReq req) {
        orderService.transfer(id, req);
        return Result.ok();
    }

    @Operation(summary = "登记配件消耗（R2-F5-5）")
    @RequireRole(Role.REPAIRER)
    @PostMapping("/{id}/parts")
    public Result<Void> addPart(@PathVariable Long id, @Valid @RequestBody PartReq req) {
        orderService.addPart(id, req);
        return Result.ok();
    }

    // ---------------- 管理员 ----------------

    @Operation(summary = "导出工单明细 Excel（R3，最多 5000 行）")
    @RequireRole({Role.ADMIN, Role.SYS_ADMIN})
    @GetMapping("/export")
    public ResponseEntity<byte[]> export(@RequestParam(required = false) OrderStatus status,
                                         @RequestParam(required = false) Urgency urgency,
                                         @RequestParam(required = false) String faultType,
                                         @RequestParam(required = false) String campus,
                                         @RequestParam(required = false) String keyword,
                                         @RequestParam(required = false)
                                         @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam(required = false)
                                         @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        byte[] bytes = exportService.export(status, urgency, faultType, campus, keyword, from, to);
        String name = "工单导出_" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE) + ".xlsx";
        String encoded = URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encoded)
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(bytes);
    }

    @Operation(summary = "管理工作台工单统计")
    @RequireRole({Role.ADMIN, Role.SYS_ADMIN})
    @GetMapping("/statistics")
    public Result<OrderStatisticsVO> statistics() {
        return Result.ok(orderService.statistics());
    }

    @Operation(summary = "工单列表（管理视角，审核队列复用；dispatchState=POOL/OFFERED 拆分待派单与已派待接）")
    @RequireRole({Role.ADMIN, Role.SYS_ADMIN})
    @GetMapping
    public Result<PageVO<OrderListVO>> adminPage(@RequestParam(required = false) OrderStatus status,
                                                 @RequestParam(required = false) Urgency urgency,
                                                 @RequestParam(required = false) String faultType,
                                                 @RequestParam(required = false) String keyword,
                                                 @RequestParam(required = false) DispatchState dispatchState,
                                                 @RequestParam(required = false) AiAuditDecision aiAuditDecision,
                                                 @RequestParam(required = false) Boolean approved,
                                                 @RequestParam(defaultValue = "1") long page,
                                                 @RequestParam(defaultValue = "10") long pageSize) {
        return Result.ok(orderService.pageAdmin(status, urgency, faultType, keyword,
                dispatchState, aiAuditDecision, approved, page, pageSize));
    }

    @Operation(summary = "审核（通过/驳回，F3-2）")
    @RequireRole({Role.ADMIN, Role.SYS_ADMIN})
    @PostMapping("/{id}/audit")
    public Result<Void> audit(@PathVariable Long id, @Valid @RequestBody AuditReq req) {
        orderService.audit(id, req);
        return Result.ok();
    }

    @Operation(summary = "批量审核（R2-F3-2，逐条返回结果，不整批回滚）")
    @RequireRole({Role.ADMIN, Role.SYS_ADMIN})
    @PostMapping("/audit-batch")
    public Result<List<BatchAuditItem>> auditBatch(@Valid @RequestBody BatchAuditReq req) {
        List<BatchAuditItem> results = new java.util.ArrayList<>(req.ids().size());
        for (Long id : req.ids()) {
            try {
                orderService.audit(id, new AuditReq(req.pass(), req.reason()));
                results.add(new BatchAuditItem(id, true, req.pass() ? "已通过" : "已驳回"));
            } catch (BusinessException e) {
                results.add(new BatchAuditItem(id, false, e.getMessage()));
            } catch (Exception e) {
                // 单条异常（数据库/并发等）不拖垮整批，逐条返回失败原因
                results.add(new BatchAuditItem(id, false,
                        e.getMessage() == null ? "处理失败，请稍后重试" : e.getMessage()));
            }
        }
        return Result.ok(results);
    }

    @Operation(summary = "重复工单合并（R2-F3-3，副单作废并关联主单）")
    @RequireRole({Role.ADMIN, Role.SYS_ADMIN})
    @PostMapping("/{id}/merge")
    public Result<Void> merge(@PathVariable Long id, @Valid @RequestBody MergeReq req) {
        orderService.merge(id, req);
        return Result.ok();
    }

    @Operation(summary = "作废工单（管理员）")
    @RequireRole({Role.ADMIN, Role.SYS_ADMIN})
    @PostMapping("/{id}/void")
    public Result<Void> voidOrder(@PathVariable Long id) {
        orderService.cancel(id);
        return Result.ok();
    }

    @Operation(summary = "该工单的维修工派单看板（资格判定，F4-1）")
    @RequireRole({Role.ADMIN, Role.SYS_ADMIN})
    @GetMapping("/{id}/eligible-workers")
    public Result<List<EligibleWorkerVO>> eligibleWorkers(@PathVariable Long id) {
        return Result.ok(orderService.eligibleWorkers(id));
    }

    @Operation(summary = "手动派单（F4-2，支持改派；改派必须填写理由）")
    @RequireRole({Role.ADMIN, Role.SYS_ADMIN})
    @PostMapping("/{id}/assign")
    public Result<Void> assign(@PathVariable Long id, @Valid @RequestBody AssignReq req) {
        orderService.assign(id, req);
        return Result.ok();
    }

    @Operation(summary = "同位置历史报修（R3，同校区+同类型+位置相似）")
    @RequireRole({Role.ADMIN, Role.SYS_ADMIN})
    @GetMapping("/{id}/similar-history")
    public Result<List<SimilarOrderVO>> similarHistory(@PathVariable Long id,
                                                       @RequestParam(defaultValue = "90") int days) {
        return Result.ok(orderService.similarHistory(id, days));
    }

    @Operation(summary = "派单调度信息（子状态/来源/次数/剩余接单时间）")
    @GetMapping("/{id}/dispatch-info")
    public Result<DispatchInfoVO> dispatchInfo(@PathVariable Long id) {
        return Result.ok(orderService.dispatchInfo(id));
    }

    // ---------------- 通用（登录即可，服务内做数据权限） ----------------

    @Operation(summary = "工单详情")
    @GetMapping("/{id}")
    public Result<OrderDetailVO> detail(@PathVariable Long id) {
        return Result.ok(orderService.detail(id));
    }

    @Operation(summary = "状态时间线（F6-1）")
    @GetMapping("/{id}/logs")
    public Result<List<OrderLogVO>> logs(@PathVariable Long id) {
        return Result.ok(orderService.logs(id));
    }

    @Operation(summary = "查看评价")
    @GetMapping("/{id}/evaluation")
    public Result<Evaluation> evaluation(@PathVariable Long id) {
        return Result.ok(orderService.getEvaluation(id));
    }

    @Operation(summary = "配件消耗列表（R2-F5-5）")
    @GetMapping("/{id}/parts")
    public Result<List<PartUsage>> parts(@PathVariable Long id) {
        return Result.ok(orderService.parts(id));
    }
}
