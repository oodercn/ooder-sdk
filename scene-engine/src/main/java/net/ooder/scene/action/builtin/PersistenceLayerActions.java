package net.ooder.scene.action.builtin;

import net.ooder.scene.action.ActionContext;
import net.ooder.scene.action.ActionExecutor;
import net.ooder.scene.action.ActionResult;
import net.ooder.scene.skill.unit.action.UnifiedAction;
import net.ooder.scene.action.executor.PersistenceLayerActionExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.*;

/**
 * 持久层生成 UnifiedAction 实现
 *
 * <p>提供持久层代码生成、模板查询和编译功能，
 * 所有角色均可访问（build模式核心能力）。</p>
 *
 * <p>Phase 2: 通过 PersistenceLayerActionExecutor 接口委托实际业务逻辑到 ooder-pro 实现，
 * 当 executor 不可用时返回 "registered" 占位状态。</p>
 */
// ★ S3 二期 二-2：@Lazy(false) 强制提前初始化 —— 否则 lazy-init 下 @PostConstruct 不执行，
//   ActionExecutorImpl 动作注册表恒空（同 NlpSkillRegistry 既有先例）
@Component
@Lazy(false)
public class PersistenceLayerActions {

    private static final Logger log = LoggerFactory.getLogger(PersistenceLayerActions.class);

    @Autowired
    private ActionExecutor actionExecutor;

    @Autowired(required = false)
    private PersistenceLayerActionExecutor persistenceLayerActionExecutor;

    @PostConstruct
    public void init() {
        log.info("[PersistenceLayerActions] 注册持久层生成动作... (executor={})",
            persistenceLayerActionExecutor != null ? "available" : "not_available");
        actionExecutor.registerAction(new PersistenceLayerGenerateAction(persistenceLayerActionExecutor));
        actionExecutor.registerAction(new PersistenceLayerTemplateAction(persistenceLayerActionExecutor));
        actionExecutor.registerAction(new PersistenceLayerCompileAction(persistenceLayerActionExecutor));
        log.info("[PersistenceLayerActions] 已注册 {} 个持久层生成动作", 3);
    }

    // ========== PersistenceLayerGenerateAction ==========

    public static class PersistenceLayerGenerateAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(PersistenceLayerGenerateAction.class);

        private final PersistenceLayerActionExecutor executor;

        public PersistenceLayerGenerateAction(PersistenceLayerActionExecutor executor) {
            this.executor = executor;
        }

        @Override
        public String getActionId() {
            return "persistence.generate";
        }

        @Override
        public String getDescription() {
            return "根据描述生成持久层代码，支持SIMPLE/STANDARD/FULL三种生成级别";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("description", Map.of("type", "string", "description", "持久层代码描述"));
            properties.put("buildLevel", Map.of("type", "string", "description", "生成级别: SIMPLE|STANDARD|FULL", "default", "STANDARD"));
            properties.put("entityName", Map.of("type", "string", "description", "实体名称"));
            properties.put("fields", Map.of("type", "string", "description", "逗号分隔的字段定义"));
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
            return "persistence";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[PersistenceLayerGenerateAction] 执行持久层代码生成...");
            Map<String, Object> params = context.getParams();
            String description = (String) params.get("description");

            if (description == null || description.isEmpty()) {
                return ActionResult.failure("缺少必要参数: description");
            }

            try {
                String buildLevel = (String) params.getOrDefault("buildLevel", "STANDARD");
                String entityName = (String) params.get("entityName");
                String fields = (String) params.get("fields");

                if (executor != null) {
                    Map<String, Object> result = executor.generate(description, buildLevel, entityName, fields);
                    result.put("status", "executed");
                    return ActionResult.success(result);
                }

                Map<String, Object> data = new LinkedHashMap<>();
                data.put("status", "registered");
                data.put("actionId", "persistence.generate");
                data.put("description", description);
                data.put("buildLevel", buildLevel);
                data.put("entityName", entityName);
                data.put("fields", fields);
                return ActionResult.success("持久层代码生成已注册", data);
            } catch (Exception e) {
                log.error("[PersistenceLayerGenerateAction] 执行失败", e);
                return ActionResult.failure("执行失败: " + e.getMessage());
            }
        }
    }

    // ========== PersistenceLayerTemplateAction ==========

    public static class PersistenceLayerTemplateAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(PersistenceLayerTemplateAction.class);

        private final PersistenceLayerActionExecutor executor;

        public PersistenceLayerTemplateAction(PersistenceLayerActionExecutor executor) {
            this.executor = executor;
        }

        @Override
        public String getActionId() {
            return "persistence.template";
        }

        @Override
        public String getDescription() {
            return "查询持久层模板信息，支持VO/DO/Service/ServiceImpl/DAO类型";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("templateType", Map.of("type", "string", "description", "模板类型: VO|DO|Service|ServiceImpl|DAO"));
            schema.put("properties", properties);
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return null;
        }

        @Override
        public String getCategory() {
            return "persistence";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[PersistenceLayerTemplateAction] 执行查询持久层模板...");
            Map<String, Object> params = context.getParams();

            try {
                String templateType = (String) params.get("templateType");

                if (executor != null) {
                    Map<String, Object> result = executor.getTemplate(templateType);
                    result.put("status", "executed");
                    return ActionResult.success(result);
                }

                Map<String, Object> data = new LinkedHashMap<>();
                data.put("status", "registered");
                data.put("actionId", "persistence.template");
                data.put("templateType", templateType);
                data.put("availableTypes", List.of("VO", "DO", "Service", "ServiceImpl", "DAO"));
                return ActionResult.success("模板查询已注册", data);
            } catch (Exception e) {
                log.error("[PersistenceLayerTemplateAction] 执行失败", e);
                return ActionResult.failure("执行失败: " + e.getMessage());
            }
        }
    }

    // ========== PersistenceLayerCompileAction ==========

    public static class PersistenceLayerCompileAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(PersistenceLayerCompileAction.class);

        private final PersistenceLayerActionExecutor executor;

        public PersistenceLayerCompileAction(PersistenceLayerActionExecutor executor) {
            this.executor = executor;
        }

        @Override
        public String getActionId() {
            return "persistence.compile";
        }

        @Override
        public String getDescription() {
            // ★ 2026-10-15（报销审计）：工具目录只暴露 description、**不暴露必填参数名**，
            //   故把参数契约写进描述，避免 LLM 误按 persistence.generate 的 `description` 传参。
            return "编译持久层代码（必填参数 code=待编译源码字符串，取自 persistence.generate 的产物；projectName 可选，默认 finance）";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("code", Map.of("type", "string", "description", "待编译的代码"));
            properties.put("projectName", Map.of("type", "string", "description", "项目名称"));
            schema.put("properties", properties);
            schema.put("required", List.of("code", "projectName"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return null;
        }

        @Override
        public String getCategory() {
            return "persistence";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[PersistenceLayerCompileAction] 执行持久层代码编译...");
            Map<String, Object> params = context.getParams();
            String code = (String) params.get("code");
            String projectName = (String) params.get("projectName");

            if (code == null || code.isEmpty()) {
                // ★ 2026-10-15（报销审计）：把参数契约**显式回给 LLM**（可自纠）——
                //   此前仅"缺少必要参数: code"，模型不知如何补；code 应取自 persistence.generate 的产物。
                return ActionResult.failure("缺少必要参数: code（请将 persistence.generate 产出的源码字符串作为 code 传入）");
            }
            if (projectName == null || projectName.isEmpty()) {
                // ★ 2026-10-15：工程名缺省 —— 报销链路默认工程为 finance，避免因缺 projectName 二次失败。
                projectName = "finance";
            }

            try {
                if (executor != null) {
                    Map<String, Object> result = executor.compile(code, projectName);
                    result.put("status", "executed");
                    return ActionResult.success(result);
                }

                Map<String, Object> data = new LinkedHashMap<>();
                data.put("status", "registered");
                data.put("actionId", "persistence.compile");
                data.put("projectName", projectName);
                data.put("codeLength", code.length());
                return ActionResult.success("编译已注册", data);
            } catch (Exception e) {
                log.error("[PersistenceLayerCompileAction] 执行失败", e);
                return ActionResult.failure("执行失败: " + e.getMessage());
            }
        }
    }
}
