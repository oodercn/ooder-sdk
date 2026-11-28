package net.ooder.scene.flow.internal;

import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ActivityExtensionConfig;
import net.ooder.scene.flow.definition.Transition;
import net.ooder.scene.flow.expression.FlowExpressionEvaluator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 条件求值器 — 阶段2重构(2026-07-25) 从 {@code SkillFlowEngine} 抽取。
 *
 * <p>承担所有 Transition 路由条件的求值逻辑，包括：</p>
 * <ul>
 *   <li>简单条件匹配（context key 精确匹配 / _branch / _route / user_confirm）</li>
 *   <li>MVEL-like 表达式求值（支持 ==/!= 操作符与 && / || 逻辑组合）</li>
 *   <li>CRUD 附件模板编排模式的组件类型分流路由</li>
 * </ul>
 *
 * <p><b>架构原则</b>：本地运算优先。条件计算在本地完成，响应更快，可读取本地上下文数据；
 * 远程服务端不持有本地运行时 context（如 _branch、mode、_route），无法正确计算条件。</p>
 *
 * <p>抽取动机：6 个方法形成内聚的条件求值职责切片，与流程执行主循环解耦后可独立单测，
 * 并显著降低 SkillFlowEngine 的方法数与行数。</p>
 *
 * @author ooder
 * @since 2.3
 * @see SkillFlowEngine#routeToNext(ProcessInstance, String) 路由推进主循环调用本类
 */
@Component
public class ConditionEvaluator {

    private static final Logger log = LoggerFactory.getLogger(ConditionEvaluator.class);

    /**
     * 评估 Transition 条件 - 本地运算（对齐CtBPMCacheManager.getNextRoutes设计）。
     *
     * <p>架构原则：本地运算优先。条件计算在本地完成，响应更快，可读取本地上下文数据。</p>
     *
     * <p>支持的条件形式：</p>
     * <ul>
     *   <li>无条件（null/空）→ 总是匹配</li>
     *   <li>MVEL-like 表达式（含 == 或 !=）→ 走 {@link #evaluateMvelCondition}</li>
     *   <li>简单条件：精确匹配 context key / _branch / _route / user_confirm 字段</li>
     * </ul>
     *
     * @param edge    待评估的转移边
     * @param context 运行时上下文
     * @return 是否匹配该路由
     */
    /**
     * ★ E 批（2026-11-06）：路由匹配结果 — 携带"命中字段 / 命中值"。
     *
     * <p>未命中统一返回 {@link #NO_MATCH}（field/value 均为 null），供 RoutingService
     * 在多条出边同时命中时打 WARN 取证，不影响原有"按优先级取首个"的语义。</p>
     */
    public static final class MatchResult {
        private static final MatchResult NO_MATCH = new MatchResult(false, null, null);
        private final boolean matched;
        private final String field;
        private final Object value;

        private MatchResult(boolean matched, String field, Object value) {
            this.matched = matched;
            this.field = field;
            this.value = value;
        }

        public static MatchResult of(String field, Object value) {
            return new MatchResult(true, field, value);
        }

        public boolean isMatched() { return matched; }

        public String getField() { return field; }

        public Object getValue() { return value; }

        @Override
        public String toString() {
            return "field=" + field + ", value=" + value;
        }
    }

    /**
     * ★ E 批：人类决策规范动作码（fail-closed 白名单）。
     * 不在该集合内的 action code 一律不参与决策比对，避免"比对字段变多 ⇒ 条件被改松"。
     */
    private static final java.util.Set<String> DECISION_TOKENS =
            java.util.Set.of("APPROVED", "REJECTED", "CONFIRMED", "PARTIAL", "TIMEOUT");

    /** 决策字段读取顺序（同一节点只应有一个决策字段生效）。 */
    private static final String[] DECISION_FIELDS =
            {"user_confirm", "approvalResult", "approvalAction", "userAction", "confirmResult"};

    public boolean evaluate(Transition edge, Map<String, Object> context) {
        return evaluateDetailed(edge, context).isMatched();
    }

    /**
     * ★ E 批：带命中详情的条件评估 — 判定逻辑与原 {@code evaluate} 完全一致，
     * 仅额外返回命中字段/命中值，供 RoutingService 做多边命中 WARN。
     */
    public MatchResult evaluateDetailed(Transition edge, Map<String, Object> context) {
        // ★ 2026-09-08 修复(泛活动属性消费): 条件类型驱动路由 —
        //   此前 Transition.conditionType / isDefault 面板配置从不生效（evaluate 只读 condition）。
        //   ALWAYS → 无条件总是通过；DEFAULT/isDefault → 兜底分支，不参与常规匹配，
        //   由 RoutingService 在所有条件分支不匹配时选用（见 tryDefaultRoute）。
        if (edge.isDefault() || "DEFAULT".equalsIgnoreCase(edge.getConditionType())) {
            return MatchResult.NO_MATCH;
        }
        if ("ALWAYS".equalsIgnoreCase(edge.getConditionType())) {
            return MatchResult.of("conditionType", "ALWAYS");
        }
        String condition = edge.getCondition();
        if (condition == null || condition.trim().isEmpty()) {
            return MatchResult.of("condition", "<empty>"); // 无条件→总是匹配
        }

        // ★ 2026-11-08（流程权限窗口）：表达式统一走 FlowExpressionEvaluator。
        //   此前只认 ==/!=/数值比较，不支持 ${...} 占位符、函数与嵌套变量；
        //   现在与设计器表达式编辑器共用同一套语法，语法错误直接抛出（不静默 fail-open）。
        if (FlowExpressionEvaluator.looksLikeExpression(condition)) {
            return FlowExpressionEvaluator.evaluateBoolean(condition, context)
                    ? MatchResult.of("expression", condition) : MatchResult.NO_MATCH;
        }

        // 1. 精确匹配上下文key（存在但非 true ⇒ fail-closed，不再继续放宽）
        Object value = context.get(condition);
        if (value != null) {
            if (Boolean.TRUE.equals(value) || "true".equals(value.toString())) {
                return MatchResult.of(condition, value);
            }
            return MatchResult.NO_MATCH;
        }

        // ★ E 批：人类决策值统一比对。
        //   取代 2026-07-23 只认 user_confirm 的 CONFIRM 专用分支：
        //   HUMAN 恢复时写 approvalResult/approvalAction（CONFIRM 写 user_confirm），
        //   而定义出边条件是 APPROVED/REJECTED/confirmed… ⇒ 必须在此桥接，否则 no route matched。
        MatchResult decision = matchDecision(condition, context);
        if (decision.isMatched()) {
            return decision;
        }

        // 2. 检查上下文中的 _branch 或 _route 值
        Object branch = context.get("_branch");
        if (branch != null && condition.equals(branch.toString())) {
            return MatchResult.of("_branch", branch);
        }

        Object route = context.get("_route");
        if (route != null && condition.equals(route.toString())) {
            return MatchResult.of("_route", route);
        }

        // 3. 检查上下文中是否有 key=condition 且值为true
        for (Map.Entry<String, Object> entry : context.entrySet()) {
            if (condition.equals(entry.getKey()) && Boolean.TRUE.equals(entry.getValue())) {
                return MatchResult.of(entry.getKey(), entry.getValue());
            }
        }

        return MatchResult.NO_MATCH;
    }

    /**
     * ★ E 批：人类决策值统一比对（fail-closed）。
     *
     * <ul>
     *   <li>condition 不在 {@link #DECISION_TOKENS} 内（未知动作码）⇒ 不匹配；</li>
     *   <li>决策字段缺失 / null / 空串 ⇒ 不匹配；</li>
     *   <li>值比对忽略大小写：Approved / APPROVED / approved 等价。</li>
     * </ul>
     */
    private MatchResult matchDecision(String condition, Map<String, Object> context) {
        String token = condition.trim().toUpperCase(java.util.Locale.ROOT);
        if (!DECISION_TOKENS.contains(token)) {
            return MatchResult.NO_MATCH;
        }
        for (String field : DECISION_FIELDS) {
            Object raw = context.get(field);
            if (raw == null) {
                continue;
            }
            String actual = raw.toString().trim();
            if (actual.isEmpty()) {
                continue;
            }
            if (token.equals(actual.toUpperCase(java.util.Locale.ROOT))) {
                return MatchResult.of(field, raw);
            }
        }
        return MatchResult.NO_MATCH;
    }

    /**
     * ★ T04: 带源活动定义的条件评估 — 支持 CRUD_ATTACHMENT_TEMPLATE 编排模式路由。
     *
     * <p>当源活动携带附件组件类型元数据(_attachmentComponentType)或条件表达式中
     * 显式引用该字段时，优先走 CRUD 组件分流路由；否则回退到通用条件评估。</p>
     *
     * @param edge        待评估的转移边
     * @param sourceActDef 源活动定义(用于读取 ActivityExtensionConfig)
     * @param context     运行时上下文
     * @return 是否匹配该路由
     */
    public boolean evaluate(Transition edge, ActivityDefinition sourceActDef,
                            Map<String, Object> context) {
        return evaluateDetailed(edge, sourceActDef, context).isMatched();
    }

    /**
     * ★ E 批：带命中详情的条件评估（含源活动定义的 CRUD 分流）。
     */
    public MatchResult evaluateDetailed(Transition edge, ActivityDefinition sourceActDef,
                                        Map<String, Object> context) {
        // 判断是否为 CRUD 附件模板编排场景
        boolean isCrudRoute = false;
        if (sourceActDef != null && sourceActDef.getConfig() != null) {
            ActivityExtensionConfig extConfig = ActivityExtensionConfig.fromConfig(sourceActDef.getConfig());
            String componentType = extConfig.getAttachmentSuggestedComponentType();
            if (componentType != null && !componentType.isEmpty()) {
                isCrudRoute = true;
            }
        }
        // 条件表达式中显式引用 _attachmentComponentType 也视为 CRUD 路由
        String condition = edge.getCondition();
        if (condition != null && condition.contains("_attachmentComponentType")) {
            isCrudRoute = true;
        }

        if (isCrudRoute) {
            return evaluateCrudRouteCondition(edge, sourceActDef, context)
                    ? MatchResult.of("_attachmentComponentType", condition)
                    : MatchResult.NO_MATCH;
        }
        return evaluateDetailed(edge, context);
    }

    /**
     * ★ T04/T06: CRUD_ATTACHMENT_TEMPLATE 模式路由条件评估 — 组件类型分流路由。
     *
     * <p>由 _attachmentComponentType 驱动 Grid/Form 分流，路由规则：</p>
     * <ul>
     *   <li>_attachmentComponentType == "TREEGRID" → c1_grid_design 分支</li>
     *   <li>_attachmentComponentType == "FORM"     → c1_form_design 分支</li>
     *   <li>默认(未识别)                           → c1_form_design 分支</li>
     * </ul>
     *
     * <p>组件类型来源优先级：ActivityExtensionConfig.attachmentSuggestedComponentType
     * &gt; 上下文 _attachmentComponentType &gt; 默认 "FORM"</p>
     *
     * @param edge         待评估的转移边
     * @param sourceActDef 源活动定义(用于读取附件组件类型)
     * @param context      运行时上下文
     * @return 是否匹配该路由
     */
    private boolean evaluateCrudRouteCondition(Transition edge, ActivityDefinition sourceActDef,
                                                Map<String, Object> context) {
        // 1. 从 ActivityExtensionConfig 读取附件建议的组件类型
        String componentType = null;
        if (sourceActDef != null && sourceActDef.getConfig() != null) {
            ActivityExtensionConfig extConfig = ActivityExtensionConfig.fromConfig(sourceActDef.getConfig());
            componentType = extConfig.getAttachmentSuggestedComponentType();
        }
        // 2. 回退：从运行时上下文读取
        if (componentType == null || componentType.isEmpty()) {
            Object ctxVal = context.get("_attachmentComponentType");
            if (ctxVal != null) {
                componentType = ctxVal.toString();
            }
        }
        // 3. 默认走 form_design 分支
        if (componentType == null || componentType.isEmpty()) {
            componentType = "FORM";
        }

        String targetId = edge.getTargetId() == null ? "" : edge.getTargetId();
        boolean targetIsGrid = targetId.contains("grid_design");
        boolean targetIsForm = targetId.contains("form_design");

        log.debug("[ConditionEvaluator] CRUD route evaluate: componentType={}, target={}, condition={}",
            componentType, targetId, edge.getCondition());

        // 路由规则：TREEGRID → grid_design, FORM/默认 → form_design
        if ("TREEGRID".equalsIgnoreCase(componentType)) {
            return targetIsGrid;
        } else {
            // FORM 或未识别 → form_design
            return targetIsForm;
        }
    }
}
