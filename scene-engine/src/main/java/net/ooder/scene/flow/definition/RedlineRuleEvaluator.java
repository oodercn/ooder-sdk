package net.ooder.scene.flow.definition;

import java.math.BigDecimal;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 红线规则求值器 —— C18「钱 / 合同 / 对外承诺 → 默认必须人工」的阈值 DSL。
 *
 * <p><b>背景</b>：{@code config.critical=true} 只能表达"这个节点永远是红线"，无法表达
 * "金额超过 X 才是红线"。财务场景的真实需求是后者（小额自动、大额必须人工），
 * 故在 HUMAN 节点 config 增 {@code redlineWhen} 条件表达式，命中即等同 {@code critical=true}
 * （前端短路自动放行 + 服务端超时禁止自动通过 + 超时升级人工）。</p>
 *
 * <h3>DSL 语法</h3>
 * <pre>
 *   &lt;变量&gt; &lt;op&gt; &lt;字面量&gt;     op ∈ &gt;= &gt; &lt;= &lt; == !=
 *   &lt;字面量&gt; &lt;op&gt; &lt;变量&gt;     反向写法自动翻转运算符（50000 &lt; amount 等价 amount &gt; 50000）
 *   条件1 &amp;&amp; 条件2              逻辑与（优先级高于 ||）
 *   条件3 || 条件4              逻辑或
 *   裸变量                       真值判定（true/'true'/非零数字/非空标记 → 真）
 *   外层括号可剥离：(amount &gt; 50000) &amp;&amp; (currency == 'CNY')
 * </pre>
 *
 * <p>变量取值来自流程实例 context（扁平 key；未命中时回退 {@code _+key} 变体，与
 * {@code HumanBehaviorKeys.CTX_PREFIX} 约定一致）；比较两侧都可以是变量。
 * 金额一律用 {@link BigDecimal} 比较，支持千分位、货币符号、下划线分隔、小数与负数
 * （{@code 120,000.00} / {@code ￥50000} / {@code -100} 均可）。</p>
 *
 * <h3>语义（三条，全部由 {@code RedlineRuleEvaluatorTest} 锁定）</h3>
 * <ol>
 *   <li><b>未配置</b>（null/空白）→ 不命中 —— 存量定义行为零变化；</li>
 *   <li><b>可求值</b> → 按求值结果；其中「变量缺失」与「非数值参与数值比较」→ 不命中该条件
 *       （无法判定即不升级红线，避免误伤）；</li>
 *   <li><b>表达式语法非法</b> → <b>命中</b>（fail-closed，宁严不宽）—— 配置写错时不能反而
 *       把红线静默关掉（对应文章「原则三」：让本该把关的人失去把关机会，比流程慢几小时严重得多）。</li>
 * </ol>
 *
 * <p><b>左操作数 = 数据，右操作数 = 阈值</b>（语义②的细分，二者刻意不同）：</p>
 * <ul>
 *   <li>左值（被判断的数据）缺失或非数值 → <b>不命中</b>：该条件不适用，不升级为红线；</li>
 *   <li>右值（阈值）不可解析（非数字、且不是已定义变量/引号字面量）→ <b>命中</b>：
 *       阈值不可知时无法证明未越线，必须保守按红线处理；</li>
 *   <li>结构错误（悬空逻辑符、垃圾操作数如 {@code >>5}、左右缺项）与运行时数据无关，一律 fail-closed。</li>
 * </ul>
 *
 * <p>无状态、无 Spring 依赖（与 {@code HumanOperationEngine} 同理由使用方直接实例化），纯函数便于单测。</p>
 *
 * @since 2026-09-10（C18）
 */
public class RedlineRuleEvaluator {

    /** 比较运算符：长运算符在前，避免 {@code >=} 被 {@code >} 抢先匹配 */
    private static final String[] OPERATORS = {">=", "<=", "==", "!=", ">", "<"};

    /** 证据提取（reason 用）：表达式里第一个「变量 运算符 字面量」 */
    private static final Pattern FIRST_COMPARISON =
        Pattern.compile("([A-Za-z_][A-Za-z0-9_]*)\\s*(>=|<=|==|!=|>|<)\\s*([^\\s&|()]+)");

    /** 合法变量名（用于操作数结构校验：非法标识符 = 表达式写错） */
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    /** 求值结果 */
    public static final class Result {
        private final boolean matched;
        private final String reason;
        private final boolean degraded;

        Result(boolean matched, String reason, boolean degraded) {
            this.matched = matched;
            this.reason = reason;
            this.degraded = degraded;
        }

        /** 是否判定为红线（true = 必须人工） */
        public boolean isMatched() {
            return matched;
        }

        /** 判定依据（可读文本，供前端/审计展示"为什么必须人工"） */
        public String getReason() {
            return reason;
        }

        /** 是否因表达式非法而降级（fail-closed 命中） */
        public boolean isDegraded() {
            return degraded;
        }
    }

    /**
     * 求值红线条件。
     *
     * @param expression 条件表达式（{@code config.redlineWhen}）
     * @param context    流程实例 context
     * @return 结果（matched + reason + degraded）
     */
    public Result evaluate(String expression, Map<String, Object> context) {
        if (expression == null || expression.trim().isEmpty()) {
            return new Result(false, "未配置红线条件", false);
        }
        // 全角空格归一（中文输入法常见）：避免"看起来有空格"却被判为非法表达式
        String expr = expression.trim().replace('\u3000', ' ');
        try {
            assertNoDanglingLogicalOperator(expr);
            boolean matched = evalOr(expr, context);
            return new Result(matched, buildReason(expr, matched, context), false);
        } catch (RuntimeException e) {
            return new Result(true, "红线条件无法解析(按红线处理): " + expr + " · " + e.getMessage(), true);
        }
    }

    /** 便捷入口：仅需布尔判定 */
    public boolean matches(String expression, Map<String, Object> context) {
        return evaluate(expression, context).isMatched();
    }

    // ===== 求值 =====

    /**
     * 拦截悬空逻辑符（如 {@code amount > 50000 &&}）：{@code String.split} 会丢弃尾部空片段，
     * 不显式拦截就会把"未写完的表达式"静默当作"去掉尾部运算符"，与 fail-closed 语义冲突
     * （实测用例 {@code RedlineRuleEvaluatorTest#invalid_expression_fails_closed} 暴露）。
     */
    private void assertNoDanglingLogicalOperator(String expr) {
        if (expr.endsWith("&&") || expr.endsWith("||")) {
            throw new IllegalArgumentException("逻辑运算符悬空");
        }
    }

    private boolean evalOr(String expr, Map<String, Object> ctx) {
        for (String part : expr.split("\\|\\|")) {
            if (evalAnd(part, ctx)) {
                return true;
            }
        }
        return false;
    }

    private boolean evalAnd(String expr, Map<String, Object> ctx) {
        for (String part : expr.split("&&")) {
            if (!evalPart(part, ctx)) {
                return false;
            }
        }
        return true;
    }

    /** 单个条件片段：剥外层括号后递归（括号内仍含逻辑运算符时按同级再求值） */
    private boolean evalPart(String part, Map<String, Object> ctx) {
        String p = stripOuterParens(part.trim());
        if (p.isEmpty()) {
            throw new IllegalArgumentException("存在空条件片段");
        }
        if (p.contains("||")) {
            return evalOr(p, ctx);
        }
        if (p.contains("&&")) {
            return evalAnd(p, ctx);
        }
        return evalAtomic(p, ctx);
    }

    private boolean evalAtomic(String expr, Map<String, Object> ctx) {
        String op = null;
        int idx = -1;
        for (String candidate : OPERATORS) {
            int i = expr.indexOf(candidate);
            if (i > 0) {
                op = candidate;
                idx = i;
                break;
            }
        }
        if (op == null) {
            // 裸变量：真值判定
            if (expr.contains(" ") || expr.contains("(") || expr.contains(")")) {
                throw new IllegalArgumentException("无法识别的条件: " + expr);
            }
            return truthy(lookup(ctx, expr));
        }
        String left = expr.substring(0, idx).trim();
        String right = expr.substring(idx + op.length()).trim();
        if (left.isEmpty() || right.isEmpty()) {
            throw new IllegalArgumentException("比较表达式不完整: " + expr);
        }
        if (left.contains(" ") || left.contains("(") || left.contains(")")) {
            throw new IllegalArgumentException("变量名非法: " + left);
        }
        // ★ 语法校验必须与运行时数据无关：左右操作数若既非数字/引号字面量、也非合法标识符，
        //   即属表达式写错 → fail-closed。此前"左变量恰好缺失"会先短路成"未命中"，
        //   使 `query >>> 5`（query 缺失）这类非法表达式被静默当作非红线
        //   （2026-09-11 部署产物真机验证第 5 例暴露）。
        if (!isParsableOperand(left)) {
            throw new IllegalArgumentException("左操作数非法: " + left);
        }
        if (!isParsableOperand(right)) {
            throw new IllegalArgumentException("阈值不可解析: " + right);
        }
        Object leftVal = lookup(ctx, left);
        if (leftVal == null) {
            // 左值不是变量 → 兼容"字面量在左"写法（50000 < amount / 'CNY' == currency）：翻转运算符
            Object rightVal = lookup(ctx, right);
            if (rightVal != null) {
                return compare(flip(op), rightVal, left, ctx);
            }
            // 变量缺失 → 该条件不成立（不因此升级为红线）
            return false;
        }
        return compare(op, leftVal, right, ctx);
    }

    private boolean compare(String op, Object actual, String literalRaw, Map<String, Object> ctx) {
        String lit = literalRaw.replace("'", "").replace("\"", "").trim();
        BigDecimal a = toNumber(actual);
        BigDecimal b = toNumber(lit);
        if (b == null) {
            // 右侧也可能是变量（amount > threshold）
            Object litVal = lookup(ctx, lit);
            if (litVal != null) {
                b = toNumber(litVal);
            }
        }
        boolean equality = "==".equals(op) || "!=".equals(op);
        if (equality) {
            boolean eq = (a != null && b != null)
                ? a.compareTo(b) == 0
                : lit.equals(String.valueOf(actual).trim());
            return "==".equals(op) ? eq : !eq;
        }
        if (b == null) {
            throw new IllegalArgumentException("阈值不是数字: " + literalRaw);
        }
        if (a == null) {
            // 变量存在但非数值 → 无法判定，不视为红线
            return false;
        }
        int cmp = a.compareTo(b);
        switch (op) {
            case ">":  return cmp > 0;
            case ">=": return cmp >= 0;
            case "<":  return cmp < 0;
            case "<=": return cmp <= 0;
            default:   throw new IllegalArgumentException("不支持的运算符: " + op);
        }
    }

    /**
     * 操作数结构校验：数字 / 引号字面量 / 合法标识符 三者之外一律视为表达式写错。
     *
     * <p>注意：**合法标识符但未定义**不算语法错误（属"数据缺失"，按语义②不命中），
     * 因此这里只做结构与字符集判断，不做取值判断。</p>
     */
    private boolean isParsableOperand(String raw) {
        if (raw == null || raw.isEmpty()) {
            return false;
        }
        if (raw.startsWith("'") || raw.startsWith("\"")) {
            return true;
        }
        if (toNumber(raw) != null) {
            return true;
        }
        return IDENTIFIER.matcher(raw).matches();
    }

    /** 翻转运算符（用于"字面量在左"的写法） */
    private String flip(String op) {
        switch (op) {
            case ">":  return "<";
            case "<":  return ">";
            case ">=": return "<=";
            case "<=": return ">=";
            default:   return op; // == / != 对称
        }
    }

    // ===== 取值与类型转换 =====

    private Object lookup(Map<String, Object> ctx, String key) {
        if (ctx == null || key == null) {
            return null;
        }
        Object v = ctx.get(key);
        if (v == null) {
            v = ctx.get(HumanBehaviorKeys.CTX_PREFIX + key);
        }
        return v;
    }

    private boolean truthy(Object v) {
        if (v == null) {
            return false;
        }
        if (v instanceof Boolean) {
            return (Boolean) v;
        }
        if (v instanceof Number) {
            return new BigDecimal(String.valueOf(v)).compareTo(BigDecimal.ZERO) != 0;
        }
        String s = String.valueOf(v).trim();
        if (s.isEmpty() || "false".equalsIgnoreCase(s) || "null".equalsIgnoreCase(s)) {
            return false;
        }
        if ("true".equalsIgnoreCase(s)) {
            return true;
        }
        BigDecimal n = toNumber(s);
        if (n != null) {
            return n.compareTo(BigDecimal.ZERO) != 0;
        }
        return true; // 非空标记（如对外承诺编号 / 'Y'）
    }

    /** 数字解析：清洗千分位/下划线/货币符号/各种空格；非数值返回 null（不抛） */
    private BigDecimal toNumber(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof BigDecimal) {
            return (BigDecimal) v;
        }
        if (v instanceof Number) {
            return new BigDecimal(String.valueOf(v));
        }
        String s = String.valueOf(v).trim()
            .replace(",", "")
            .replace("_", "")
            .replace("￥", "")
            .replace("¥", "")
            .replace("$", "")
            .replace(" ", "")
            .replace("\u3000", "");
        if (s.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ===== 文本工具 =====

    /** 剥离外层成对括号（仅当首尾配对且覆盖整串；先剥再递归，避免影响内部逻辑） */
    private String stripOuterParens(String s) {
        String cur = s;
        while (cur.length() >= 2 && cur.charAt(0) == '(' && cur.charAt(cur.length() - 1) == ')') {
            int depth = 0;
            boolean wraps = true;
            for (int i = 0; i < cur.length(); i++) {
                char c = cur.charAt(i);
                if (c == '(') {
                    depth++;
                } else if (c == ')') {
                    depth--;
                    if (depth == 0 && i != cur.length() - 1) {
                        wraps = false;
                        break;
                    }
                }
            }
            if (!wraps || depth != 0) {
                break;
            }
            cur = cur.substring(1, cur.length() - 1).trim();
        }
        return cur;
    }

    /** 组装判定依据：表达式 + 结论 + 「变量=实际值」证据（便于事后解释"为什么必须人工"） */
    private String buildReason(String expr, boolean matched, Map<String, Object> ctx) {
        StringBuilder sb = new StringBuilder(expr).append(matched ? " → 命中红线" : " → 未命中");
        Matcher m = FIRST_COMPARISON.matcher(expr);
        if (m.find()) {
            String key = m.group(1);
            Object val = lookup(ctx, key);
            sb.append("（").append(key).append("=").append(val == null ? "缺失" : String.valueOf(val)).append("）");
        }
        return sb.toString();
    }
}
