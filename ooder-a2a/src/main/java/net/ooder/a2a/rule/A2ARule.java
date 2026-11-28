package net.ooder.a2a.rule;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import net.ooder.a2a.A2AMessageType;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * ★ 2026-09-12（A2A 落地 Step 3）：**埋线规则**（预定义流程埋点的运行期消费模型）。
 *
 * <p><b>背景</b>：流程定义里的 {@code a2aRules}（如
 * {@code {"fromStep":50,"toScene":"SC-LLM-ENHANCE","messageType":"ALERT","condition":"compileFailed"}}）
 * 此前只有字段、没有消费方 —— 即"埋了线但没人拉"。本类是该埋线的**运行期规则模型**：
 * {@link #toScene} 映射为 {@link net.ooder.a2a.A2AMessage#getToAgentId()}（目标执行体/场景），
 * 由 {@link A2ARuleRegistry} 按 flow/activity/condition 匹配后交给 L2 协议栈派发。</p>
 *
 * @author Ooder Team
 * @see A2ARuleRegistry
 */
public class A2ARule {

    /** 埋点动作：SEND（普通派发）/ HANDOFF（移交）/ WAIT_NOTIFY（派发并标记等待通知）。 */
    public enum Action {
        SEND, HANDOFF, WAIT_NOTIFY
    }

    /** 规则标识（缺省由 flow/step/toScene 生成，保证可追溯） */
    private String ruleId;
    /** 来源流程 ID（空 = 不限流程） */
    private String fromFlow;
    /** 来源活动 ID（空 = 不限活动） */
    private String fromActivity;
    /** 来源步骤序号（可空，仅作追溯用，不参与匹配） */
    private Integer fromStep;
    /** 目标执行体/场景 —— 映射为 A2AMessage.toAgentId */
    private String toScene;
    /** 消息类型（宽松解析：枚举名 / code 均可） */
    private A2AMessageType messageType;
    /** 触发条件（空 = 恒真；支持 {@code key} 与 {@code !key}） */
    private String condition;
    /** 动作，默认 SEND */
    private Action action = Action.SEND;
    /** 载荷模板（可为空；派发时与 flowId/activityId/event/context 并集） */
    private Map<String, Object> payloadTemplate;
    /** 是否启用，默认 true */
    private boolean enabled = true;

    // ==================== getter / setter ====================

    public String getRuleId() { return ruleId; }
    public void setRuleId(String ruleId) { this.ruleId = ruleId; }

    public String getFromFlow() { return fromFlow; }
    public void setFromFlow(String fromFlow) { this.fromFlow = fromFlow; }

    public String getFromActivity() { return fromActivity; }
    public void setFromActivity(String fromActivity) { this.fromActivity = fromActivity; }

    public Integer getFromStep() { return fromStep; }
    public void setFromStep(Integer fromStep) { this.fromStep = fromStep; }

    public String getToScene() { return toScene; }
    public void setToScene(String toScene) { this.toScene = toScene; }

    public A2AMessageType getMessageType() { return messageType; }
    public void setMessageType(A2AMessageType messageType) { this.messageType = messageType; }

    public String getCondition() { return condition; }
    public void setCondition(String condition) { this.condition = condition; }

    public Action getAction() { return action; }
    public void setAction(Action action) { this.action = action != null ? action : Action.SEND; }

    public Map<String, Object> getPayloadTemplate() { return payloadTemplate; }
    public void setPayloadTemplate(Map<String, Object> payloadTemplate) { this.payloadTemplate = payloadTemplate; }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    // ==================== 解析 ====================

    /**
     * 从规则 JSON 宽松解析（不抛异常；无法解析返回 {@code null}）。
     *
     * <p>识别字段：{@code ruleId/fromFlow/fromActivity/fromStep/toScene/messageType/condition/
     * action/payloadTemplate/enabled}。</p>
     */
    public static A2ARule fromJson(JSONObject json) {
        if (json == null || json.isEmpty()) {
            return null;
        }
        try {
            A2ARule rule = new A2ARule();
            rule.setFromFlow(emptyToNull(json.getString("fromFlow")));
            rule.setFromActivity(emptyToNull(json.getString("fromActivity")));
            rule.setFromStep(json.getInteger("fromStep"));
            rule.setToScene(emptyToNull(json.getString("toScene")));
            rule.setMessageType(parseMessageType(json.get("messageType")));
            rule.setCondition(emptyToNull(json.getString("condition")));
            rule.setAction(parseAction(json.getString("action")));
            JSONObject tpl = json.getJSONObject("payloadTemplate");
            if (tpl != null && !tpl.isEmpty()) {
                rule.setPayloadTemplate(new LinkedHashMap<>(tpl));
            }
            if (json.containsKey("enabled")) {
                rule.setEnabled(json.getBooleanValue("enabled"));
            }
            rule.setRuleId(emptyToNull(json.getString("ruleId")));
            if (rule.getRuleId() == null) {
                rule.setRuleId(generateRuleId(rule.getFromFlow(),
                        rule.getFromStep() != null ? String.valueOf(rule.getFromStep()) : rule.getToScene()));
            }
            if (rule.getToScene() == null) {
                // 无目标执行体 → 规则无意义，视为无效
                return null;
            }
            return rule;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 从**流程定义**的 {@code a2aRules[]} 元素映射为规则
     * （{@code {fromStep,toScene,messageType,condition}}；{@code fromActivity} 留空、{@code fromStep} 保留）。
     *
     * @param flowId 所属流程 ID（写入 {@code fromFlow}）
     * @param json   单个规则元素
     */
    public static A2ARule fromFlowDef(String flowId, JSONObject json) {
        if (json == null) {
            return null;
        }
        try {
            A2ARule rule = new A2ARule();
            rule.setFromFlow(emptyToNull(flowId));
            rule.setFromActivity(null);
            rule.setFromStep(json.getInteger("fromStep"));
            rule.setToScene(emptyToNull(json.getString("toScene")));
            rule.setMessageType(parseMessageType(json.get("messageType")));
            rule.setCondition(emptyToNull(json.getString("condition")));
            rule.setAction(parseAction(json.getString("action")));
            JSONObject tpl = json.getJSONObject("payloadTemplate");
            if (tpl != null && !tpl.isEmpty()) {
                rule.setPayloadTemplate(new LinkedHashMap<>(tpl));
            }
            if (json.containsKey("enabled")) {
                rule.setEnabled(json.getBooleanValue("enabled"));
            }
            rule.setRuleId(emptyToNull(json.getString("ruleId")));
            if (rule.getRuleId() == null) {
                rule.setRuleId(generateRuleId(rule.getFromFlow(),
                        rule.getFromStep() != null ? String.valueOf(rule.getFromStep()) : rule.getToScene()));
            }
            if (rule.getToScene() == null) {
                return null;
            }
            return rule;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 宽松解析消息类型：先按**枚举名**（大小写不敏感），再按**协议 code**。
     * 均不命中返回 {@code null}（由派发方回落默认类型）。
     */
    public static A2AMessageType parseMessageType(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof A2AMessageType) {
            return (A2AMessageType) raw;
        }
        String s = String.valueOf(raw).trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return A2AMessageType.valueOf(s.toUpperCase());
        } catch (IllegalArgumentException ignored) {
            // 非枚举名，继续按 code 尝试
        }
        try {
            for (A2AMessageType type : A2AMessageType.values()) {
                if (type.getCode().equalsIgnoreCase(s)) {
                    return type;
                }
            }
        } catch (Exception ignored) {
            // 兜底
        }
        return null;
    }

    /** 宽松解析动作（未知/空 → SEND）。 */
    public static Action parseAction(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return Action.SEND;
        }
        try {
            return Action.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return Action.SEND;
        }
    }

    /** 便捷：从 JSON 数组批量解析（跳过无效项）。 */
    public static java.util.List<A2ARule> fromJsonArray(JSONArray array) {
        java.util.List<A2ARule> list = new java.util.ArrayList<>();
        if (array == null) {
            return list;
        }
        for (int i = 0; i < array.size(); i++) {
            A2ARule rule = null;
            try {
                rule = fromJson(array.getJSONObject(i));
            } catch (Exception ignored) {
                // 单项异常不影响其余
            }
            if (rule != null) {
                list.add(rule);
            }
        }
        return list;
    }

    private static String generateRuleId(String flowId, String key) {
        String f = flowId != null ? flowId : "flow";
        String k = key != null ? key : "rule";
        return f + "#" + k;
    }

    private static String emptyToNull(String s) {
        return (s == null || s.trim().isEmpty()) ? null : s.trim();
    }

    @Override
    public String toString() {
        return "A2ARule{" +
                "ruleId='" + ruleId + '\'' +
                ", fromFlow='" + fromFlow + '\'' +
                ", fromActivity='" + fromActivity + '\'' +
                ", fromStep=" + fromStep +
                ", toScene='" + toScene + '\'' +
                ", messageType=" + messageType +
                ", condition='" + condition + '\'' +
                ", action=" + action +
                ", enabled=" + enabled +
                '}';
    }
}
