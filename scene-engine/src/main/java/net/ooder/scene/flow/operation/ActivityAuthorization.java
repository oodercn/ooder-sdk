package net.ooder.scene.flow.operation;

import com.alibaba.fastjson2.JSON;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.expression.FlowExpressionEvaluator;
import net.ooder.scene.flow.instance.ProcessInstance;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * HUMAN 节点权限解析（2026-11-08 流程权限窗口）。
 *
 * <p><b>背景</b>：设计器权限面板（{@code _renderRightFields}）写入 {@code activity.right.*}
 * （performer/canTakeBack/canInsteadSign/rightGroup 等），而 v1 运行时只看
 * {@code config.performerList}、{@code config.operations}，导致
 * “面板能配、引擎不认、用户看到的按钮/字段不随角色变化”。本类把两套键统一：
 * 优先读 {@code config.right} 嵌套对象，其次读 {@code config} 扁平键，最后兼容旧
 * {@code performerList}。</p>
 *
 * <p><b>消费范围（明确）</b>：
 * <ul>
 *   <li>办理人：{@code right.performer} / {@code right.performerExpression} /
 *       {@code config.performerExpression} / {@code config.performerList}；
 *       支持静态用户 ID、角色名与表达式（表达式返回用户 ID / 角色 / 列表）。</li>
 *   <li>操作：{@code right.canTakeBack} 控制 WITHDRAW；{@code right.delegatable}
 *       控制 DELEGATE_*；{@code right.operationExpression} 为 false 时隐藏
 *       SEND/APPROVE/RETURN/SPECIAL_SEND/DELEGATE/WITHDRAW（保留 TERMINATE 兜底）。</li>
 *   <li>字段：{@code right.fieldPerm} / {@code config.fieldPerm} 原样透出，供展示端合并。</li>
 * </ul>
 *
 * <p>未声明的权限一律视为“不限制”（向后兼容历史定义）；声明了但表达式非法时
 * {@link FlowExpressionEvaluator} 会抛错，绝不静默放行。</p>
 */
public final class ActivityAuthorization {

    private ActivityAuthorization() {
    }

    /** 单节点权限快照。 */
    public static final class Snapshot {
        /** 是否声明过任何办理人约束（未声明=不限制，但虚拟待办不应凭空生成）。 */
        private final boolean declared;
        private final boolean performerAllowed;
        private final boolean canTakeBack;
        private final boolean canDelegate;
        private final boolean conditionAllowed;
        private final boolean canInsteadSign;
        private final String rightGroup;
        private final Map<String, Object> fieldPerm;
        private final Set<String> performerIds;
        private final Set<String> performerRoles;
        /** ★ 2026-11-09：角色授权模型三类人员（办理人复用 performerIds/performerRoles） */
        private final Set<String> readerIds;
        private final Set<String> readerRoles;
        private final Set<String> insteadSignIds;
        private final Set<String> insteadSignRoles;
        private final Map<String, Object> authorization;

        private Snapshot(boolean performerAllowed, boolean canTakeBack, boolean canDelegate,
                         boolean conditionAllowed, boolean canInsteadSign, String rightGroup,
                         Map<String, Object> fieldPerm,
                         Set<String> performerIds, Set<String> performerRoles, boolean declared) {
            this(performerAllowed, canTakeBack, canDelegate, conditionAllowed, canInsteadSign,
                    rightGroup, fieldPerm, performerIds, performerRoles, declared,
                    Set.of(), Set.of(), Set.of(), Set.of(), Map.of());
        }

        private Snapshot(boolean performerAllowed, boolean canTakeBack, boolean canDelegate,
                         boolean conditionAllowed, boolean canInsteadSign, String rightGroup,
                         Map<String, Object> fieldPerm,
                         Set<String> performerIds, Set<String> performerRoles, boolean declared,
                         Set<String> readerIds, Set<String> readerRoles,
                         Set<String> insteadSignIds, Set<String> insteadSignRoles,
                         Map<String, Object> authorization) {
            this.performerAllowed = performerAllowed;
            this.declared = declared;
            this.canTakeBack = canTakeBack;
            this.canDelegate = canDelegate;
            this.conditionAllowed = conditionAllowed;
            this.canInsteadSign = canInsteadSign;
            this.rightGroup = rightGroup;
            this.fieldPerm = fieldPerm;
            this.performerIds = performerIds;
            this.performerRoles = performerRoles;
            this.readerIds = readerIds;
            this.readerRoles = readerRoles;
            this.insteadSignIds = insteadSignIds;
            this.insteadSignRoles = insteadSignRoles;
            this.authorization = authorization;
        }

        public boolean isPerformerAllowed() {
            return performerAllowed;
        }

        /** 是否声明过任何办理人约束。 */
        public boolean isDeclared() {
            return declared;
        }

        public boolean isCanTakeBack() {
            return canTakeBack;
        }

        public boolean isCanDelegate() {
            return canDelegate;
        }

        public boolean isConditionAllowed() {
            return conditionAllowed;
        }

        public boolean isCanInsteadSign() {
            return canInsteadSign;
        }

        public String getRightGroup() {
            return rightGroup;
        }

        public Map<String, Object> getFieldPerm() {
            return fieldPerm;
        }

        public Set<String> getPerformerIds() {
            return performerIds;
        }

        public Set<String> getPerformerRoles() {
            return performerRoles;
        }

        public Set<String> getReaderIds() {
            return readerIds;
        }

        public Set<String> getReaderRoles() {
            return readerRoles;
        }

        public Set<String> getInsteadSignIds() {
            return insteadSignIds;
        }

        public Set<String> getInsteadSignRoles() {
            return insteadSignRoles;
        }

        /** 角色授权模型原文（模板 + 动态参数 + 三类人员 + 已解析人员）。 */
        public Map<String, Object> getAuthorization() {
            return authorization;
        }

        /** 该用户是否为阅办人（只读可见），显式传入登录态角色。 */
        public boolean isReaderAllowed(String userId, Collection<String> roles) {
            return allowedBy(readerIds, readerRoles, userId, roles);
        }

        /** 该用户是否为代签人。 */
        public boolean isInsteadSignAllowed(String userId, Collection<String> roles) {
            return allowedBy(insteadSignIds, insteadSignRoles, userId, roles);
        }

        private static boolean allowedBy(Set<String> ids, Set<String> roleTokens,
                                         String userId, Collection<String> roles) {
            if (ids.isEmpty() && roleTokens.isEmpty()) {
                return false;
            }
            if (userId != null && ids.stream().anyMatch(id -> sameUser(id, userId))) {
                return true;
            }
            if (roles == null || roles.isEmpty()) {
                return false;
            }
            Set<String> current = new LinkedHashSet<>();
            for (String role : roles) {
                if (role != null && !role.trim().isEmpty()) {
                    current.add(role.trim().toUpperCase(Locale.ROOT));
                }
            }
            for (String role : roleTokens) {
                if (current.contains(role.toUpperCase(Locale.ROOT))) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * 解析节点权限。★ 2026-11-09 闭环接线：执行侧优先取请求线程写入的「动作人」，
     * 不再无条件用实例发起人（{@code instance.getUserId()}）代替当前操作人。
     */
    public static Snapshot resolve(ActivityDefinition definition, ProcessInstance instance) {
        Map<String, Object> context = instance == null ? Map.of() : instance.getContext();
        String userId = actingUserId(instance, context);
        return resolve(definition, userId, context);
    }

    /** 动作人上下文键（由 HumanOperationTool / 待办控制器在执行前写入）。 */
    public static String actingUserId(ProcessInstance instance, Map<String, Object> context) {
        if (context != null) {
            for (String key : new String[]{"_actingUserId", "actingUserId", "_currentUserId", "operatorId"}) {
                Object value = context.get(key);
                if (value != null && !String.valueOf(value).trim().isEmpty()) {
                    return String.valueOf(value).trim();
                }
            }
        }
        return instance == null ? null : instance.getUserId();
    }

    /**
     * 解析节点权限（显式传入用户/上下文，便于待办查询与单测）。
     */
    public static Snapshot resolve(ActivityDefinition definition, String userId, Map<String, Object> context) {
        return resolve(definition, userId, context, null);
    }

    /**
     * ★ 2026-11-09（闭环接线 · 单一判定器）：把三种定义形状收敛到同一处——
     * 设计器 {@code config.right.*} / OneCode 原版活动 {@code right.*} /
     * 历史 {@code config.performerList}（Map 条目）；调用方可显式传入当前用户角色。
     */
    public static Snapshot resolve(ActivityDefinition definition, String userId, Map<String, Object> context,
                                   Collection<String> explicitRoles) {
        Map<String, Object> config = definition == null ? null : definition.getConfig();
        Map<String, Object> effectiveContext = context == null ? Map.of() : context;
        if (config == null) {
            return new Snapshot(true, true, true, true, false, null, Map.of(), Set.of(), Set.of(), false);
        }
        Map<String, Object> right = asMap(config.get("right"));
        if (right == null) {
            right = config;
        }

        Set<String> ids = new LinkedHashSet<>();
        Set<String> roles = new LinkedHashSet<>();
        List<String> performerExpressions = new ArrayList<>();
        collectPerformer(ids, roles, performerExpressions, right.get("performer"));
        collectPerformer(ids, roles, performerExpressions, right.get("performerIds"));
        collectPerformer(ids, roles, performerExpressions, right.get("candidateUsers"));
        collectPerformer(ids, roles, performerExpressions, right.get("assignee"));
        collectPerformer(ids, roles, performerExpressions, right.get("owner"));
        collectRoleValues(roles, right.get("candidateRoles"));
        collectRoleValues(roles, right.get("candidateGroups"));
        collectPerformer(ids, roles, performerExpressions, config.get("performerList"));
        collectPerformer(ids, roles, performerExpressions, config.get("performers"));
        collectRoleValues(roles, config.get("candidateRoles"));
        collectRoleValues(roles, config.get("candidateGroups"));

        // ★ 2026-11-09（角色授权模型）：消费 config.right.authorization 的三类人员，
        //   以及工具同时写出的扁平兼容键 reader / insteadSign。解析出的真实人员 ID
        //   随模型落盘，运行时无需再访问 org-server 即可判定。
        Set<String> readerIds = new LinkedHashSet<>();
        Set<String> readerRoles = new LinkedHashSet<>();
        Set<String> insteadSignIds = new LinkedHashSet<>();
        Set<String> insteadSignRoles = new LinkedHashSet<>();
        Map<String, Object> authorization = asMap(firstNonEmptyObj(
                right.get("authorization"), config.get("authorization")));
        if (authorization == null) {
            authorization = Map.of();
        }
        Map<String, Object> authCategories = asMap(authorization.get("categories"));
        if (authCategories != null) {
            collectPersonnelCategory(authCategories.get("performer"), ids, roles, performerExpressions);
            collectPersonnelCategory(authCategories.get("reader"), readerIds, readerRoles, null);
            collectPersonnelCategory(authCategories.get("insteadSign"), insteadSignIds, insteadSignRoles, null);
        }
        collectPersonnelValue(right.get("reader"), readerIds, readerRoles);
        collectPersonnelValue(right.get("insteadSign"), insteadSignIds, insteadSignRoles);

        String expression = firstNonEmpty(
                right.get("performerExpression"),
                config.get("performerExpression"),
                isExpression(right.get("performer")) ? right.get("performer") : null,
                isExpression(config.get("performer")) ? config.get("performer") : null);
        if (expression != null && !performerExpressions.contains(expression)) {
            performerExpressions.add(expression);
        }

        Set<String> currentRoles = currentRoles(effectiveContext, explicitRoles);
        boolean personnelDeclared = !readerIds.isEmpty() || !readerRoles.isEmpty()
                || !insteadSignIds.isEmpty() || !insteadSignRoles.isEmpty();
        boolean declared = !performerExpressions.isEmpty() || !ids.isEmpty() || !roles.isEmpty()
                || personnelDeclared;
        boolean performerAllowed = !declared;
        if (declared) {
            if (userId != null && ids.stream().anyMatch(id -> sameUser(id, userId))) {
                performerAllowed = true;
            }
            // 存量定义的 assignee / performerList 里也会直接写角色码或组织 ID
            // （虚拟待办旧实现按角色匹配），统一在此兼容，避免接线后待办消失。
            if (!performerAllowed && ids.stream()
                    .anyMatch(id -> currentRoles.contains(id.toUpperCase(Locale.ROOT)))) {
                performerAllowed = true;
            }
            if (!roles.isEmpty()) {
                for (String role : roles) {
                    if (currentRoles.contains(role.toUpperCase(Locale.ROOT))) {
                        performerAllowed = true;
                        break;
                    }
                }
            }
            // ★ 2026-11-09：静态名单与表达式是「或」关系；此前最后一个表达式会覆盖静态命中。
            for (String expr : performerExpressions) {
                Map<String, Object> ctx = new LinkedHashMap<>(effectiveContext);
                ctx.putIfAbsent("userId", userId);
                ctx.putIfAbsent("_userId", userId);
                ctx.putIfAbsent("roles", new ArrayList<>(currentRoles));
                if (matchesPerformer(FlowExpressionEvaluator.evaluate(expr, ctx), userId, currentRoles)) {
                    performerAllowed = true;
                    break;
                }
            }
        }

        boolean canTakeBack = asBoolean(right.get("canTakeBack"), true);
        boolean canDelegate = asBoolean(firstNonEmptyObj(right.get("delegatable"), right.get("canDelegate"),
                config.get("delegatable"), config.get("canDelegate")), true);

        // ★ OneCode 原版 filterRules 由设计期投影桥接为 operationExpression；
        //   未经 save-with-sync 投影的存量定义在此直接消费，避免"配了不生效"。
        String condition = firstNonEmpty(
                right.get("operationExpression"),
                right.get("filterRules"),
                right.get("conditionExpression"),
                config.get("operationExpression"),
                config.get("filterRules"),
                config.get("conditionExpression"));
        boolean conditionAllowed = true;
        if (condition != null) {
            Map<String, Object> ctx = new LinkedHashMap<>(effectiveContext);
            ctx.putIfAbsent("userId", userId);
            ctx.putIfAbsent("roles", new ArrayList<>(currentRoles));
            conditionAllowed = FlowExpressionEvaluator.evaluateBoolean(condition, ctx);
        }

        Map<String, Object> fieldPerm = asMap(firstNonEmptyObj(right.get("fieldPerm"), config.get("fieldPerm"),
                right.get("fieldPermission"), config.get("fieldPermission")));
        if (fieldPerm == null) {
            fieldPerm = Map.of();
        }
        boolean canInsteadSign = asBoolean(right.get("canInsteadSign"), false)
                || !insteadSignIds.isEmpty() || !insteadSignRoles.isEmpty();
        String rightGroup = firstNonEmpty(right.get("rightGroup"), config.get("rightGroup"));

        return new Snapshot(performerAllowed, canTakeBack, canDelegate, conditionAllowed,
                canInsteadSign, rightGroup, fieldPerm, ids, roles, declared,
                readerIds, readerRoles, insteadSignIds, insteadSignRoles, authorization);
    }

    /** 授权模型单个类别：tokens（role:/group:/人员） + personIds（设计期已解析的真实人员）。 */
    private static void collectPersonnelCategory(Object raw, Set<String> ids, Set<String> roles,
                                                 List<String> expressions) {
        if (!(raw instanceof Map<?, ?>)) {
            return;
        }
        Map<?, ?> category = (Map<?, ?>) raw;
        Object tokens = category.get("tokens");
        if (tokens != null) {
            if (expressions != null) {
                collectPerformer(ids, roles, expressions, tokens);
            } else {
                collectPersonnelValue(tokens, ids, roles);
            }
        }
        Object personIds = category.get("personIds");
        if (personIds != null) {
            collectPersonnelValue(personIds, ids, roles);
        }
    }

    private static void collectPersonnelValue(Object value, Set<String> ids, Set<String> roles) {
        if (value == null) {
            return;
        }
        collectPerformer(ids, roles, new ArrayList<>(), value);
    }

    /**
     * 操作是否被权限表达式/权限开关允许。
     *
     * @param op 操作编码（与 {@code HumanOperation.code} 一致）
     */
    public static boolean isOperationAllowed(Snapshot snapshot, String op) {
        if (snapshot == null || op == null) {
            return true;
        }
        if (!snapshot.isPerformerAllowed()) {
            return "TERMINATE".equals(op);
        }
        if (!snapshot.isConditionAllowed()) {
            switch (op) {
                case "SEND":
                case "APPROVE":
                case "RETURN":
                case "SPECIAL_SEND":
                case "WITHDRAW":
                case "DELEGATE_H2A":
                case "DELEGATE_H2H":
                case "DELEGATE_H2T":
                case "ROUTE_TO":
                    return false;
                default:
                    return true;
            }
        }
        if ("WITHDRAW".equals(op) && !snapshot.isCanTakeBack()) {
            return false;
        }
        if ((op.startsWith("DELEGATE_") || "DELEGATE_H2A".equals(op)
                || "DELEGATE_H2H".equals(op) || "DELEGATE_H2T".equals(op))
                && !snapshot.isCanDelegate()) {
            return false;
        }
        return true;
    }

    /** 拒绝原因（前端/日志统一话术）。 */
    public static String denyReason(Snapshot snapshot, String op) {
        if (snapshot == null) {
            return null;
        }
        if (!snapshot.isPerformerAllowed()) {
            return "当前用户不在节点办理人范围";
        }
        if (!snapshot.isConditionAllowed()) {
            return "节点权限表达式未通过（right.operationExpression）";
        }
        if ("WITHDRAW".equals(op) && !snapshot.isCanTakeBack()) {
            return "节点未开启可收回（right.canTakeBack=false）";
        }
        if ((op.startsWith("DELEGATE_") || "DELEGATE_H2A".equals(op)
                || "DELEGATE_H2H".equals(op) || "DELEGATE_H2T".equals(op))
                && !snapshot.isCanDelegate()) {
            return "节点未开启可委托（right.delegatable=false）";
        }
        return null;
    }

    // ===== 工具方法 =====

    /**
     * ★ 2026-11-09：兼容三种办理人写法 —— 纯字符串 / 逗号串 / performerList 的 Map 条目。
     * Map 条目里 AGENT/LLM/SKILL/TOOL 类型不生成人工待办，EXPRESSION 类型进表达式列表。
     */
    private static void collectPerformer(Set<String> ids, Set<String> roles,
                                         List<String> expressions, Object value) {
        if (value == null) {
            return;
        }
        if (value instanceof Collection<?>) {
            for (Object item : (Collection<?>) value) {
                collectPerformer(ids, roles, expressions, item);
            }
            return;
        }
        if (value instanceof Map<?, ?>) {
            Map<?, ?> entry = (Map<?, ?>) value;
            Object typeObj = entry.get("performerType");
            String type = typeObj == null ? "" : String.valueOf(typeObj).trim();
            Object expr = entry.get("expression") != null
                    ? entry.get("expression") : entry.get("performerExpression");
            if ("EXPRESSION".equalsIgnoreCase(type) || (expr != null && isExpression(expr))) {
                Object raw = expr != null ? expr : entry.get("performerId");
                String text = raw == null ? "" : String.valueOf(raw).trim();
                if (!text.isEmpty() && !expressions.contains(text)) {
                    expressions.add(text);
                }
                return;
            }
            if ("AGENT".equalsIgnoreCase(type) || "LLM_AGENT".equalsIgnoreCase(type)
                    || "LLM".equalsIgnoreCase(type) || "SKILL".equalsIgnoreCase(type)
                    || "TOOL".equalsIgnoreCase(type)) {
                return;
            }
            Object rawId = null;
            for (String key : new String[]{"assigneeId", "performerId", "userId", "id", "name"}) {
                if (entry.get(key) != null) {
                    rawId = entry.get(key);
                    break;
                }
            }
            if (rawId == null) {
                return;
            }
            String id = String.valueOf(rawId).trim();
            if (id.isEmpty()) {
                return;
            }
            String lower = id.toLowerCase(Locale.ROOT);
            if ("ROLE".equalsIgnoreCase(type) || "GROUP".equalsIgnoreCase(type)
                    || lower.startsWith("role:") || lower.startsWith("group:")) {
                collectToken(ids, roles, id);
            } else {
                ids.add(id);
            }
            return;
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return;
        }
        if (isExpression(text)) {
            if (!expressions.contains(text)) {
                expressions.add(text);
            }
            return;
        }
        for (String part : text.split(",")) {
            collectToken(ids, roles, part.trim());
        }
    }

    private static void collectToken(Set<String> ids, Set<String> roles, String token) {
        if (token == null || token.isEmpty()) {
            return;
        }
        String lower = token.toLowerCase(Locale.ROOT);
        if (lower.startsWith("role:") || lower.startsWith("group:")) {
            roles.add(token.substring(token.indexOf(':') + 1).trim().toUpperCase(Locale.ROOT));
        } else {
            ids.add(token);
        }
    }

    /** OneCode 候选角色/候选组是裸角色名，不能当 userId 收集。 */
    private static void collectRoleValues(Set<String> roles, Object value) {
        if (value == null) {
            return;
        }
        if (value instanceof Collection<?>) {
            for (Object item : (Collection<?>) value) {
                collectRoleValues(roles, item);
            }
            return;
        }
        for (String part : String.valueOf(value).split(",")) {
            String token = part.trim();
            if (!token.isEmpty()) {
                roles.add(token.toUpperCase(Locale.ROOT));
            }
        }
    }

    private static boolean matchesPerformer(Object value, String userId, Set<String> currentRoles) {
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        if (value instanceof Collection<?>) {
            for (Object item : (Collection<?>) value) {
                if (matchesPerformer(item, userId, currentRoles)) {
                    return true;
                }
            }
            return false;
        }
        if (value instanceof Map<?, ?>) {
            Map<?, ?> entry = (Map<?, ?>) value;
            for (String key : new String[]{"assigneeId", "performerId", "userId", "id", "name"}) {
                Object candidate = entry.get(key);
                if (candidate != null && matchesPerformer(candidate, userId, currentRoles)) {
                    return true;
                }
            }
            return false;
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return false;
        }
        if ("true".equalsIgnoreCase(text)) {
            return true;
        }
        for (String part : text.split(",")) {
            String token = part.trim();
            if (token.isEmpty()) {
                continue;
            }
            if (sameUser(token, userId)) {
                return true;
            }
            String lower = token.toLowerCase(Locale.ROOT);
            if (lower.startsWith("role:") || lower.startsWith("group:")) {
                token = token.substring(token.indexOf(':') + 1).trim();
            }
            if (currentRoles.contains(token.toUpperCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /** 与虚拟待办历史口径一致：账号里的 - _ . 视为同一人。 */
    private static boolean sameUser(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return a.equals(b) || normUser(a).equals(normUser(b));
    }

    private static String normUser(String value) {
        return value == null ? "" : value.replace("-", "").replace("_", "")
                .replace(".", "").toLowerCase(Locale.ROOT);
    }

    private static Set<String> currentRoles(Map<String, Object> context) {
        return currentRoles(context, null);
    }

    /** 角色来源：调用方显式传入（登录态） ∪ 实例上下文（引擎态）。 */
    private static Set<String> currentRoles(Map<String, Object> context, Collection<String> explicitRoles) {
        Set<String> roles = new LinkedHashSet<>();
        if (explicitRoles != null) {
            for (String role : explicitRoles) {
                if (role != null && !role.trim().isEmpty()) {
                    roles.add(role.trim().toUpperCase(Locale.ROOT));
                }
            }
        }
        if (context == null) {
            return roles;
        }
        for (String key : new String[]{"roles", "_roles", "userRoles", "role", "orgIds"}) {
            Object value = context.get(key);
            if (value == null) {
                continue;
            }
            if (value instanceof Collection<?>) {
                for (Object item : (Collection<?>) value) {
                    if (item != null) {
                        roles.add(String.valueOf(item).trim().toUpperCase(Locale.ROOT));
                    }
                }
            } else {
                for (String part : String.valueOf(value).split(",")) {
                    if (!part.trim().isEmpty()) {
                        roles.add(part.trim().toUpperCase(Locale.ROOT));
                    }
                }
            }
        }
        return roles;
    }

    static boolean isExpression(Object value) {
        if (value == null) {
            return false;
        }
        String text = String.valueOf(value).trim();
        return FlowExpressionEvaluator.looksLikeExpression(text);
    }

    private static boolean asBoolean(Object value, boolean defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty() || "null".equalsIgnoreCase(text)) {
            return defaultValue;
        }
        return "true".equalsIgnoreCase(text) || "1".equals(text) || "yes".equalsIgnoreCase(text)
                || "on".equalsIgnoreCase(text);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        if (value instanceof Map<?, ?>) {
            return (Map<String, Object>) value;
        }
        // ★ 2026-11-08（流程权限窗口）：设计器 fieldPerm 是 textarea（JSON 字符串）。
        //   旧实现直接把字符串当"未声明"丢弃 => 配了字段权限但运行时不生效。
        //   这里显式解析；JSON 写错必须抛错，不能静默降级为"不限制"。
        if (value instanceof CharSequence) {
            String text = value.toString().trim();
            if (text.startsWith("{")) {
                try {
                    return (Map<String, Object>) JSON.parseObject(text);
                } catch (Exception e) {
                    throw new IllegalArgumentException("字段权限 JSON 解析失败: " + e.getMessage(), e);
                }
            }
        }
        return null;
    }

    private static Object firstNonEmptyObj(Object... values) {
        for (Object value : values) {
            if (value != null && !String.valueOf(value).trim().isEmpty()) {
                return value;
            }
        }
        return null;
    }

    private static String firstNonEmpty(Object... values) {
        for (Object value : values) {
            if (value != null) {
                String text = String.valueOf(value).trim();
                if (!text.isEmpty() && !"null".equalsIgnoreCase(text)) {
                    return text;
                }
            }
        }
        return null;
    }
}
