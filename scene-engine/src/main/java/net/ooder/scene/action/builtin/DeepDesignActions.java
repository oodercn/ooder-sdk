package net.ooder.scene.action.builtin;

import net.ooder.scene.action.ActionContext;
import net.ooder.scene.action.ActionExecutor;
import net.ooder.scene.action.ActionResult;
import net.ooder.scene.skill.unit.action.UnifiedAction;
import net.ooder.scene.action.executor.DeepDesignActionExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.*;

/**
 * 深度设计 UnifiedAction 实现
 *
 * <p>将DeepDesignChatScene中的5个匿名ToolUnit迁移为UnifiedAction，
 * 注册工具元数据到ActionExecutor，实际执行仍由ChatScene的FC Loop委托完成。</p>
 *
 * <p>Phase 2: 通过 DeepDesignActionExecutor 接口委托实际业务逻辑到 ooder-pro 实现。
 * 深度设计流程与ChatScene的phase跟踪和对话状态深度耦合，
 * 当前 executor 为 stub 实现，返回 "delegated" 状态 + 执行指令，
 * 实际执行仍由ChatScene的FC Loop完成。</p>
 */
// ★ S3 二期 二-2：@Lazy(false) 强制提前初始化 —— 否则 lazy-init 下 @PostConstruct 不执行，
//   ActionExecutorImpl 动作注册表恒空（同 NlpSkillRegistry 既有先例）
@Component
@Lazy(false)
public class DeepDesignActions {

    private static final Logger log = LoggerFactory.getLogger(DeepDesignActions.class);

    @Autowired
    private ActionExecutor actionExecutor;

    @Autowired(required = false)
    private DeepDesignActionExecutor deepDesignActionExecutor;

    @PostConstruct
    public void init() {
        log.info("[DeepDesignActions] 注册深度设计动作... (executor={})",
            deepDesignActionExecutor != null ? "available" : "not_available");
        actionExecutor.registerAction(new DeepDesignGenerateAction(deepDesignActionExecutor));
        actionExecutor.registerAction(new FourSeparationAuditAction(deepDesignActionExecutor));
        actionExecutor.registerAction(new NlpModuleAuditAction(deepDesignActionExecutor));
        actionExecutor.registerAction(new ComplianceRefineAction(deepDesignActionExecutor));
        actionExecutor.registerAction(new GetLayoutTemplateAction(deepDesignActionExecutor));
        log.info("[DeepDesignActions] 已注册 {} 个深度设计动作", 5);
    }

    // ========== DeepDesignGenerateAction ==========

    public static class DeepDesignGenerateAction implements UnifiedAction {

        private final DeepDesignActionExecutor executor;

        public DeepDesignGenerateAction(DeepDesignActionExecutor executor) {
            this.executor = executor;
        }

        @Override
        public String getActionId() {
            return "deep_design.generate";
        }

        @Override
        public String getDescription() {
            return "不设条件地让LLM自由构建完整的ood.Class模块代码。适用于门户主页、网站模板、Landing Page等复杂UI布局场景。"
                 + "生成后会自动进入四分离合规检测流程。";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("description", Map.of("type", "string", "description", "页面的自然语言描述，如'企业门户首页，包含Hero Banner、特色功能展示、数据统计卡片、最新动态列表'"));
            properties.put("layoutType", Map.of("type", "string", "description", "布局类型: portal/landing/dashboard/console/navframe，默认portal"));
            schema.put("properties", properties);
            schema.put("required", List.of("description"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return null;
        }

        @Override
        public String getCategory() {
            return "deep-design";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            Map<String, Object> params = context.getParams();
            String description = (String) params.get("description");
            String layoutType = (String) params.getOrDefault("layoutType", "portal");

            if (description == null || description.trim().isEmpty()) {
                return ActionResult.failure("请提供页面描述");
            }

            if (executor != null) {
                Map<String, Object> result = executor.generate(description, layoutType);
                return ActionResult.success(result);
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("actionId", getActionId());
            result.put("description", description);
            result.put("layoutType", layoutType);
            result.put("phase", "free_generation");
            result.put("status", "registered");
            result.put("message", "已进入深度设计模式，LLM将自由构建完整模块代码，生成后自动进行四分离合规检测");
            return ActionResult.success(result);
        }
    }

    // ========== FourSeparationAuditAction ==========

    public static class FourSeparationAuditAction implements UnifiedAction {

        private final DeepDesignActionExecutor executor;

        public FourSeparationAuditAction(DeepDesignActionExecutor executor) {
            this.executor = executor;
        }

        @Override
        public String getActionId() {
            return "deep_design.four_separation_audit";
        }

        @Override
        public String getDescription() {
            return "对生成的ood.Class代码进行四分离合规检测，基于NlpModule结构化解析，"
                 + "检测属性/样式/事件/行为四个维度的违规项，"
                 + "支持分级约束(MANDATORY/RECOMMENDED/ENHANCED)、遗忘机制和降级处理，"
                 + "返回违规列表、评分、遗忘组件和修正建议。评分<80时建议进入合规修正阶段。";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("code", Map.of("type", "string", "description", "待检测的ood.Class代码"));
            properties.put("className", Map.of("type", "string", "description", "类名，如RAD.MyPortal"));
            properties.put("intent", Map.of("type", "string", "description", "用户意图类型: PORTAL/DASHBOARD/FORM/LANDING/CONSOLE/NAVFRAME/GENERAL，默认根据用户输入自动推断"));
            schema.put("properties", properties);
            schema.put("required", List.of("code"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return null;
        }

        @Override
        public String getCategory() {
            return "deep-design";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            Map<String, Object> params = context.getParams();
            String code = (String) params.get("code");
            String className = (String) params.getOrDefault("className", "Unknown");
            String intent = (String) params.getOrDefault("intent", null);

            if (code == null || code.trim().isEmpty()) {
                return ActionResult.failure("请提供待检测的代码");
            }

            if (executor != null) {
                Map<String, Object> result = executor.fourSeparationAudit(code, className, intent);
                return ActionResult.success(result);
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("actionId", getActionId());
            result.put("code", code);
            result.put("className", className);
            result.put("intent", intent);
            result.put("status", "registered");
            result.put("message", "四分离合规检测已提交");
            return ActionResult.success(result);
        }
    }

    // ========== NlpModuleAuditAction ==========

    public static class NlpModuleAuditAction implements UnifiedAction {

        private final DeepDesignActionExecutor executor;

        public NlpModuleAuditAction(DeepDesignActionExecutor executor) {
            this.executor = executor;
        }

        @Override
        public String getActionId() {
            return "deep_design.nlp_module_audit";
        }

        @Override
        public String getDescription() {
            return "基于NlpModule反序列化的结构化四分离审计。将代码解析为NlpModule JSON结构，"
                 + "通过分级约束(MANDATORY/RECOMMENDED/ENHANCED)检测违规，"
                 + "自动标记遗忘组件和降级组件，生成LLM降级处理上下文。"
                 + "比字符串匹配审计更精确，能识别组件级约束违规。";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("code", Map.of("type", "string", "description", "待检测的ood.Class代码"));
            properties.put("className", Map.of("type", "string", "description", "类名，如RAD.MyPortal"));
            properties.put("intent", Map.of("type", "string", "description", "用户意图类型: PORTAL/DASHBOARD/FORM/LANDING/CONSOLE/NAVFRAME/GENERAL，默认自动推断"));
            schema.put("properties", properties);
            schema.put("required", List.of("code"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return null;
        }

        @Override
        public String getCategory() {
            return "deep-design";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            Map<String, Object> params = context.getParams();
            String code = (String) params.get("code");
            String className = (String) params.getOrDefault("className", "Unknown");
            String intent = (String) params.getOrDefault("intent", null);

            if (code == null || code.trim().isEmpty()) {
                return ActionResult.failure("请提供待检测的代码");
            }

            if (executor != null) {
                Map<String, Object> result = executor.nlpModuleAudit(code, className, intent);
                return ActionResult.success(result);
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("actionId", getActionId());
            result.put("code", code);
            result.put("className", className);
            result.put("intent", intent);
            result.put("status", "registered");
            result.put("message", "NlpModule结构化审计已提交");
            return ActionResult.success(result);
        }
    }

    // ========== ComplianceRefineAction ==========

    public static class ComplianceRefineAction implements UnifiedAction {

        private final DeepDesignActionExecutor executor;

        public ComplianceRefineAction(DeepDesignActionExecutor executor) {
            this.executor = executor;
        }

        @Override
        public String getActionId() {
            return "deep_design.compliance_refine";
        }

        @Override
        public String getDescription() {
            return "根据四分离检测结果修正代码。将违规项、遗忘组件、降级组件注入LLM上下文，"
                 + "让LLM在分级约束(MANDATORY/RECOMMENDED/ENHANCED)条件下重新生成合规代码，"
                 + "同时处理遗忘组件的移除和降级组件的简化。修正后需再次调用four_separation_audit验证。";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("code", Map.of("type", "string", "description", "待修正的代码"));
            properties.put("violations", Map.of("type", "string", "description", "四分离违规项JSON字符串"));
            properties.put("iteration", Map.of("type", "string", "description", "当前迭代轮次，默认1"));
            properties.put("forgottenComponents", Map.of("type", "string", "description", "遗忘组件JSON字符串，包含需要移除的组件列表"));
            properties.put("downgradeItems", Map.of("type", "string", "description", "降级组件JSON字符串，包含需要简化的组件列表"));
            schema.put("properties", properties);
            schema.put("required", List.of("code", "violations"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return null;
        }

        @Override
        public String getCategory() {
            return "deep-design";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            Map<String, Object> params = context.getParams();
            String code = (String) params.get("code");
            String violations = (String) params.get("violations");
            int iteration = 1;
            if (params.containsKey("iteration")) {
                try {
                    iteration = Integer.parseInt(String.valueOf(params.get("iteration")));
                } catch (NumberFormatException ignored) {}
            }
            String forgottenComponents = (String) params.get("forgottenComponents");
            String downgradeItems = (String) params.get("downgradeItems");

            if (executor != null) {
                Map<String, Object> result = executor.complianceRefine(
                    code, violations, iteration, forgottenComponents, downgradeItems);
                return ActionResult.success(result);
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("actionId", getActionId());
            result.put("code", code);
            result.put("violations", violations);
            result.put("iteration", iteration);
            result.put("forgottenComponents", forgottenComponents);
            result.put("downgradeItems", downgradeItems);
            result.put("phase", "compliance_refinement");
            result.put("status", "registered");
            result.put("message", "已进入合规修正阶段(第" + iteration + "轮)，LLM将在四分离约束下修正代码，处理遗忘组件和降级组件");
            return ActionResult.success(result);
        }
    }

    // ========== GetLayoutTemplateAction ==========

    public static class GetLayoutTemplateAction implements UnifiedAction {

        private final DeepDesignActionExecutor executor;

        public GetLayoutTemplateAction(DeepDesignActionExecutor executor) {
            this.executor = executor;
        }

        @Override
        public String getActionId() {
            return "deep_design.get_layout_template";
        }

        @Override
        public String getDescription() {
            return "获取指定布局类型的模板配置，包括组件结构、CS样式、事件配置和行为配置。"
                 + "适用于门户、仪表盘、导航框架等复杂布局场景。";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("layoutType", Map.of("type", "string", "description", "布局类型: portal/dashboard/navframe/landing/console/workflow"));
            properties.put("theme", Map.of("type", "string", "description", "主题: dark/light，默认dark"));
            schema.put("properties", properties);
            schema.put("required", List.of("layoutType"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return null;
        }

        @Override
        public String getCategory() {
            return "deep-design";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            Map<String, Object> params = context.getParams();
            String layoutType = (String) params.get("layoutType");
            String theme = (String) params.getOrDefault("theme", "dark");

            if (layoutType == null || layoutType.isEmpty()) {
                return ActionResult.failure("请提供布局类型");
            }

            if (executor != null) {
                Map<String, Object> result = executor.getLayoutTemplate(layoutType, theme);
                return ActionResult.success(result);
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("actionId", getActionId());
            result.put("layoutType", layoutType);
            result.put("theme", theme);
            result.put("status", "registered");
            result.put("message", "获取布局模板请求已提交");
            return ActionResult.success(result);
        }
    }
}
