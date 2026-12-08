package com.campus.repair.module.order;

import com.campus.repair.module.agent.ReportSuggestionService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.regex.Pattern;

@Component
class OrderAiAuditPolicy {

    private static final double PASS_THRESHOLD = 0.90;
    private static final double REJECT_THRESHOLD = 0.98;
    private static final Set<String> VAGUE_LOCATIONS = Set.of("这里", "那里", "学校", "校内", "宿舍", "教学楼", "不知道");
    private static final Pattern LOCATION_SEPARATOR = Pattern.compile("[\\p{P}\\p{Z}\\p{S}\\s]+");
    private static final Pattern CONTACT = Pattern.compile(
            "[\\w.+-]+@[\\w.-]+\\.[a-zA-Z]{2,}|(?<!\\d)(?:\\d[\\s-]*){7,}\\d?");

    private final ObjectMapper mapper;

    OrderAiAuditPolicy(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    /** 业务规则优先。返回 null 时才交给模型判断。 */
    static AiAuditResult screen(RepairOrder order, boolean duplicate) {
        String description = order.getDescription();
        if (order.getUrgency() == Urgency.URGENT || ReportSuggestionService.mentionsSafetyRisk(description)) {
            return AiAuditResult.review("涉及紧急或安全风险，请优先人工核实");
        }
        String location = order.getLocationText();
        String detail = location == null ? "" : LOCATION_SEPARATOR.matcher(location.substring(location.lastIndexOf('·') + 1))
                .replaceAll("");
        if (detail.length() < 2 || VAGUE_LOCATIONS.contains(detail)) {
            return AiAuditResult.review("报修位置不够具体，请人工核实");
        }
        if (description == null || redactedDescription(description).codePoints().filter(Character::isLetterOrDigit).count() < 8) {
            return AiAuditResult.review("故障描述信息不足，请人工核实");
        }
        if (duplicate) {
            return AiAuditResult.review("同一位置近期有同类型工单，疑似重复报修");
        }
        return null;
    }

    static String modelInput(RepairOrder order) {
        return "所选类型：" + order.getFaultType() + "\n用户描述：" + redactedDescription(order.getDescription());
    }

    private static String redactedDescription(String description) {
        return CONTACT.matcher(description).replaceAll("＊＊＊");
    }

    AiAuditResult decide(String raw) {
        if (raw == null || raw.isBlank()) {
            return invalidResponse();
        }
        try {
            JsonNode answer = mapper.reader()
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .readTree(raw);
            JsonNode score = answer.path("confidence");
            if (!score.isNumber() || score.doubleValue() < 0 || score.doubleValue() > 1) {
                return invalidResponse();
            }
            double confidence = score.doubleValue();
            return switch (answer.path("category").asText()) {
                case "REPAIR" -> confidence >= PASS_THRESHOLD
                        ? new AiAuditResult(AiAuditDecision.APPROVED, "报修描述符合校园设施维修范围，故障现象明确", confidence)
                        : new AiAuditResult(AiAuditDecision.REVIEW, "模型对报修内容判断把握不足，请人工核实", confidence);
                case "OUT_OF_SCOPE" -> confidence >= REJECT_THRESHOLD
                        ? new AiAuditResult(AiAuditDecision.REJECTED, "描述明显不属于校园设施维修。若确有设施故障，请补充故障现象后重报。", confidence)
                        : new AiAuditResult(AiAuditDecision.REVIEW, "模型对维修范围判断把握不足，请人工核实", confidence);
                case "INSUFFICIENT" -> new AiAuditResult(AiAuditDecision.REVIEW, "故障信息不足或相互矛盾，请人工核实", confidence);
                case "SAFETY" -> new AiAuditResult(AiAuditDecision.REVIEW, "模型识别到可能的安全风险，请优先人工核实", confidence);
                default -> invalidResponse();
            };
        } catch (JsonProcessingException e) {
            return invalidResponse();
        }
    }

    private static AiAuditResult invalidResponse() {
        return AiAuditResult.review("模型返回结果不可用，请人工核实");
    }
}
