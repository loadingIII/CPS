package com.campus.repair.module.order.statemachine;

/**
 * 工单动作（状态机触发事件，label 用于 order_log.action 展示）。
 */
public enum OrderAction {
    SUBMIT("提交"),
    RESUBMIT("补充重报"),
    AUDIT_PASS("审核通过"),
    AUDIT_REJECT("驳回"),
    AI_REVIEW("转人工复核"),
    CANCEL("取消"),
    ABANDON("放弃"),
    ASSIGN("派单"),
    ACCEPT("接单"),
    REJECT_ASSIGN("拒单"),
    FINISH("完工"),
    TRANSFER("转单"),
    RATE("评价"),
    RECYCLE("超时回收"),
    RECYCLE_OVERDUE("处理超时回收"),
    DEFAULT_RATE("默认好评"),
    OVERDUE("超时预警"),
    URGE("催单"),
    MERGE("合并");

    private final String label;

    OrderAction(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
