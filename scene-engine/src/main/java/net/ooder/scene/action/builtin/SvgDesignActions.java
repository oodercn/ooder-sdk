package net.ooder.scene.action.builtin;

import net.ooder.scene.action.ActionContext;
import net.ooder.scene.action.ActionExecutor;
import net.ooder.scene.action.ActionResult;
import net.ooder.scene.skill.unit.action.UnifiedAction;
import net.ooder.scene.action.executor.SvgDesignActionExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.*;

/**
 * SVG深度设计 UnifiedAction 实现
 *
 * <p>将SVGDeepDesignChatScene中的6个匿名ToolUnit迁移为UnifiedAction，
 * 注册工具元数据到ActionExecutor，实际执行仍由ChatScene的FC Loop委托完成。</p>
 *
 * <p>Phase 2: 通过 SvgDesignActionExecutor 接口委托实际业务逻辑到 ooder-pro 实现。
 * SVG设计流程与ChatScene的phase跟踪和对话状态深度耦合，
 * 当前 executor 为 stub 实现，返回 "delegated" 状态 + 执行指令，
 * 实际执行仍由ChatScene的FC Loop完成。</p>
 */
// ★ S3 二期 二-2：@Lazy(false) 强制提前初始化 —— 否则 lazy-init 下 @PostConstruct 不执行，
//   ActionExecutorImpl 动作注册表恒空（同 NlpSkillRegistry 既有先例）
@Component
@Lazy(false)
public class SvgDesignActions {

    private static final Logger log = LoggerFactory.getLogger(SvgDesignActions.class);

    @Autowired
    private ActionExecutor actionExecutor;

    @Autowired(required = false)
    private SvgDesignActionExecutor svgDesignActionExecutor;

    @PostConstruct
    public void init() {
        log.info("[SvgDesignActions] 注册SVG深度设计动作... (executor={})",
            svgDesignActionExecutor != null ? "available" : "not_available");
        actionExecutor.registerAction(new SvgFreeGenerateAction(svgDesignActionExecutor));
        actionExecutor.registerAction(new SvgSemanticExtractAction(svgDesignActionExecutor));
        actionExecutor.registerAction(new SvgOoderConvertAction(svgDesignActionExecutor));
        actionExecutor.registerAction(new SvgFourSeparationAuditAction(svgDesignActionExecutor));
        actionExecutor.registerAction(new SvgComplianceRefineAction(svgDesignActionExecutor));
        actionExecutor.registerAction(new GetSvgTemplateAction(svgDesignActionExecutor));
        log.info("[SvgDesignActions] 已注册 {} 个SVG深度设计动作", 6);
    }

    // ========== SvgFreeGenerateAction ==========

    public static class SvgFreeGenerateAction implements UnifiedAction {

        private final SvgDesignActionExecutor executor;

        public SvgFreeGenerateAction(SvgDesignActionExecutor executor) {
            this.executor = executor;
        }

        @Override
        public String getActionId() {
            return "svg.free_generate";
        }

        @Override
        public String getDescription() {
            return "阶段1: 让LLM以最自然的方式(SVG/Mermaid/PlantUML/JSON)输出图形描述，不设约束。"
                 + "模型输出后自动进入语义提取阶段。";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("description", Map.of("type", "string", "description", "图形的自然语言描述，如'用户注册流程图，包含开始、填写信息、验证、完成'"));
            properties.put("preferredFormat", Map.of("type", "string", "description", "首选输出格式: svg/mermaid/plantuml/json，默认mermaid"));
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
            return "svg-deep-design";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            Map<String, Object> params = context.getParams();
            String description = (String) params.get("description");
            String preferredFormat = (String) params.getOrDefault("preferredFormat", "mermaid");

            if (description == null || description.trim().isEmpty()) {
                return ActionResult.failure("请提供图形描述");
            }

            if (executor != null) {
                Map<String, Object> result = executor.freeGenerate(description, preferredFormat);
                return ActionResult.success(result);
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("actionId", getActionId());
            result.put("description", description);
            result.put("preferredFormat", preferredFormat);
            result.put("phase", "semantic_extraction");
            result.put("status", "registered");
            result.put("message", "已进入SVG自由构建模式，请以" + preferredFormat + "格式输出图形，输出后将自动提取语义并转换为OODER体系");
            return ActionResult.success(result);
        }
    }

    // ========== SvgSemanticExtractAction ==========

    public static class SvgSemanticExtractAction implements UnifiedAction {

        private final SvgDesignActionExecutor executor;

        public SvgSemanticExtractAction(SvgDesignActionExecutor executor) {
            this.executor = executor;
        }

        @Override
        public String getActionId() {
            return "svg.semantic_extract";
        }

        @Override
        public String getDescription() {
            return "阶段2: 从LLM输出的SVG/Mermaid/PlantUML中提取图形语义(节点/连线/层级/主题)，"
                 + "返回结构化JSON供后续OODER转换使用。支持自动检测输出格式并解析。";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("modelOutput", Map.of("type", "string", "description", "LLM生成的图形输出(SVG代码/Mermaid语法/PlantUML/JSON)"));
            properties.put("diagramType", Map.of("type", "string", "description", "图形类型: flowchart/architecture/orgchart/mindmap/topology等"));
            schema.put("properties", properties);
            schema.put("required", List.of("modelOutput"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return null;
        }

        @Override
        public String getCategory() {
            return "svg-deep-design";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            Map<String, Object> params = context.getParams();
            String modelOutput = (String) params.get("modelOutput");
            String diagramType = (String) params.getOrDefault("diagramType", "flowchart");

            if (modelOutput == null || modelOutput.trim().isEmpty()) {
                return ActionResult.failure("请提供模型输出内容");
            }

            if (executor != null) {
                Map<String, Object> result = executor.semanticExtract(modelOutput, diagramType);
                return ActionResult.success(result);
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("actionId", getActionId());
            result.put("modelOutput", modelOutput);
            result.put("diagramType", diagramType);
            result.put("phase", "ooder_conversion");
            result.put("status", "registered");
            result.put("message", "语义提取完成，已进入OODER转换阶段");
            return ActionResult.success(result);
        }
    }

    // ========== SvgOoderConvertAction ==========

    public static class SvgOoderConvertAction implements UnifiedAction {

        private final SvgDesignActionExecutor executor;

        public SvgOoderConvertAction(SvgDesignActionExecutor executor) {
            this.executor = executor;
        }

        @Override
        public String getActionId() {
            return "svg.ooder_convert";
        }

        @Override
        public String getDescription() {
            return "阶段3: 将图形语义转换为OODER SVGPaper体系配置，包括ood.svg.*子元素、"
                 + "KEY/TEXT双层attr、svgTag标签、connectorStyle、主题CSS变量等。转换后自动进入合规审计。";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("semantics", Map.of("type", "string", "description", "提取的图形语义JSON字符串"));
            properties.put("diagramType", Map.of("type", "string", "description", "图形类型: flowchart/architecture/orgchart/mindmap/topology等"));
            properties.put("theme", Map.of("type", "string", "description", "主题: light/dark/high-contrast，默认light"));
            schema.put("properties", properties);
            schema.put("required", List.of("semantics", "diagramType"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return null;
        }

        @Override
        public String getCategory() {
            return "svg-deep-design";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            Map<String, Object> params = context.getParams();
            String semantics = (String) params.get("semantics");
            String diagramType = (String) params.get("diagramType");
            String theme = (String) params.getOrDefault("theme", "light");

            if (semantics == null || semantics.trim().isEmpty()) {
                return ActionResult.failure("请提供图形语义");
            }
            if (diagramType == null || diagramType.isEmpty()) {
                return ActionResult.failure("请提供图形类型");
            }

            if (executor != null) {
                Map<String, Object> result = executor.ooderConvert(semantics, diagramType, theme);
                return ActionResult.success(result);
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("actionId", getActionId());
            result.put("semantics", semantics);
            result.put("diagramType", diagramType);
            result.put("theme", theme);
            result.put("phase", "compliance_audit");
            result.put("status", "registered");
            result.put("message", "OODER转换完成，已进入合规审计阶段");
            return ActionResult.success(result);
        }
    }

    // ========== SvgFourSeparationAuditAction ==========

    public static class SvgFourSeparationAuditAction implements UnifiedAction {

        private final SvgDesignActionExecutor executor;

        public SvgFourSeparationAuditAction(SvgDesignActionExecutor executor) {
            this.executor = executor;
        }

        @Override
        public String getActionId() {
            return "svg.four_separation_audit";
        }

        @Override
        public String getDescription() {
            return "阶段4: 对OODER SVGPaper配置进行四分离合规检测+SVGPaper专项校验，"
                 + "检测属性/样式/事件/行为四维度+diagramType/svgTag/connectorStyle/theme等SVG专项规则。"
                 + "评分<80时建议进入修正阶段。";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("ooderConfig", Map.of("type", "string", "description", "OODER SVGPaper配置JSON字符串"));
            properties.put("diagramType", Map.of("type", "string", "description", "图形类型，用于专项校验"));
            schema.put("properties", properties);
            schema.put("required", List.of("ooderConfig"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return null;
        }

        @Override
        public String getCategory() {
            return "svg-deep-design";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            Map<String, Object> params = context.getParams();
            String ooderConfig = (String) params.get("ooderConfig");
            String diagramType = (String) params.getOrDefault("diagramType", "flowchart");

            if (ooderConfig == null || ooderConfig.trim().isEmpty()) {
                return ActionResult.failure("请提供OODER配置");
            }

            if (executor != null) {
                Map<String, Object> result = executor.fourSeparationAudit(ooderConfig, diagramType);
                return ActionResult.success(result);
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("actionId", getActionId());
            result.put("ooderConfig", ooderConfig);
            result.put("diagramType", diagramType);
            result.put("status", "registered");
            result.put("message", "SVG四分离合规检测已提交");
            return ActionResult.success(result);
        }
    }

    // ========== SvgComplianceRefineAction ==========

    public static class SvgComplianceRefineAction implements UnifiedAction {

        private final SvgDesignActionExecutor executor;

        public SvgComplianceRefineAction(SvgDesignActionExecutor executor) {
            this.executor = executor;
        }

        @Override
        public String getActionId() {
            return "svg.compliance_refine";
        }

        @Override
        public String getDescription() {
            return "根据四分离+SVGPaper专项检测结果修正配置，将违规项注入LLM上下文，"
                 + "在约束条件下重新生成合规的OODER SVGPaper配置。修正后需再次审计验证。";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("ooderConfig", Map.of("type", "string", "description", "待修正的OODER SVGPaper配置"));
            properties.put("violations", Map.of("type", "string", "description", "违规项JSON字符串"));
            properties.put("iteration", Map.of("type", "string", "description", "当前迭代轮次，默认1"));
            schema.put("properties", properties);
            schema.put("required", List.of("ooderConfig", "violations"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return null;
        }

        @Override
        public String getCategory() {
            return "svg-deep-design";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            Map<String, Object> params = context.getParams();
            String ooderConfig = (String) params.get("ooderConfig");
            String violations = (String) params.get("violations");
            int iteration = 1;
            if (params.containsKey("iteration")) {
                try {
                    iteration = Integer.parseInt(String.valueOf(params.get("iteration")));
                } catch (NumberFormatException ignored) {}
            }

            if (executor != null) {
                Map<String, Object> result = executor.complianceRefine(ooderConfig, violations, iteration);
                return ActionResult.success(result);
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("actionId", getActionId());
            result.put("ooderConfig", ooderConfig);
            result.put("violations", violations);
            result.put("iteration", iteration);
            result.put("phase", "compliance_audit");
            result.put("status", "registered");
            result.put("message", "已进入SVG合规修正阶段(第" + iteration + "轮)，LLM将在四分离+SVGPaper约束下修正配置");
            return ActionResult.success(result);
        }
    }

    // ========== GetSvgTemplateAction ==========

    public static class GetSvgTemplateAction implements UnifiedAction {

        private final SvgDesignActionExecutor executor;

        public GetSvgTemplateAction(SvgDesignActionExecutor executor) {
            this.executor = executor;
        }

        @Override
        public String getActionId() {
            return "svg.get_template";
        }

        @Override
        public String getDescription() {
            return "获取指定图形类型的OODER SVGPaper模板配置，包括节点结构、连接线风格、主题样式。"
                 + "适用于流程图、架构图、思维导图、拓扑图等。";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("diagramType", Map.of("type", "string", "description", "图形类型: flowchart/architecture/orgchart/mindmap/topology/network/uml/erd/timeline/freeform"));
            properties.put("theme", Map.of("type", "string", "description", "主题: light/dark/high-contrast，默认light"));
            schema.put("properties", properties);
            schema.put("required", List.of("diagramType"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return null;
        }

        @Override
        public String getCategory() {
            return "svg-deep-design";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            Map<String, Object> params = context.getParams();
            String diagramType = (String) params.get("diagramType");
            String theme = (String) params.getOrDefault("theme", "light");

            if (diagramType == null || diagramType.isEmpty()) {
                return ActionResult.failure("请提供图形类型");
            }

            if (executor != null) {
                Map<String, Object> result = executor.getTemplate(diagramType, theme);
                return ActionResult.success(result);
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("actionId", getActionId());
            result.put("diagramType", diagramType);
            result.put("theme", theme);
            result.put("status", "registered");
            result.put("message", "获取SVG模板请求已提交");
            return ActionResult.success(result);
        }
    }
}
