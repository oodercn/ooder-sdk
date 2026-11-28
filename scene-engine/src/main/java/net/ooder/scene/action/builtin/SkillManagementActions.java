package net.ooder.scene.action.builtin;

import net.ooder.scene.action.ActionContext;
import net.ooder.scene.action.ActionExecutor;
import net.ooder.scene.action.ActionResult;
import net.ooder.scene.skill.unit.action.UnifiedAction;
import net.ooder.scene.action.executor.SkillActionExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.*;

/**
 * 技能管理 UnifiedAction 实现
 *
 * <p>提供技能列表、详情查询、安装、卸载和搜索功能，
 * 安装/卸载操作需要 MANAGER 角色。</p>
 *
 * <p>Phase 2: 通过 SkillActionExecutor 接口委托实际业务逻辑到 ooder-pro 实现，
 * 当 executor 不可用时返回 "registered" 占位状态。</p>
 */
// ★ S3 二期 二-2：@Lazy(false) 强制提前初始化 —— 否则 lazy-init 下 @PostConstruct 不执行，
//   ActionExecutorImpl 动作注册表恒空（同 NlpSkillRegistry 既有先例）
@Component
@Lazy(false)
public class SkillManagementActions {

    private static final Logger log = LoggerFactory.getLogger(SkillManagementActions.class);

    @Autowired
    private ActionExecutor actionExecutor;

    @Autowired(required = false)
    private SkillActionExecutor skillActionExecutor;

    @PostConstruct
    public void init() {
        log.info("[SkillManagementActions] 注册技能管理动作... (executor={})",
            skillActionExecutor != null ? "available" : "not_available");
        actionExecutor.registerAction(new ListSkillsAction(skillActionExecutor));
        actionExecutor.registerAction(new GetSkillInfoAction(skillActionExecutor));
        actionExecutor.registerAction(new InstallSkillAction(skillActionExecutor));
        actionExecutor.registerAction(new UninstallSkillAction(skillActionExecutor));
        actionExecutor.registerAction(new SearchSkillsAction(skillActionExecutor));
        log.info("[SkillManagementActions] 已注册 {} 个技能管理动作", 5);
    }

    // ========== ListSkillsAction ==========

    public static class ListSkillsAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(ListSkillsAction.class);

        private final SkillActionExecutor executor;

        public ListSkillsAction(SkillActionExecutor executor) {
            this.executor = executor;
        }

        @Override
        public String getActionId() {
            return "skill.list";
        }

        @Override
        public String getDescription() {
            return "列出已安装的技能，支持按分类和安装状态过滤";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("category", Map.of("type", "string", "description", "技能分类过滤"));
            properties.put("installed", Map.of("type", "boolean", "description", "是否仅显示已安装"));
            schema.put("properties", properties);
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return null;
        }

        @Override
        public String getCategory() {
            return "skill";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[ListSkillsAction] 执行列出技能...");
            Map<String, Object> params = context.getParams();

            try {
                String category = (String) params.get("category");
                Boolean installed = (Boolean) params.get("installed");

                if (executor != null) {
                    List<Map<String, Object>> skills = executor.listSkills(category, installed);
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("skills", skills);
                    data.put("count", skills.size());
                    data.put("status", "executed");
                    return ActionResult.success(data);
                }

                // Fallback: executor 不可用时返回占位
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("status", "registered");
                data.put("actionId", "skill.list");
                data.put("category", category);
                data.put("installed", installed);
                return ActionResult.success(data);
            } catch (Exception e) {
                log.error("[ListSkillsAction] 执行失败", e);
                return ActionResult.failure("执行失败: " + e.getMessage());
            }
        }
    }

    // ========== GetSkillInfoAction ==========

    public static class GetSkillInfoAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(GetSkillInfoAction.class);

        private final SkillActionExecutor executor;

        public GetSkillInfoAction(SkillActionExecutor executor) {
            this.executor = executor;
        }

        @Override
        public String getActionId() {
            return "skill.info";
        }

        @Override
        public String getDescription() {
            return "获取指定技能的详细信息";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("skillId", Map.of("type", "string", "description", "技能ID"));
            schema.put("properties", properties);
            schema.put("required", List.of("skillId"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return null;
        }

        @Override
        public String getCategory() {
            return "skill";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[GetSkillInfoAction] 执行获取技能详情...");
            Map<String, Object> params = context.getParams();
            String skillId = (String) params.get("skillId");

            if (skillId == null || skillId.isEmpty()) {
                return ActionResult.failure("缺少必要参数: skillId");
            }

            try {
                if (executor != null) {
                    Map<String, Object> info = executor.getSkillInfo(skillId);
                    info.put("status", "executed");
                    return ActionResult.success(info);
                }

                Map<String, Object> data = new LinkedHashMap<>();
                data.put("status", "registered");
                data.put("actionId", "skill.info");
                data.put("skillId", skillId);
                return ActionResult.success(data);
            } catch (Exception e) {
                log.error("[GetSkillInfoAction] 执行失败", e);
                return ActionResult.failure("执行失败: " + e.getMessage());
            }
        }
    }

    // ========== InstallSkillAction ==========

    public static class InstallSkillAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(InstallSkillAction.class);

        private final SkillActionExecutor executor;

        public InstallSkillAction(SkillActionExecutor executor) {
            this.executor = executor;
        }

        @Override
        public String getActionId() {
            return "skill.install";
        }

        @Override
        public String getDescription() {
            return "安装指定技能，需要MANAGER角色";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("skillId", Map.of("type", "string", "description", "技能ID"));
            properties.put("config", Map.of("type", "string", "description", "安装配置（JSON字符串）"));
            schema.put("properties", properties);
            schema.put("required", List.of("skillId"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return "MANAGER";
        }

        @Override
        public String getCategory() {
            return "skill";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[InstallSkillAction] 执行安装技能...");
            Map<String, Object> params = context.getParams();
            String skillId = (String) params.get("skillId");

            if (skillId == null || skillId.isEmpty()) {
                return ActionResult.failure("缺少必要参数: skillId");
            }

            try {
                String config = (String) params.get("config");

                if (executor != null) {
                    Map<String, Object> result = executor.installSkill(skillId, config);
                    result.put("status", "executed");
                    return ActionResult.success(result);
                }

                Map<String, Object> data = new LinkedHashMap<>();
                data.put("status", "registered");
                data.put("actionId", "skill.install");
                data.put("skillId", skillId);
                data.put("config", config);
                return ActionResult.success("技能安装已注册", data);
            } catch (Exception e) {
                log.error("[InstallSkillAction] 执行失败", e);
                return ActionResult.failure("执行失败: " + e.getMessage());
            }
        }
    }

    // ========== UninstallSkillAction ==========

    public static class UninstallSkillAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(UninstallSkillAction.class);

        private final SkillActionExecutor executor;

        public UninstallSkillAction(SkillActionExecutor executor) {
            this.executor = executor;
        }

        @Override
        public String getActionId() {
            return "skill.uninstall";
        }

        @Override
        public String getDescription() {
            return "卸载指定技能，需要MANAGER角色";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("skillId", Map.of("type", "string", "description", "技能ID"));
            schema.put("properties", properties);
            schema.put("required", List.of("skillId"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return "MANAGER";
        }

        @Override
        public String getCategory() {
            return "skill";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[UninstallSkillAction] 执行卸载技能...");
            Map<String, Object> params = context.getParams();
            String skillId = (String) params.get("skillId");

            if (skillId == null || skillId.isEmpty()) {
                return ActionResult.failure("缺少必要参数: skillId");
            }

            try {
                if (executor != null) {
                    Map<String, Object> result = executor.uninstallSkill(skillId);
                    result.put("status", "executed");
                    return ActionResult.success(result);
                }

                Map<String, Object> data = new LinkedHashMap<>();
                data.put("status", "registered");
                data.put("actionId", "skill.uninstall");
                data.put("skillId", skillId);
                return ActionResult.success("技能卸载已注册", data);
            } catch (Exception e) {
                log.error("[UninstallSkillAction] 执行失败", e);
                return ActionResult.failure("执行失败: " + e.getMessage());
            }
        }
    }

    // ========== SearchSkillsAction ==========

    public static class SearchSkillsAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(SearchSkillsAction.class);

        private final SkillActionExecutor executor;

        public SearchSkillsAction(SkillActionExecutor executor) {
            this.executor = executor;
        }

        @Override
        public String getActionId() {
            return "skill.search";
        }

        @Override
        public String getDescription() {
            return "搜索可用的技能包";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("query", Map.of("type", "string", "description", "搜索关键词"));
            properties.put("category", Map.of("type", "string", "description", "技能分类过滤"));
            schema.put("properties", properties);
            schema.put("required", List.of("query"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return null;
        }

        @Override
        public String getCategory() {
            return "skill";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[SearchSkillsAction] 执行搜索技能...");
            Map<String, Object> params = context.getParams();
            String query = (String) params.get("query");

            if (query == null || query.isEmpty()) {
                return ActionResult.failure("缺少必要参数: query");
            }

            try {
                String category = (String) params.get("category");

                if (executor != null) {
                    List<Map<String, Object>> results = executor.searchSkills(query, category);
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("results", results);
                    data.put("count", results.size());
                    data.put("status", "executed");
                    return ActionResult.success(data);
                }

                Map<String, Object> data = new LinkedHashMap<>();
                data.put("status", "registered");
                data.put("actionId", "skill.search");
                data.put("query", query);
                data.put("category", category);
                return ActionResult.success(data);
            } catch (Exception e) {
                log.error("[SearchSkillsAction] 执行失败", e);
                return ActionResult.failure("执行失败: " + e.getMessage());
            }
        }
    }
}
