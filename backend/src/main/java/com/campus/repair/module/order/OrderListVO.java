package com.campus.repair.module.order;

import com.campus.repair.module.order.statemachine.OrderStatus;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 工单列表行。
 */
@Data
public class OrderListVO {

    private Long id;
    private String orderNo;
    private String locationText;
    private String faultType;
    private Urgency urgency;
    private OrderStatus status;
    private Boolean isOverdue;
    private String description;
    private String reporterName;
    private Long workerId;
    private String workerName;
    private LocalDateTime submittedAt;

    /** 派单子状态：POOL 待派单 / OFFERED 已派待接 / TAKEN 已承接 / NONE */
    private DispatchState dispatchState;
    private LocalDateTime assignExpiresAt;
    /** 处理截止时间（维修工端处理倒计时用） */
    private LocalDateTime dueAt;
    /** 合并后的主单 id（重复报修） */
    private Long mainOrderId;
    private Integer dispatchCount;
    private Integer rejectCount;
    /** 维修工「已结束」列表的结束方式：COMPLETED 已完工 / TRANSFERRED 已转单 */
    private String endKind;
    /** 结束时间（已结束列表排序用） */
    private LocalDateTime endedAt;

    /** 仅管理员列表填写。 */
    private AiAuditDecision aiAuditDecision;
    private String aiAuditReason;
}
