package net.ooder.scene.action.builtin;

import net.ooder.scene.action.ActionContext;
import net.ooder.scene.action.ActionExecutor;
import net.ooder.scene.action.ActionResult;
import net.ooder.scene.skill.unit.action.UnifiedAction;
import net.ooder.scene.group.SceneGroup;
import net.ooder.scene.group.SceneGroupManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.*;

/**
 * SceneGroup UnifiedAction 实现
 *
 * <p>提供场景组信息查询操作，
 * 每个操作通过 requiredRole 字段声明所需角色。</p>
 */
// ★ S3 二期 二-2：@Lazy(false) 强制提前初始化 —— 否则 lazy-init 下 @PostConstruct 不执行，
//   ActionExecutorImpl 动作注册表恒空（同 NlpSkillRegistry 既有先例）
@Component
@Lazy(false)
public class SceneGroupActions {

    private static final Logger log = LoggerFactory.getLogger(SceneGroupActions.class);

    @Autowired
    private SceneGroupManager sceneGroupManager;

    @Autowired
    private ActionExecutor actionExecutor;

    @PostConstruct
    public void init() {
        log.info("[SceneGroupActions] 注册场景组管理动作...");
        actionExecutor.registerAction(new SceneGroupInfoAction(sceneGroupManager));
        actionExecutor.registerAction(new SceneGroupListAction(sceneGroupManager));
        log.info("[SceneGroupActions] 已注册 {} 个场景组管理动作", 2);
    }

    // ========== SceneGroupInfoAction ==========

    public static class SceneGroupInfoAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(SceneGroupInfoAction.class);
        private final SceneGroupManager sceneGroupManager;

        public SceneGroupInfoAction(SceneGroupManager sceneGroupManager) {
            this.sceneGroupManager = sceneGroupManager;
        }

        @Override
        public String getActionId() {
            return "sceneGroup.info";
        }

        @Override
        public String getDescription() {
            return "获取场景组详情信息，所有角色可访问";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("sceneGroupId", Map.of("type", "string", "description", "场景组ID"));
            schema.put("properties", properties);
            schema.put("required", List.of("sceneGroupId"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return null;
        }

        @Override
        public String getCategory() {
            return "sceneGroup";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[SceneGroupInfoAction] 执行获取场景组详情...");
            Map<String, Object> params = context.getParams();
            String sceneGroupId = (String) params.get("sceneGroupId");

            if (sceneGroupId == null || sceneGroupId.isEmpty()) {
                return ActionResult.failure("缺少必要参数: sceneGroupId");
            }

            try {
                SceneGroup sg = sceneGroupManager.getSceneGroup(sceneGroupId);
                if (sg == null) {
                    return ActionResult.failure("场景组不存在: " + sceneGroupId);
                }
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("sceneGroupId", sg.getSceneGroupId());
                data.put("name", sg.getName());
                data.put("templateId", sg.getTemplateId());
                data.put("status", sg.getStatus() != null ? sg.getStatus().name() : null);
                data.put("config", sg.getAllConfig());
                return ActionResult.success("查询成功", data);
            } catch (Exception e) {
                log.error("[SceneGroupInfoAction] 查询失败", e);
                return ActionResult.failure("查询失败: " + e.getMessage());
            }
        }
    }

    // ========== SceneGroupListAction ==========

    public static class SceneGroupListAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(SceneGroupListAction.class);
        private final SceneGroupManager sceneGroupManager;

        public SceneGroupListAction(SceneGroupManager sceneGroupManager) {
            this.sceneGroupManager = sceneGroupManager;
        }

        @Override
        public String getActionId() {
            return "sceneGroup.list";
        }

        @Override
        public String getDescription() {
            return "获取场景组列表，所有角色可访问";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            schema.put("properties", properties);
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return null;
        }

        @Override
        public String getCategory() {
            return "sceneGroup";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[SceneGroupListAction] 执行获取场景组列表...");
            try {
                List<SceneGroup> groups = sceneGroupManager.getAllSceneGroups();
                List<Map<String, Object>> result = new ArrayList<>();
                if (groups != null) {
                    for (SceneGroup sg : groups) {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("sceneGroupId", sg.getSceneGroupId());
                        item.put("name", sg.getName());
                        item.put("templateId", sg.getTemplateId());
                        item.put("status", sg.getStatus() != null ? sg.getStatus().name() : null);
                        result.add(item);
                    }
                }
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("sceneGroups", result);
                data.put("total", result.size());
                return ActionResult.success(data);
            } catch (Exception e) {
                log.error("[SceneGroupListAction] 查询失败", e);
                return ActionResult.failure("查询失败: " + e.getMessage());
            }
        }
    }
}
