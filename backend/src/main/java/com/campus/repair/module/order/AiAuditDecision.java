package com.campus.repair.module.order;

/** 审核过程记录。工单的正式状态仍由工单状态机管理。 */
public enum AiAuditDecision {
    QUEUED,
    APPROVED,
    REJECTED,
    REVIEW
}
