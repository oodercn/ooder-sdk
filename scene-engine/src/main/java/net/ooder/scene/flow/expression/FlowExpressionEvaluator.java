package net.ooder.scene.flow.expression;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 流程表达式求值器（v1 定义专用，2026-11-08 流程权限窗口）。
 *
 * <p><b>为什么新增</b>：旧 {@code ConditionEvaluator} 只支持 {@code ==/>=/<=/>/<} 与
 * {@code &&/||} 的字符串切分，既不支持 {@code ${...}} 占位符，也不支持函数与嵌套变量；
 * 设计器权限面板/路由条件里写入的表达式无法被正确消费。本类提供与前端表达式编辑器
 * 同一套语法的服务端实现，供路由条件、权限表达式、字段权限表达式统一调用。</p>
 *
 * <h3>语法</h3>
 * <pre>
 *   ${form.amount} &gt; 5000 && hasAnyRole('manager','director')
 *   ${amount} &gt;= 1000 || user.dept == 'FIN'
 *   contains(form.tags, 'vip') &amp;&amp; !isEmpty(form.owner)
 *   数组：status in ['APPROVED','CONFIRMED']
 * </pre>
 *
 * <p>支持：数值/字符串/布尔/null 字面量；{@code + - * / %} 算术；{@code == != > >= < <=}
 * 比较；{@code && || !} 逻辑；括号；数组字面量 {@code [...]}；{@code in} 成员判断；
 * 嵌套变量读取（{@code form.amount}、{@code user.roles}）；函数白名单。</p>
 *
 * <p><b>错误策略</b>：语法错误、未知函数、非法比较一律抛出 {@link ExpressionException}
 * （带位置与原文），绝不静默返回 false —— 配置写错必须让用户看见，而不是悄悄把权限关掉。</p>
 *
 * <p>无 Spring 依赖，纯函数，便于单测与多引擎复用。</p>
 *
 * @since 2026-11-08
 */
public final class FlowExpressionEvaluator {

    private FlowExpressionEvaluator() {
    }

    /** 供前端/审计展示的函数清单（顺序即提示顺序）。 */
    public static final Map<String, String> FUNCTIONS = new LinkedHashMap<>();

    static {
        FUNCTIONS.put("hasRole(role)", "当前用户是否拥有指定角色");
        FUNCTIONS.put("hasAnyRole(r1, r2, ...)", "当前用户是否拥有任一角色");
        FUNCTIONS.put("hasUser(userId)", "当前用户是否等于指定用户");
        FUNCTIONS.put("hasAnyUser(u1, u2, ...)", "当前用户是否为指定人员之一");
        FUNCTIONS.put("contains(haystack, needle)", "字符串/集合是否包含");
        FUNCTIONS.put("startsWith(text, prefix)", "字符串前缀判断");
        FUNCTIONS.put("endsWith(text, suffix)", "字符串后缀判断");
        FUNCTIONS.put("len(value)", "字符串/集合长度");
        FUNCTIONS.put("isEmpty(value)", "是否为空");
        FUNCTIONS.put("isNotEmpty(value)", "是否非空");
        FUNCTIONS.put("number(value)", "转数值，失败抛错");
        FUNCTIONS.put("str(value)", "转字符串");
        FUNCTIONS.put("upper(text)", "转大写");
        FUNCTIONS.put("lower(text)", "转小写");
        FUNCTIONS.put("coalesce(v1, v2, ...)", "返回第一个非空值");
        FUNCTIONS.put("eq(a, b) / ne(a, b)", "相等/不等（函数形式）");
        FUNCTIONS.put("and(a, b) / or(a, b) / not(a)", "逻辑函数形式");
        // ★ 2026-11-10「动态主体」：当前人的组织关系（由服务端 /subject-resolve 预解析后注入 context）
        FUNCTIONS.put("isDeptManager()", "当前人是否为其所在部门的负责人（部门经理）");
        FUNCTIONS.put("isLeader()", "当前人是否领导（部门负责人；若本人即负责人则向上取上级负责人）");
        FUNCTIONS.put("hasDept(deptId)", "当前人所在部门或其部门链是否包含指定部门");
        FUNCTIONS.put("myDept()", "当前人所在部门 ID");
        FUNCTIONS.put("myTopDept()", "当前人所在部门的顶级部门 ID");
    }

    /** 表达式异常：携带原文与出错位置，便于前端定位。 */
    public static final class ExpressionException extends RuntimeException {
        private final String expression;
        private final int position;

        public ExpressionException(String message, String expression, int position) {
            super(message + " @ " + position + " · " + expression);
            this.expression = expression;
            this.position = position;
        }

        public String getExpression() {
            return expression;
        }

        public int getPosition() {
            return position;
        }
    }

    /** 校验结果（前端“校验”按钮直接消费）。 */
    public static final class ValidationResult {
        private final boolean valid;
        private final String message;
        private final int position;
        private final Set<String> variables;

        private ValidationResult(boolean valid, String message, int position, Set<String> variables) {
            this.valid = valid;
            this.message = message;
            this.position = position;
            this.variables = variables;
        }

        public boolean isValid() {
            return valid;
        }

        public String getMessage() {
            return message;
        }

        public int getPosition() {
            return position;
        }

        public Set<String> getVariables() {
            return variables;
        }
    }

    /** 判断一个条件串是否应按“表达式”解析（否则沿用精确匹配语义）。 */
    public static boolean looksLikeExpression(String condition) {
        if (condition == null) {
            return false;
        }
        String c = condition.trim();
        if (c.isEmpty()) {
            return false;
        }
        if (c.contains("${")) {
            return true;
        }
        if (c.contains("&&") || c.contains("||") || c.contains("==") || c.contains("!=")
                || c.contains(">=") || c.contains("<=") || c.contains(">") || c.contains("<")) {
            return true;
        }
        if (c.contains("(") && c.contains(")")) {
            return true;
        }
        return c.startsWith("!") || c.startsWith("-");
    }

    /** 语法校验：不依赖运行数据，只解析结构并收集引用变量。 */
    public static ValidationResult validate(String expression) {
        if (expression == null || expression.trim().isEmpty()) {
            return new ValidationResult(false, "表达式为空", 0, Set.of());
        }
        try {
            Parser parser = new Parser(normalize(expression));
            Node node = parser.parse();
            Set<String> vars = new LinkedHashSet<>();
            node.collectVariables(vars);
            node.checkFunctions();
            return new ValidationResult(true, "OK", 0, vars);
        } catch (ExpressionException e) {
            return new ValidationResult(false, e.getMessage(), e.getPosition(), Set.of());
        }
    }

    /** 求值并返回原始结果（字符串/数值/布尔/集合/null）。 */
    public static Object evaluate(String expression, Map<String, Object> context) {
        if (expression == null || expression.trim().isEmpty()) {
            return Boolean.TRUE;
        }
        Parser parser = new Parser(normalize(expression));
        Node node = parser.parse();
        node.checkFunctions();
        return node.eval(context == null ? Map.of() : context);
    }

    /** 求值并转布尔（路由/权限判定入口）。 */
    public static boolean evaluateBoolean(String expression, Map<String, Object> context) {
        if (expression == null || expression.trim().isEmpty()) {
            return true;
        }
        Object value = evaluate(expression, context);
        return truthy(value);
    }

    /**
     * 归一化：把 {@code ${...}} 占位符的花括号剥掉，保留内部变量/表达式。
     * 同时把中文全角空格与全角运算符归一，避免“看起来一样、机器不认”。
     */
    private static String normalize(String expression) {
        String s = expression.replace('\u3000', ' ')
                .replace("＞", ">").replace("＜", "<").replace("＝", "=")
                .replace("（", "(").replace("）", ")")
                .replace("，", ",");
        // ${form.amount} -> form.amount ；${a > b} -> a > b
        s = s.replace("${", " ").replace("}", " ");
        return s.trim();
    }

    private static boolean truthy(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        if (value instanceof Number) {
            return new BigDecimal(String.valueOf(value)).compareTo(BigDecimal.ZERO) != 0;
        }
        if (value instanceof Collection<?>) {
            return !((Collection<?>) value).isEmpty();
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty() || "false".equalsIgnoreCase(text) || "null".equalsIgnoreCase(text)) {
            return false;
        }
        if ("true".equalsIgnoreCase(text)) {
            return true;
        }
        BigDecimal number = toNumber(text);
        if (number != null) {
            return number.compareTo(BigDecimal.ZERO) != 0;
        }
        return true;
    }

    private static BigDecimal toNumber(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof BigDecimal) {
            return (BigDecimal) value;
        }
        if (value instanceof Number) {
            return new BigDecimal(String.valueOf(value));
        }
        String text = String.valueOf(value).trim()
                .replace(",", "").replace("_", "")
                .replace("￥", "").replace("¥", "").replace("$", "")
                .replace(" ", "").replace("\u3000", "");
        if (text.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String textOf(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static Object resolveVariable(Map<String, Object> context, String name) {
        Object direct = context.get(name);
        if (direct != null) {
            return direct;
        }
        Object prefixed = context.get("_" + name);
        if (prefixed != null) {
            return prefixed;
        }
        if (name.contains(".")) {
            Object current = context;
            for (String segment : name.split("\\.")) {
                if (current instanceof Map<?, ?> map) {
                    current = map.get(segment);
                } else {
                    return null;
                }
                if (current == null) {
                    return null;
                }
            }
            return current;
        }
        return null;
    }

    // ==================== AST ====================

    private interface Node {
        Object eval(Map<String, Object> context);

        void collectVariables(Set<String> out);

        default void checkFunctions() {
        }
    }

    private static final class LiteralNode implements Node {
        private final Object value;

        private LiteralNode(Object value) {
            this.value = value;
        }

        @Override
        public Object eval(Map<String, Object> context) {
            return value;
        }

        @Override
        public void collectVariables(Set<String> out) {
        }
    }

    private static final class VariableNode implements Node {
        private final String name;
        private final int position;

        private VariableNode(String name, int position) {
            this.name = name;
            this.position = position;
        }

        @Override
        public Object eval(Map<String, Object> context) {
            return resolveVariable(context, name);
        }

        @Override
        public void collectVariables(Set<String> out) {
            out.add(name);
        }
    }

    private static final class ArrayNode implements Node {
        private final List<Node> elements;

        private ArrayNode(List<Node> elements) {
            this.elements = elements;
        }

        @Override
        public Object eval(Map<String, Object> context) {
            List<Object> values = new ArrayList<>(elements.size());
            for (Node element : elements) {
                values.add(element.eval(context));
            }
            return values;
        }

        @Override
        public void collectVariables(Set<String> out) {
            for (Node element : elements) {
                element.collectVariables(out);
            }
        }

        @Override
        public void checkFunctions() {
            for (Node element : elements) {
                element.checkFunctions();
            }
        }
    }

    private static final class UnaryNode implements Node {
        private final String operator;
        private final Node operand;
        private final int position;

        private UnaryNode(String operator, Node operand, int position) {
            this.operator = operator;
            this.operand = operand;
            this.position = position;
        }

        @Override
        public Object eval(Map<String, Object> context) {
            Object value = operand.eval(context);
            if ("!".equals(operator)) {
                return !truthy(value);
            }
            BigDecimal number = toNumber(value);
            if (number == null) {
                throw new ExpressionException("一元负号要求数值，实际=" + value, "-" + value, position);
            }
            return number.negate();
        }

        @Override
        public void collectVariables(Set<String> out) {
            operand.collectVariables(out);
        }

        @Override
        public void checkFunctions() {
            operand.checkFunctions();
        }
    }

    private static final class BinaryNode implements Node {
        private final String operator;
        private final Node left;
        private final Node right;
        private final int position;

        private BinaryNode(String operator, Node left, Node right, int position) {
            this.operator = operator;
            this.left = left;
            this.right = right;
            this.position = position;
        }

        @Override
        public Object eval(Map<String, Object> context) {
            if ("&&".equals(operator)) {
                return truthy(left.eval(context)) && truthy(right.eval(context));
            }
            if ("||".equals(operator)) {
                return truthy(left.eval(context)) || truthy(right.eval(context));
            }
            Object l = left.eval(context);
            Object r = right.eval(context);
            switch (operator) {
                case "==":
                    return equalsValue(l, r);
                case "!=":
                    return !equalsValue(l, r);
                case ">":
                case ">=":
                case "<":
                case "<=":
                    return compare(operator, l, r, position);
                case "+":
                    if (l instanceof Number || r instanceof Number) {
                        BigDecimal a = toNumber(l);
                        BigDecimal b = toNumber(r);
                        if (a == null || b == null) {
                            return textOf(l) + textOf(r);
                        }
                        return a.add(b);
                    }
                    return textOf(l) + textOf(r);
                case "-":
                    return requireNumber(l, position).subtract(requireNumber(r, position));
                case "*":
                    return requireNumber(l, position).multiply(requireNumber(r, position));
                case "/":
                    BigDecimal divisor = requireNumber(r, position);
                    if (divisor.compareTo(BigDecimal.ZERO) == 0) {
                        throw new ExpressionException("除数为 0", "/", position);
                    }
                    return requireNumber(l, position).divide(divisor, 10, java.math.RoundingMode.HALF_UP);
                case "%":
                    return requireNumber(l, position).remainder(requireNumber(r, position));
                case "in":
                    return in(l, r);
                default:
                    throw new ExpressionException("不支持的运算符: " + operator, operator, position);
            }
        }

        private BigDecimal requireNumber(Object value, int pos) {
            BigDecimal number = toNumber(value);
            if (number == null) {
                throw new ExpressionException("要求数值操作数，实际=" + value, String.valueOf(value), pos);
            }
            return number;
        }

        @Override
        public void collectVariables(Set<String> out) {
            left.collectVariables(out);
            right.collectVariables(out);
        }

        @Override
        public void checkFunctions() {
            left.checkFunctions();
            right.checkFunctions();
        }
    }

    private static final class FunctionNode implements Node {
        private final String name;
        private final List<Node> args;
        private final int position;

        private FunctionNode(String name, List<Node> args, int position) {
            this.name = name;
            this.args = args;
            this.position = position;
        }

        @Override
        public void checkFunctions() {
            if (!isKnownFunction(name)) {
                throw new ExpressionException("未知函数: " + name, name, position);
            }
            for (Node arg : args) {
                arg.checkFunctions();
            }
        }

        @Override
        public Object eval(Map<String, Object> context) {
            List<Object> values = new ArrayList<>(args.size());
            for (Node arg : args) {
                values.add(arg.eval(context));
            }
            return apply(name, values, context, position);
        }

        @Override
        public void collectVariables(Set<String> out) {
            for (Node arg : args) {
                arg.collectVariables(out);
            }
        }
    }

    private static boolean isKnownFunction(String name) {
        switch (name) {
            case "hasRole": case "hasAnyRole": case "hasUser": case "hasAnyUser":
            case "contains": case "startsWith": case "endsWith":
            case "len": case "isEmpty": case "isNotEmpty":
            case "number": case "str": case "upper": case "lower":
            case "coalesce": case "eq": case "ne": case "and": case "or": case "not":
            case "isDeptManager": case "isMyDeptManager": case "isLeader": case "isMyLeader":
            case "hasDept": case "myDept": case "myTopDept":
                return true;
            default:
                return false;
        }
    }

    private static Object apply(String name, List<Object> args, Map<String, Object> context, int position) {
        switch (name) {
            case "hasRole":
                return anyRole(context, args);
            case "hasAnyRole":
                return anyRole(context, args);
            case "hasUser":
                requireArgs(name, args, 1, position);
                return Objects.equals(textOf(args.get(0)), textOf(resolveVariable(context, "userId")))
                        || Objects.equals(textOf(args.get(0)), textOf(resolveVariable(context, "user.id")));
            case "hasAnyUser":
                if (args.isEmpty()) {
                    return false;
                }
                for (Object arg : args) {
                    if (isSameUser(context, arg)) {
                        return true;
                    }
                }
                return false;
            case "contains":
                requireArgs(name, args, 2, position);
                return contains(args.get(0), args.get(1));
            case "startsWith":
                requireArgs(name, args, 2, position);
                return textOf(args.get(0)).startsWith(textOf(args.get(1)));
            case "endsWith":
                requireArgs(name, args, 2, position);
                return textOf(args.get(0)).endsWith(textOf(args.get(1)));
            case "len":
                requireArgs(name, args, 1, position);
                Object value = args.get(0);
                if (value instanceof Collection<?>) {
                    return ((Collection<?>) value).size();
                }
                return textOf(value).length();
            case "isEmpty":
                requireArgs(name, args, 1, position);
                return !truthy(args.get(0));
            case "isNotEmpty":
                requireArgs(name, args, 1, position);
                return truthy(args.get(0));
            case "number":
                requireArgs(name, args, 1, position);
                BigDecimal number = toNumber(args.get(0));
                if (number == null) {
                    throw new ExpressionException("number() 参数不是数值: " + args.get(0), name, position);
                }
                return number;
            case "str":
                requireArgs(name, args, 1, position);
                return textOf(args.get(0));
            case "upper":
                requireArgs(name, args, 1, position);
                return textOf(args.get(0)).toUpperCase(Locale.ROOT);
            case "lower":
                requireArgs(name, args, 1, position);
                return textOf(args.get(0)).toLowerCase(Locale.ROOT);
            case "coalesce":
                for (Object arg : args) {
                    if (arg != null && !textOf(arg).isEmpty()) {
                        return arg;
                    }
                }
                return null;
            case "eq":
                requireArgs(name, args, 2, position);
                return equalsValue(args.get(0), args.get(1));
            case "ne":
                requireArgs(name, args, 2, position);
                return !equalsValue(args.get(0), args.get(1));
            case "and":
                requireArgs(name, args, 2, position);
                return truthy(args.get(0)) && truthy(args.get(1));
            case "or":
                requireArgs(name, args, 2, position);
                return truthy(args.get(0)) || truthy(args.get(1));
            case "not":
                requireArgs(name, args, 1, position);
                return !truthy(args.get(0));
            // ★ 2026-11-10「动态主体」：只读 context 预解析结果，保持本类无 Spring / 无 DB 依赖。
            case "isDeptManager":
            case "isMyDeptManager":
                requireArgs(name, args, 0, position);
                return isSameUser(context, firstPresent(context, "deptManagerId", "__deptManagerId"));
            case "isLeader":
            case "isMyLeader":
                requireArgs(name, args, 0, position);
                return isSameUser(context, firstPresent(context,
                        "leaderId", "__leaderId", "deptManagerId", "__deptManagerId"));
            case "hasDept":
                // 支持多部门（任一命中）：hasDept('A','B')
                if (args.isEmpty()) {
                    throw new ExpressionException("函数 hasDept 至少需要 1 个参数", name, position);
                }
                for (Object arg : args) {
                    if (hasDept(context, textOf(arg))) {
                        return true;
                    }
                }
                return false;
            case "myDept":
                requireArgs(name, args, 0, position);
                return firstPresent(context, "myDeptId", "deptId");
            case "myTopDept":
                requireArgs(name, args, 0, position);
                return firstPresent(context, "myTopDeptId", "topDeptId");
            default:
                throw new ExpressionException("未知函数: " + name, name, position);
        }
    }

    /** 按优先级取 context 中第一个非空值（支持 __ 前缀与裸键双写）。 */
    private static Object firstPresent(Map<String, Object> context, String... keys) {
        if (context == null) {
            return null;
        }
        for (String key : keys) {
            Object value = context.get(key);
            if (value != null && !textOf(value).trim().isEmpty()) {
                return value;
            }
        }
        return null;
    }

    /** 当前用户（userId / user.id）是否等于目标人员。 */
    private static boolean isSameUser(Map<String, Object> context, Object targetUserId) {
        String target = textOf(targetUserId).trim();
        if (target.isEmpty()) {
            return false;
        }
        String me = textOf(resolveVariable(context, "userId")).trim();
        if (me.isEmpty()) {
            me = textOf(resolveVariable(context, "user.id")).trim();
        }
        return !me.isEmpty() && me.equalsIgnoreCase(target);
    }

    /** 当前人部门或部门链是否包含目标部门（部门链支持集合或逗号串）。 */
    private static boolean hasDept(Map<String, Object> context, String deptId) {
        String target = textOf(deptId).trim();
        if (target.isEmpty()) {
            return false;
        }
        Object direct = firstPresent(context, "myDeptId", "deptId");
        if (target.equalsIgnoreCase(textOf(direct).trim())) {
            return true;
        }
        for (String key : new String[]{"deptChain", "myDeptChain"}) {
            Object chain = context == null ? null : context.get(key);
            if (chain instanceof Collection<?>) {
                for (Object dept : (Collection<?>) chain) {
                    if (target.equalsIgnoreCase(textOf(dept).trim())) {
                        return true;
                    }
                }
            } else if (chain != null) {
                for (String dept : textOf(chain).split(",")) {
                    if (target.equalsIgnoreCase(dept.trim())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static void requireArgs(String name, List<Object> args, int count, int position) {
        if (args.size() != count) {
            throw new ExpressionException("函数 " + name + " 需要 " + count + " 个参数，实际 " + args.size(), name, position);
        }
    }

    private static boolean anyRole(Map<String, Object> context, List<Object> args) {
        if (args.isEmpty()) {
            return false;
        }
        Set<String> roles = new LinkedHashSet<>();
        Object roleValue = resolveVariable(context, "roles");
        if (roleValue == null) {
            roleValue = resolveVariable(context, "user.roles");
        }
        if (roleValue instanceof Collection<?>) {
            for (Object role : (Collection<?>) roleValue) {
                roles.add(textOf(role).trim().toUpperCase(Locale.ROOT));
            }
        } else if (roleValue != null) {
            for (String role : textOf(roleValue).split(",")) {
                roles.add(role.trim().toUpperCase(Locale.ROOT));
            }
        }
        String singleRole = textOf(resolveVariable(context, "role")).trim();
        if (!singleRole.isEmpty()) {
            roles.add(singleRole.toUpperCase(Locale.ROOT));
        }
        for (Object arg : args) {
            if (roles.contains(textOf(arg).trim().toUpperCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private static boolean contains(Object haystack, Object needle) {
        if (haystack == null) {
            return false;
        }
        if (haystack instanceof Collection<?>) {
            for (Object item : (Collection<?>) haystack) {
                if (equalsValue(item, needle)) {
                    return true;
                }
            }
            return false;
        }
        return textOf(haystack).contains(textOf(needle));
    }

    private static boolean in(Object needle, Object haystack) {
        if (haystack instanceof Collection<?>) {
            for (Object item : (Collection<?>) haystack) {
                if (equalsValue(item, needle)) {
                    return true;
                }
            }
            return false;
        }
        return textOf(haystack).contains(textOf(needle));
    }

    private static boolean equalsValue(Object left, Object right) {
        if (left == null || right == null) {
            return left == null && right == null;
        }
        BigDecimal a = toNumber(left);
        BigDecimal b = toNumber(right);
        if (a != null && b != null) {
            return a.compareTo(b) == 0;
        }
        if (left instanceof Boolean || right instanceof Boolean) {
            return truthy(left) == truthy(right);
        }
        return textOf(left).equals(textOf(right));
    }

    private static boolean compare(String operator, Object left, Object right, int position) {
        BigDecimal a = toNumber(left);
        BigDecimal b = toNumber(right);
        if (a == null || b == null) {
            throw new ExpressionException("比较运算要求数值，left=" + left + ", right=" + right, operator, position);
        }
        int cmp = a.compareTo(b);
        switch (operator) {
            case ">":
                return cmp > 0;
            case ">=":
                return cmp >= 0;
            case "<":
                return cmp < 0;
            case "<=":
                return cmp <= 0;
            default:
                throw new ExpressionException("不支持的比较符: " + operator, operator, position);
        }
    }

    // ==================== 词法 ====================

    private enum TokenType { NUMBER, STRING, IDENT, OP, LPAREN, RPAREN, LBRACKET, RBRACKET, COMMA, EOF }

    private static final class Token {
        private final TokenType type;
        private final String text;
        private final int position;

        private Token(TokenType type, String text, int position) {
            this.type = type;
            this.text = text;
            this.position = position;
        }
    }

    private static final class Tokenizer {
        private final String source;
        private int index;

        private Tokenizer(String source) {
            this.source = source;
        }

        private Token next() {
            while (index < source.length() && Character.isWhitespace(source.charAt(index))) {
                index++;
            }
            if (index >= source.length()) {
                return new Token(TokenType.EOF, "", index);
            }
            int start = index;
            char c = source.charAt(index);
            if (c == '(') {
                index++;
                return new Token(TokenType.LPAREN, "(", start);
            }
            if (c == ')') {
                index++;
                return new Token(TokenType.RPAREN, ")", start);
            }
            if (c == '[') {
                index++;
                return new Token(TokenType.LBRACKET, "[", start);
            }
            if (c == ']') {
                index++;
                return new Token(TokenType.RBRACKET, "]", start);
            }
            if (c == ',') {
                index++;
                return new Token(TokenType.COMMA, ",", start);
            }
            if (c == '\'' || c == '"') {
                char quote = c;
                index++;
                StringBuilder sb = new StringBuilder();
                while (index < source.length() && source.charAt(index) != quote) {
                    char ch = source.charAt(index++);
                    if (ch == '\\' && index < source.length()) {
                        sb.append(source.charAt(index++));
                    } else {
                        sb.append(ch);
                    }
                }
                if (index >= source.length()) {
                    throw new ExpressionException("字符串未闭合", source, start);
                }
                index++;
                return new Token(TokenType.STRING, sb.toString(), start);
            }
            if (Character.isDigit(c) || (c == '.' && index + 1 < source.length()
                    && Character.isDigit(source.charAt(index + 1)))) {
                StringBuilder sb = new StringBuilder();
                boolean dot = false;
                while (index < source.length()) {
                    char ch = source.charAt(index);
                    if (Character.isDigit(ch)) {
                        sb.append(ch);
                        index++;
                    } else if (ch == '.' && !dot) {
                        dot = true;
                        sb.append(ch);
                        index++;
                    } else {
                        break;
                    }
                }
                return new Token(TokenType.NUMBER, sb.toString(), start);
            }
            if (isIdentifierStart(c)) {
                StringBuilder sb = new StringBuilder();
                while (index < source.length() && isIdentifierPart(source.charAt(index))) {
                    sb.append(source.charAt(index));
                    index++;
                }
                return new Token(TokenType.IDENT, sb.toString(), start);
            }
            String[] twoChar = {"&&", "||", "==", "!=", ">=", "<="};
            for (String op : twoChar) {
                if (source.startsWith(op, index)) {
                    index += 2;
                    return new Token(TokenType.OP, op, start);
                }
            }
            if (c == '>' || c == '<' || c == '+' || c == '-' || c == '*' || c == '/' || c == '%' || c == '!') {
                index++;
                return new Token(TokenType.OP, String.valueOf(c), start);
            }
            throw new ExpressionException("非法字符: " + c, source, start);
        }

        private boolean isIdentifierStart(char c) {
            return Character.isLetter(c) || c == '_' || c == '$';
        }

        private boolean isIdentifierPart(char c) {
            return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '.';
        }
    }

    // ==================== 语法 ====================

    private static final class Parser {
        private final String source;
        private final Tokenizer tokenizer;
        private Token token;

        private Parser(String source) {
            this.source = source;
            this.tokenizer = new Tokenizer(source);
            this.token = tokenizer.next();
        }

        private Node parse() {
            Node node = parseOr();
            if (token.type != TokenType.EOF) {
                throw new ExpressionException("多余的字符: " + token.text, source, token.position);
            }
            return node;
        }

        private Node parseOr() {
            Node left = parseAnd();
            while (isOp("||")) {
                int pos = token.position;
                advance();
                left = new BinaryNode("||", left, parseAnd(), pos);
            }
            return left;
        }

        private Node parseAnd() {
            Node left = parseEquality();
            while (isOp("&&")) {
                int pos = token.position;
                advance();
                left = new BinaryNode("&&", left, parseEquality(), pos);
            }
            return left;
        }

        private Node parseEquality() {
            Node left = parseRelational();
            while (isOp("==") || isOp("!=") || isIdent("in")) {
                String op = token.text;
                int pos = token.position;
                advance();
                left = new BinaryNode(op, left, parseRelational(), pos);
            }
            return left;
        }

        private Node parseRelational() {
            Node left = parseAdditive();
            while (isOp(">") || isOp(">=") || isOp("<") || isOp("<=")) {
                String op = token.text;
                int pos = token.position;
                advance();
                left = new BinaryNode(op, left, parseAdditive(), pos);
            }
            return left;
        }

        private Node parseAdditive() {
            Node left = parseMultiplicative();
            while (isOp("+") || isOp("-")) {
                String op = token.text;
                int pos = token.position;
                advance();
                left = new BinaryNode(op, left, parseMultiplicative(), pos);
            }
            return left;
        }

        private Node parseMultiplicative() {
            Node left = parseUnary();
            while (isOp("*") || isOp("/") || isOp("%")) {
                String op = token.text;
                int pos = token.position;
                advance();
                left = new BinaryNode(op, left, parseUnary(), pos);
            }
            return left;
        }

        private Node parseUnary() {
            if (isOp("!") || isOp("-")) {
                String op = token.text;
                int pos = token.position;
                advance();
                return new UnaryNode(op, parseUnary(), pos);
            }
            return parsePrimary();
        }

        private Node parsePrimary() {
            if (token.type == TokenType.NUMBER) {
                String text = token.text;
                int pos = token.position;
                advance();
                return new LiteralNode(new BigDecimal(text));
            }
            if (token.type == TokenType.STRING) {
                String text = token.text;
                advance();
                return new LiteralNode(text);
            }
            if (token.type == TokenType.LPAREN) {
                advance();
                Node node = parseOr();
                expect(TokenType.RPAREN, ")");
                return node;
            }
            if (token.type == TokenType.LBRACKET) {
                int pos = token.position;
                advance();
                List<Node> elements = new ArrayList<>();
                if (token.type != TokenType.RBRACKET) {
                    elements.add(parseOr());
                    while (token.type == TokenType.COMMA) {
                        advance();
                        elements.add(parseOr());
                    }
                }
                expect(TokenType.RBRACKET, "]");
                return new ArrayNode(elements);
            }
            if (token.type == TokenType.IDENT) {
                String name = token.text;
                int pos = token.position;
                advance();
                if (token.type == TokenType.LPAREN) {
                    advance();
                    List<Node> args = new ArrayList<>();
                    if (token.type != TokenType.RPAREN) {
                        args.add(parseOr());
                        while (token.type == TokenType.COMMA) {
                            advance();
                            args.add(parseOr());
                        }
                    }
                    expect(TokenType.RPAREN, ")");
                    return new FunctionNode(name, args, pos);
                }
                String lower = name.toLowerCase(Locale.ROOT);
                if ("true".equals(lower)) {
                    return new LiteralNode(Boolean.TRUE);
                }
                if ("false".equals(lower)) {
                    return new LiteralNode(Boolean.FALSE);
                }
                if ("null".equals(lower)) {
                    return new LiteralNode(null);
                }
                return new VariableNode(name, pos);
            }
            throw new ExpressionException("意外的记号: " + token.text, source, token.position);
        }

        private void expect(TokenType type, String text) {
            if (token.type != type) {
                throw new ExpressionException("期望 " + text + "，实际 " + token.text, source, token.position);
            }
            advance();
        }

        private boolean isOp(String op) {
            return token.type == TokenType.OP && op.equals(token.text);
        }

        private boolean isIdent(String text) {
            return token.type == TokenType.IDENT && text.equals(token.text);
        }

        private void advance() {
            token = tokenizer.next();
        }
    }
}
