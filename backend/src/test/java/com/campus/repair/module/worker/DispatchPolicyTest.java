package com.campus.repair.module.worker;

import com.campus.repair.module.order.DispatchProperties;
import com.campus.repair.module.order.RepairOrder;
import com.campus.repair.module.order.Urgency;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DispatchPolicyTest {
    private final DispatchPolicy policy = new DispatchPolicy(null, null, null, null, null, null, null,
            new DispatchProperties());
    private final DispatchPolicy.Context experienced = worker(1L, 2, "5.00", 6, 6);
    private final DispatchPolicy.Context available = worker(2L, 1, "3.50", 6, 4);

    @Test
    void normalAndUrgentOrdersCanRecommendDifferentWorkers() {
        RepairOrder order = order(Urgency.NORMAL);
        assertEquals(0.859, policy.score(experienced, order).total(), 0.00001);
        assertTrue(policy.score(experienced, order).total() > policy.score(available, order).total());

        order.setUrgency(Urgency.URGENT);
        assertEquals(0.8275, policy.score(available, order).total(), 0.00001);
        assertTrue(policy.score(available, order).total() > policy.score(experienced, order).total());
    }

    @Test
    void explanationDistinguishesActualHistoryFromSmoothedScore() {
        DispatchPolicy.Score score = policy.score(available, order(Urgency.NORMAL));
        assertEquals(0.72, score.breakdown().get("timeliness"), 0.00001);
        assertTrue(score.reasons().stream().anyMatch(reason -> reason.contains("4/6") && reason.contains("72%")));
    }

    private static RepairOrder order(Urgency urgency) {
        RepairOrder order = new RepairOrder();
        order.setFaultType("水电");
        order.setCampus("UNIVERSITY_TOWN");
        order.setUrgency(urgency);
        return order;
    }

    private static DispatchPolicy.Context worker(long id, int load, String rating, int done, int onTime) {
        return new DispatchPolicy.Context(id, "维修工", true, true, 4, new BigDecimal(rating),
                Map.of("水电", SkillLevel.PRIMARY), Set.of("UNIVERSITY_TOWN"), load, done, onTime);
    }
}
