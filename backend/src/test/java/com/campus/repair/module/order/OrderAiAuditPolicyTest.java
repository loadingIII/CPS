package com.campus.repair.module.order;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OrderAiAuditPolicyTest {

    private final OrderAiAuditPolicy policy = new OrderAiAuditPolicy(new ObjectMapper());

    @Test
    void clearRepairCanPass() {
        assertThat(policy.decide(response("REPAIR", 0.90)).decision()).isEqualTo(AiAuditDecision.APPROVED);
    }

    @Test
    void onlyClearOutOfScopeReportsCanBeRejected() {
        assertThat(policy.decide(response("OUT_OF_SCOPE", 0.98)).decision()).isEqualTo(AiAuditDecision.REJECTED);
        assertThat(policy.decide(response("OUT_OF_SCOPE", 0.97)).decision()).isEqualTo(AiAuditDecision.REVIEW);
        assertThat(policy.decide(response("INSUFFICIENT", 1.0)).decision()).isEqualTo(AiAuditDecision.REVIEW);
    }

    @Test
    void malformedOrOutOfRangeResponseGoesToReview() {
        assertThat(policy.decide("无法判断").decision()).isEqualTo(AiAuditDecision.REVIEW);
        assertThat(policy.decide(response("REPAIR", 1.2)).decision()).isEqualTo(AiAuditDecision.REVIEW);
        assertThat(policy.decide(response("UNKNOWN", 0.99)).decision()).isEqualTo(AiAuditDecision.REVIEW);
        assertThat(policy.decide(response("OUT_OF_SCOPE", 0.99) + "{}").decision()).isEqualTo(AiAuditDecision.REVIEW);
        assertThat(policy.decide("""
                {"category":"SAFETY","category":"OUT_OF_SCOPE","confidence":0.99}
                """).decision()).isEqualTo(AiAuditDecision.REVIEW);
    }

    @Test
    void safetyAndPossibleDuplicatesTakePriorityOverTheModel() {
        RepairOrder order = report("实验室插座冒烟，已经切断电源");
        assertThat(OrderAiAuditPolicy.screen(order, false).reason()).contains("安全风险");
        order.setDescription("四楼走廊照明灯闪烁，随后完全熄灭");
        assertThat(OrderAiAuditPolicy.screen(order, true).reason()).contains("疑似重复");
        assertThat(OrderAiAuditPolicy.screen(order, false)).isNull();
        order.setUrgency(Urgency.URGENT);
        assertThat(OrderAiAuditPolicy.screen(order, false).decision()).isEqualTo(AiAuditDecision.REVIEW);
    }

    @Test
    void vagueReportAndImpreciseLocationStayWithStaff() {
        assertThat(OrderAiAuditPolicy.screen(report("坏了坏了坏了"), false).decision())
                .isEqualTo(AiAuditDecision.REVIEW);
        RepairOrder order = report("四楼走廊照明灯闪烁，随后完全熄灭");
        order.setLocationText("大学城校区 · 这里。");
        assertThat(OrderAiAuditPolicy.screen(order, false).decision()).isEqualTo(AiAuditDecision.REVIEW);
    }

    @Test
    void modelInputMinimizesContactAndLocationData() {
        RepairOrder order = report("灯管坏了请检修，13812345678，name@example.com");
        assertThat(OrderAiAuditPolicy.modelInput(order))
                .contains("水电", "灯管坏了")
                .doesNotContain(order.getLocationText(), "13812345678", "name@example.com");
    }

    private static RepairOrder report(String description) {
        RepairOrder order = new RepairOrder();
        order.setDescription(description);
        order.setLocationText("大学城校区 · 工程楼四楼走廊");
        order.setFaultType("水电");
        order.setUrgency(Urgency.NORMAL);
        return order;
    }

    private static String response(String category, double confidence) {
        return """
                {"category":"%s","confidence":%s}
                """.formatted(category, confidence);
    }
}
