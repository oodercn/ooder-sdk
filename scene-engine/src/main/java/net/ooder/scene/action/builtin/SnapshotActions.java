package net.ooder.scene.action.builtin;

import net.ooder.scene.action.ActionContext;
import net.ooder.scene.action.ActionExecutor;
import net.ooder.scene.action.ActionResult;
import net.ooder.scene.skill.unit.action.UnifiedAction;
import net.ooder.scene.snapshot.SceneSnapshot;
import net.ooder.scene.snapshot.SceneSnapshotManager;
import net.ooder.scene.snapshot.SnapshotTrigger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Snapshot管理 UnifiedAction 实现
 *
 * <p>提供工作模式下的场景快照 CRUD 操作，
 * 支持创建、恢复、查看和详情获取。</p>
 */
// ★ S3 二期 二-2：@Lazy(false) 强制提前初始化 —— 否则 lazy-init 下 @PostConstruct 不执行，
//   ActionExecutorImpl 动作注册表恒空（同 NlpSkillRegistry 既有先例）
@Component
@Lazy(false)
public class SnapshotActions {

    private static final Logger log = LoggerFactory.getLogger(SnapshotActions.class);

    @Autowired
    private SceneSnapshotManager snapshotManager;

    @Autowired
    private ActionExecutor actionExecutor;

    @PostConstruct
    public void init() {
        log.info("[SnapshotActions] 注册快照管理动作...");
        actionExecutor.registerAction(new ListSnapshotAction(snapshotManager));
        actionExecutor.registerAction(new CreateSnapshotAction(snapshotManager));
        actionExecutor.registerAction(new RestoreSnapshotAction(snapshotManager));
        actionExecutor.registerAction(new DetailSnapshotAction(snapshotManager));
        log.info("[SnapshotActions] 已注册 {} 个快照管理动作", 4);
    }

    // ========== ListSnapshotAction ==========

    public static class ListSnapshotAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(ListSnapshotAction.class);
        private final SceneSnapshotManager snapshotManager;

        public ListSnapshotAction(SceneSnapshotManager snapshotManager) {
            this.snapshotManager = snapshotManager;
        }

        @Override
        public String getActionId() {
            return "snapshot.list";
        }

        @Override
        public String getDescription() {
            return "列出场景组的所有快照，所有角色可访问";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("sceneGroupId", Map.of("type", "string", "description", "场景组ID"));
            properties.put("activeOnly", Map.of("type", "boolean", "description", "仅活跃快照，默认false"));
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
            return "snapshot";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[ListSnapshotAction] 执行列出快照...");
            Map<String, Object> params = context.getParams();
            String sceneGroupId = (String) params.get("sceneGroupId");
            Boolean activeOnly = (Boolean) params.getOrDefault("activeOnly", false);

            if (sceneGroupId == null || sceneGroupId.isEmpty()) {
                return ActionResult.failure("缺少必要参数: sceneGroupId");
            }

            try {
                List<SceneSnapshot> snapshots = Boolean.TRUE.equals(activeOnly)
                    ? snapshotManager.listActiveSnapshots(sceneGroupId)
                    : snapshotManager.listSnapshots(sceneGroupId);

                List<Map<String, Object>> result = new ArrayList<>();
                for (SceneSnapshot snap : snapshots) {
                    result.add(snapshotToSummaryMap(snap));
                }

                Map<String, Object> data = new LinkedHashMap<>();
                data.put("snapshots", result);
                data.put("total", result.size());
                data.put("totalCount", snapshotManager.getSnapshotCount(sceneGroupId));
                return ActionResult.success(data);
            } catch (Exception e) {
                log.error("[ListSnapshotAction] 查询失败", e);
                return ActionResult.failure("查询失败: " + e.getMessage());
            }
        }
    }

    // ========== CreateSnapshotAction ==========

    public static class CreateSnapshotAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(CreateSnapshotAction.class);
        private final SceneSnapshotManager snapshotManager;

        public CreateSnapshotAction(SceneSnapshotManager snapshotManager) {
            this.snapshotManager = snapshotManager;
        }

        @Override
        public String getActionId() {
            return "snapshot.create";
        }

        @Override
        public String getDescription() {
            return "创建场景快照，需要MANAGER及以上角色";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("sceneGroupId", Map.of("type", "string", "description", "场景组ID"));
            properties.put("name", Map.of("type", "string", "description", "快照名称"));
            properties.put("description", Map.of("type", "string", "description", "快照描述"));
            properties.put("trigger", Map.of("type", "string", "description", "触发方式，默认MANUAL"));
            schema.put("properties", properties);
            schema.put("required", List.of("sceneGroupId", "name"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return "MANAGER";
        }

        @Override
        public String getCategory() {
            return "snapshot";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[CreateSnapshotAction] 执行创建快照...");
            Map<String, Object> params = context.getParams();
            String sceneGroupId = (String) params.get("sceneGroupId");
            String name = (String) params.get("name");
            String description = (String) params.getOrDefault("description", "");
            String triggerStr = (String) params.getOrDefault("trigger", "MANUAL");

            if (sceneGroupId == null || name == null || name.isEmpty()) {
                return ActionResult.failure("缺少必要参数: sceneGroupId, name");
            }

            try {
                SnapshotTrigger trigger = SnapshotTrigger.valueOf(triggerStr.toUpperCase());
                SceneSnapshot snapshot = snapshotManager.createSnapshot(
                    sceneGroupId, name, description, trigger);
                log.info("[CreateSnapshotAction] 快照创建成功: snapshotId={}", snapshot.getSnapshotId());
                return ActionResult.success("快照创建成功", snapshotToDetailMap(snapshot));
            } catch (Exception e) {
                log.error("[CreateSnapshotAction] 创建失败", e);
                return ActionResult.failure("创建失败: " + e.getMessage());
            }
        }
    }

    // ========== RestoreSnapshotAction ==========

    public static class RestoreSnapshotAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(RestoreSnapshotAction.class);
        private final SceneSnapshotManager snapshotManager;

        public RestoreSnapshotAction(SceneSnapshotManager snapshotManager) {
            this.snapshotManager = snapshotManager;
        }

        @Override
        public String getActionId() {
            return "snapshot.restore";
        }

        @Override
        public String getDescription() {
            return "恢复场景快照（高危操作），需要OWNER角色";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("sceneGroupId", Map.of("type", "string", "description", "场景组ID"));
            properties.put("snapshotId", Map.of("type", "string", "description", "快照ID"));
            schema.put("properties", properties);
            schema.put("required", List.of("sceneGroupId", "snapshotId"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return "OWNER";
        }

        @Override
        public String getCategory() {
            return "snapshot";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.warn("[RestoreSnapshotAction] 执行恢复快照（高危操作）...");
            Map<String, Object> params = context.getParams();
            String sceneGroupId = (String) params.get("sceneGroupId");
            String snapshotId = (String) params.get("snapshotId");

            if (sceneGroupId == null || snapshotId == null) {
                return ActionResult.failure("缺少必要参数: sceneGroupId, snapshotId");
            }

            try {
                boolean restored = snapshotManager.restoreSnapshot(sceneGroupId, snapshotId);
                if (!restored) {
                    return ActionResult.failure("恢复失败：快照不存在或状态不允许恢复");
                }
                log.warn("[RestoreSnapshotAction] 快照恢复成功: snapshotId={}, operator={}",
                    snapshotId, context.getUserId());

                Map<String, Object> data = new LinkedHashMap<>();
                data.put("restored", true);
                data.put("snapshotId", snapshotId);
                data.put("operatorId", context.getUserId());
                data.put("restoreTime", System.currentTimeMillis());
                return ActionResult.success("快照恢复成功", data);
            } catch (Exception e) {
                log.error("[RestoreSnapshotAction] 恢复失败", e);
                return ActionResult.failure("恢复失败: " + e.getMessage());
            }
        }
    }

    // ========== DetailSnapshotAction ==========

    public static class DetailSnapshotAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(DetailSnapshotAction.class);
        private final SceneSnapshotManager snapshotManager;

        public DetailSnapshotAction(SceneSnapshotManager snapshotManager) {
            this.snapshotManager = snapshotManager;
        }

        @Override
        public String getActionId() {
            return "snapshot.detail";
        }

        @Override
        public String getDescription() {
            return "查看快照详情，所有角色可访问";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("sceneGroupId", Map.of("type", "string", "description", "场景组ID"));
            properties.put("snapshotId", Map.of("type", "string", "description", "快照ID"));
            schema.put("properties", properties);
            schema.put("required", List.of("sceneGroupId", "snapshotId"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return null;
        }

        @Override
        public String getCategory() {
            return "snapshot";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[DetailSnapshotAction] 执行查看快照详情...");
            Map<String, Object> params = context.getParams();
            String sceneGroupId = (String) params.get("sceneGroupId");
            String snapshotId = (String) params.get("snapshotId");

            if (sceneGroupId == null || snapshotId == null) {
                return ActionResult.failure("缺少必要参数: sceneGroupId, snapshotId");
            }

            try {
                SceneSnapshot snapshot = snapshotManager.getSnapshot(sceneGroupId, snapshotId);
                if (snapshot == null) {
                    return ActionResult.failure("快照不存在: " + snapshotId);
                }
                return ActionResult.success(snapshotToDetailMap(snapshot));
            } catch (Exception e) {
                log.error("[DetailSnapshotAction] 查询失败", e);
                return ActionResult.failure("查询失败: " + e.getMessage());
            }
        }
    }

    // ========== 内部辅助方法 ==========

    private static final DateTimeFormatter DT_FMT =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static Map<String, Object> snapshotToSummaryMap(SceneSnapshot snap) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("snapshotId", snap.getSnapshotId());
        map.put("name", snap.getName());
        map.put("status", snap.getStatus() != null ? snap.getStatus().name() : "UNKNOWN");
        map.put("createTime",
            snap.getCreateTime() != null ? snap.getCreateTime().format(DT_FMT) : null);
        map.put("creatorId", snap.getCreatorId());
        return map;
    }

    private static Map<String, Object> snapshotToDetailMap(SceneSnapshot snap) {
        Map<String, Object> map = snapshotToSummaryMap(snap);
        map.put("description", snap.getDescription());
        map.put("size", snap.getSize());
        map.put("triggerType",
            snap.getTriggerType() != null ? snap.getTriggerType().name() : null);
        return map;
    }
}
