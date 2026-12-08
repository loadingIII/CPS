package com.campus.repair.module.order;

import jakarta.annotation.PostConstruct;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 派单调度参数（application.yml 中 dispatch.*）。
 *
 * <p>所有时限与权重都可配置，答辩时可直接改配置演示不同策略。
 */
@Data
@Component
@ConfigurationProperties(prefix = "dispatch")
public class DispatchProperties {

    /** 普通工单推荐权重 */
    private Weights weights = new Weights();

    /** 紧急工单优先考虑负载余量和按时表现 */
    private Weights urgentWeights = new Weights(0.35, 0.35, 0.25, 0.05);

    /** 派单后接单时限（分钟），key = NORMAL/URGENT */
    private Map<String, Integer> acceptTimeoutMinutes = new HashMap<>();

    /** 处理 SLA（小时），key = NORMAL/URGENT */
    private Map<String, Integer> slaHours = new HashMap<>();

    /** 拒单/超时回收后的冷却时长（小时） */
    private int rejectCooldownHours = 24;

    /** 累计派单次数达到该值标记为难派单 */
    private int hardOrderThreshold = 3;

    /** 完工后多少天未评价自动默认好评 */
    private int autoRateDays = 7;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Weights {
        private double skill = 0.40;
        private double capacity = 0.25;
        private double timeliness = 0.20;
        private double rating = 0.15;
    }

    public Weights weightsFor(Urgency urgency) {
        return urgency == Urgency.URGENT ? urgentWeights : weights;
    }

    @PostConstruct
    void validateWeights() {
        validate("dispatch.weights", weights);
        validate("dispatch.urgent-weights", urgentWeights);
    }

    private static void validate(String property, Weights weights) {
        double[] values = {weights.getSkill(), weights.getCapacity(), weights.getTimeliness(), weights.getRating()};
        double sum = 0;
        for (double value : values) {
            if (!Double.isFinite(value) || value < 0 || value > 1) {
                throw new IllegalArgumentException(property + " 中的权重必须在 0 到 1 之间");
            }
            sum += value;
        }
        if (Math.abs(sum - 1) > 1e-9) {
            throw new IllegalArgumentException(property + " 中的权重合计必须为 1");
        }
    }

    public int acceptTimeoutMinutes(Urgency urgency) {
        return acceptTimeoutMinutes.getOrDefault(key(urgency), 120);
    }

    public int slaHours(Urgency urgency) {
        return slaHours.getOrDefault(key(urgency), 24);
    }

    private String key(Urgency urgency) {
        return urgency == null ? Urgency.NORMAL.name() : urgency.name();
    }
}
