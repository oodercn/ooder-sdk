package net.ooder.a2a.rule;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * ★ 2026-09-12（A2A 落地 Step 3）：**埋线规则登记簿**。
 *
 * <p>承载流程定义 {@code a2aRules} 与运行期动态注入的埋线规则，按
 * flow / activity / condition 匹配，供 {@link net.ooder.a2a.A2AProtocolService#fireBuryPoint} 消费。</p>
 *
 * <p><b>匹配口径</b>：</p>
 * <ul>
 *   <li>{@code enabled=false} 跳过；</li>
 *   <li>{@code fromFlow} 空 = 不限，否则须等于入参 flowId；</li>
 *   <li>{@code fromActivity} 空 = 不限，否则须等于入参 activityId；</li>
 *   <li>{@code condition} 空 = 恒真；否则支持 {@code key}（context[key]==Boolean.TRUE 或字符串 "true"）
 *       与 {@code !key}（取反）；<b>未知键 → 不匹配并 WARN</b>；</li>
 *   <li>任何异常都不得抛出（单条规则异常仅告警跳过）。</li>
 * </ul>
 *
 * <p>启动时可选加载 classpath 资源 {@code a2a-bury-rules.json}（数组，或 {@code {"rules":[...]}}），
 * <b>读不到只 WARN 不阻断</b>。</p>
 *
 * @author Ooder Team
 */
@Component
public class A2ARuleRegistry {

    private static final Logger log = LoggerFactory.getLogger(A2ARuleRegistry.class);

    /** 默认 classpath 埋线规则资源名。 */
    public static final String DEFAULT_RESOURCE = "a2a-bury-rules.json";

    private final List<A2ARule> rules = new CopyOnWriteArrayList<>();

    /** 启动时可选加载 classpath 埋线规则（缺失/异常均只 WARN）。 */
    @PostConstruct
    public void init() {
        loadBuryRulesFromClasspath(DEFAULT_RESOURCE);
    }

    // ==================== 登记 ====================

    /** 批量登记规则（跳过 null；返回实际登记条数）。 */
    public int register(List<A2ARule> newRules) {
        if (newRules == null || newRules.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (A2ARule rule : newRules) {
            if (rule == null || rule.getToScene() == null) {
                continue;
            }
            rules.add(rule);
            count++;
        }
        if (count > 0) {
            log.info("[A2A-Rule] 已登记埋线规则 {} 条，当前总数={}", count, rules.size());
        }
        return count;
    }

    /** 登记某个流程定义的 {@code a2aRules} 数组（元素经 {@link A2ARule#fromFlowDef} 映射）。 */
    public int registerFlowRules(String flowId, JSONArray array) {
        if (array == null || array.isEmpty()) {
            return 0;
        }
        List<A2ARule> parsed = new ArrayList<>();
        for (int i = 0; i < array.size(); i++) {
            try {
                A2ARule rule = A2ARule.fromFlowDef(flowId, array.getJSONObject(i));
                if (rule != null) {
                    parsed.add(rule);
                }
            } catch (Exception e) {
                log.warn("[A2A-Rule] 流程埋线解析失败(跳过): flowId={}, index={}, err={}", flowId, i, e.getMessage());
            }
        }
        return register(parsed);
    }

    /** 当前全部规则快照。 */
    public List<A2ARule> all() {
        return new ArrayList<>(rules);
    }

    /** 当前规则总数。 */
    public int size() {
        return rules.size();
    }

    // ==================== 匹配 ====================

    /**
     * 按 flow/activity/context 匹配埋线规则。
     *
     * @param flowId     流程 ID
     * @param activityId 活动 ID
     * @param event      触发事件（当前口径不参与匹配，保留用于后续扩展）
     * @param context    触发上下文（条件求值来源）
     * @return 命中的规则列表（永不为 null）
     */
    public List<A2ARule> match(String flowId, String activityId, String event, Map<String, Object> context) {
        List<A2ARule> matched = new ArrayList<>();
        for (A2ARule rule : rules) {
            try {
                if (rule == null || !rule.isEnabled()) {
                    continue;
                }
                if (!isBlank(rule.getFromFlow()) && !rule.getFromFlow().equals(flowId)) {
                    continue;
                }
                if (!isBlank(rule.getFromActivity()) && !rule.getFromActivity().equals(activityId)) {
                    continue;
                }
                if (!conditionMatches(rule.getCondition(), context)) {
                    continue;
                }
                matched.add(rule);
            } catch (Exception e) {
                // ★ 单条规则异常不得影响其余规则，更不得抛出到调用方
                log.warn("[A2A-Rule] 规则匹配异常(跳过该条): rule={}, err={}",
                        rule != null ? rule.getRuleId() : null, e.toString());
            }
        }
        return matched;
    }

    /**
     * 条件求值：空 = 恒真；{@code key} = context[key] 为 Boolean.TRUE 或字符串 "true"；
     * {@code !key} = 上述取反；未知键（context 不含该 key）= 不匹配 + WARN。
     */
    private boolean conditionMatches(String condition, Map<String, Object> context) {
        if (isBlank(condition)) {
            return true;
        }
        String expr = condition.trim();
        boolean negate = expr.startsWith("!");
        String key = negate ? expr.substring(1).trim() : expr;
        if (key.isEmpty()) {
            log.warn("[A2A-Rule] 条件表达式无有效键，判定不匹配: condition={}", condition);
            return false;
        }
        if (context == null || !context.containsKey(key)) {
            log.warn("[A2A-Rule] 埋线条件引用了上下文不存在的键，判定不匹配: condition={}, key={}, contextKeys={}",
                    condition, key, context != null ? context.keySet() : null);
            return false;
        }
        Object value = context.get(key);
        boolean truthy = (value instanceof Boolean && (Boolean) value)
                || (value != null && "true".equalsIgnoreCase(String.valueOf(value)));
        return negate != truthy;
    }

    // ==================== classpath 装载 ====================

    /**
     * 从 classpath 加载埋线规则（可选，读不到只 WARN）。
     *
     * <p>支持两种格式：JSON 数组，或 {@code {"rules":[...]}}。</p>
     */
    public int loadBuryRulesFromClasspath(String resourceName) {
        String res = isBlank(resourceName) ? DEFAULT_RESOURCE : resourceName;
        InputStream in = null;
        try {
            ClassLoader cl = Thread.currentThread().getContextClassLoader();
            in = cl != null ? cl.getResourceAsStream(res) : null;
            if (in == null) {
                in = A2ARuleRegistry.class.getClassLoader().getResourceAsStream(res);
            }
            if (in == null) {
                log.warn("[A2A-Rule] 未找到 classpath 埋线规则 {}（可选资源，跳过加载）", res);
                return 0;
            }
            java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int n;
            while ((n = in.read(chunk)) > 0) {
                buf.write(chunk, 0, n);
            }
            String text = new String(buf.toByteArray(), StandardCharsets.UTF_8).trim();
            if (text.isEmpty()) {
                log.warn("[A2A-Rule] classpath 埋线规则 {} 为空，跳过", res);
                return 0;
            }
            JSONArray array = parseRuleArray(text);
            int count = register(A2ARule.fromJsonArray(array));
            log.info("[A2A-Rule] 已从 classpath {} 加载埋线规则 {} 条", res, count);
            return count;
        } catch (Exception e) {
            log.warn("[A2A-Rule] 加载 classpath 埋线规则失败(非致命): res={}, err={}", res, e.toString());
            return 0;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                    // ignore
                }
            }
        }
    }

    /** 解析两种格式：JSON 数组，或 {@code {"rules":[...]}}。 */
    private JSONArray parseRuleArray(String text) {
        Object parsed = JSON.parse(text);
        if (parsed instanceof JSONArray) {
            return (JSONArray) parsed;
        }
        if (parsed instanceof JSONObject) {
            Object nested = ((JSONObject) parsed).get("rules");
            if (nested instanceof JSONArray) {
                return (JSONArray) nested;
            }
        }
        return new JSONArray();
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
