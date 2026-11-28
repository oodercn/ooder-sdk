package net.ooder.scene.flow.internal;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * ★ 2026-11-06（D-W26）：人类决策值统一出口。
 *
 * <p><b>问题</b>：同一份定义出边条件（如 {@code userAction == 'confirmed' || approvalAction == 'approved'}），
 * 虚拟待办路径（{@code VirtualTodoService#resume}）写入了决策值，实体待办路径
 * （{@code MyTodosController#advanceBpmTask}）却只按路由**名称**猜，导致真人点「批准」时
 * "无法确定目标路由（通过）"。</p>
 *
 * <p><b>约束</b>：两条路径必须用同一套键与同一套取值，禁止各写一份。本类即唯一来源。</p>
 */
public final class HumanDecision {

    private HumanDecision() {
    }

    /**
     * 构造标准决策上下文。
     *
     * @param approved true=通过/确认，false=驳回/退回
     * @param comment  审批意见（可为空）
     */
    public static Map<String, Object> of(boolean approved, String comment) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("action", approved ? "APPROVE" : "REJECT");
        m.put("user_confirm", approved ? "confirmed" : "reject");
        m.put("humanConfirmed", approved);
        m.put("userAction", approved ? "confirmed" : "rejected");
        m.put("approvalAction", approved ? "approved" : "rejected");
        m.put("approvalResult", approved ? "APPROVED" : "REJECTED");
        m.put("confirmed", approved);
        if (comment != null && !comment.isEmpty()) {
            m.put("approvalComment", comment);
            m.put("comment", comment);
        }
        return m;
    }

    /**
     * 按决策上下文求值出边条件表达式。
     *
     * <p>与 {@link ConditionEvaluator} 的 MVEL-lite 语义保持一致：
     * 支持 {@code ==} / {@code !=}、{@code &&} / {@code ||}，值比对忽略大小写。</p>
     *
     * @return true=条件成立；空表达式返回 false（"无条件"由调用方另行处理）
     */
    public static boolean matches(String expression, Map<String, Object> ctx) {
        if (expression == null || expression.trim().isEmpty() || ctx == null) {
            return false;
        }
        for (String orPart : expression.split("\\|\\|")) {
            if (matchAnd(orPart.trim(), ctx)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchAnd(String expression, Map<String, Object> ctx) {
        for (String andPart : expression.split("&&")) {
            if (!matchAtomic(andPart.trim(), ctx)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchAtomic(String expr, Map<String, Object> ctx) {
        String op = expr.contains("==") ? "==" : (expr.contains("!=") ? "!=" : null);
        if (op == null) {
            // 裸键：上下文里存在且为真即成立
            Object v = ctx.get(strip(expr));
            return v != null && (Boolean.TRUE.equals(v) || "true".equalsIgnoreCase(String.valueOf(v)));
        }
        String[] parts = expr.split(op, 2);
        String key = strip(parts[0]);
        String expected = strip(parts[1]);
        Object actual = ctx.get(key);
        if (actual == null) {
            actual = ctx.get("_" + key);
        }
        if ("==".equals(op)) {
            return actual != null && expected.equalsIgnoreCase(String.valueOf(actual).trim());
        }
        return actual == null || !expected.equalsIgnoreCase(String.valueOf(actual).trim());
    }

    private static String strip(String s) {
        String v = s == null ? "" : s.trim();
        if (v.length() >= 2 && ((v.startsWith("'") && v.endsWith("'")) || (v.startsWith("\"") && v.endsWith("\"")))) {
            v = v.substring(1, v.length() - 1);
        }
        return v.trim();
    }

    /** 供日志/取证：把决策上下文压成一行。 */
    public static String describe(Map<String, Object> ctx) {
        if (ctx == null) {
            return "{}";
        }
        StringBuilder sb = new StringBuilder("{");
        for (Map.Entry<String, Object> e : ctx.entrySet()) {
            if (sb.length() > 1) sb.append(", ");
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.append('}').toString();
    }

    /** 归一化：大小写无关的决策码。 */
    public static String normalize(String token) {
        return token == null ? "" : token.trim().toUpperCase(Locale.ROOT);
    }
}
