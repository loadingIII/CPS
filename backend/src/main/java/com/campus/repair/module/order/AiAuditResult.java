package com.campus.repair.module.order;

record AiAuditResult(AiAuditDecision decision, String reason, Double confidence) {
    static AiAuditResult review(String reason) {
        return new AiAuditResult(AiAuditDecision.REVIEW, reason, null);
    }
}
