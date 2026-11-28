package net.ooder.scene.action.builtin;

import net.ooder.scene.action.ActionContext;
import net.ooder.scene.action.ActionExecutor;
import net.ooder.scene.action.ActionResult;
import net.ooder.scene.skill.unit.action.UnifiedAction;
import net.ooder.scene.core.PageResult;
import net.ooder.scene.todo.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.*;

/**
 * Todo管理 UnifiedAction 实现
 *
 * <p>提供工作模式下的待办任务 CRUD 操作，
 * 每个操作通过 requiredRole 字段声明所需角色。</p>
 *
 * <p>已迁移至 {@link TodoService} + {@link TodoDTO} 体系，
 * 原SceneTodoService + TodoItem已废弃。</p>
 */
// ★ S3 二期 二-2：@Lazy(false) 强制提前初始化 —— 否则宿主 lazy-init 下本类无注入点不被实例化，
//   @PostConstruct 不执行 → ActionExecutorImpl 动作注册表恒空（同 NlpSkillRegistry 既有先例）
@Component
@Lazy(false)
public class TodoActions {

    private static final Logger log = LoggerFactory.getLogger(TodoActions.class);

    @Autowired
    private TodoService todoService;

    @Autowired
    private ActionExecutor actionExecutor;

    @PostConstruct
    public void init() {
        log.info("[TodoActions] 注册待办管理动作...");
        actionExecutor.registerAction(new CreateTodoAction(todoService));
        actionExecutor.registerAction(new ListTodoAction(todoService));
        actionExecutor.registerAction(new AssignTodoAction(todoService));
        actionExecutor.registerAction(new AcceptTodoAction(todoService));
        actionExecutor.registerAction(new RejectTodoAction(todoService));
        actionExecutor.registerAction(new ApproveTodoAction(todoService));
        actionExecutor.registerAction(new CompleteTodoAction(todoService));
        actionExecutor.registerAction(new CancelTodoAction(todoService));
        log.info("[TodoActions] 已注册 {} 个待办管理动作", 8);
    }

    // ========== CreateTodoAction ==========

    public static class CreateTodoAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(CreateTodoAction.class);
        private final TodoService todoService;

        public CreateTodoAction(TodoService todoService) {
            this.todoService = todoService;
        }

        @Override
        public String getActionId() {
            return "todo.create";
        }

        @Override
        public String getDescription() {
            return "创建待办任务，需要EMPLOYEE及以上角色";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("sceneGroupId", Map.of("type", "string", "description", "场景组ID"));
            properties.put("title", Map.of("type", "string", "description", "待办标题"));
            properties.put("description", Map.of("type", "string", "description", "待办描述"));
            properties.put("priority", Map.of("type", "integer", "description", "优先级1-10，默认5"));
            schema.put("properties", properties);
            schema.put("required", List.of("sceneGroupId", "title"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return "EMPLOYEE";
        }

        @Override
        public String getCategory() {
            return "todo";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[CreateTodoAction] 执行创建待办...");
            Map<String, Object> params = context.getParams();
            String sceneGroupId = (String) params.get("sceneGroupId");
            String title = (String) params.get("title");
            String description = (String) params.getOrDefault("description", "");
            int priority = params.containsKey("priority") ?
                ((Number) params.get("priority")).intValue() : 5;

            if (sceneGroupId == null || title == null || title.isEmpty()) {
                return ActionResult.failure("缺少必要参数: sceneGroupId, title");
            }

            try {
                TodoDTO todo = TodoDTO.builder()
                    .sceneGroupId(sceneGroupId)
                    .title(title)
                    .description(description)
                    .priority(priority >= 7 ? "HIGH" : priority >= 4 ? "MEDIUM" : "LOW")
                    .fromUserId(context.getUserId())
                    .toUserId(context.getUserId())
                    .build();

                TodoDTO created = todoService.createTodo(todo);
                log.info("[CreateTodoAction] 待办创建成功: todoId={}", created.getId());
                return ActionResult.success("待办创建成功", dtoToMap(created));
            } catch (Exception e) {
                log.error("[CreateTodoAction] 待办创建失败", e);
                return ActionResult.failure("创建失败: " + e.getMessage());
            }
        }
    }

    // ========== ListTodoAction ==========

    public static class ListTodoAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(ListTodoAction.class);
        private final TodoService todoService;

        public ListTodoAction(TodoService todoService) {
            this.todoService = todoService;
        }

        @Override
        public String getActionId() {
            return "todo.list";
        }

        @Override
        public String getDescription() {
            return "查看待办任务列表，所有角色可访问";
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
            return "todo";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[ListTodoAction] 执行查看待办列表...");
            Map<String, Object> params = context.getParams();
            String sceneGroupId = (String) params.get("sceneGroupId");

            if (sceneGroupId == null || sceneGroupId.isEmpty()) {
                return ActionResult.failure("缺少必要参数: sceneGroupId");
            }

            try {
                TodoQuery query = new TodoQuery();
                query.setSceneGroupId(sceneGroupId);
                query.setPageSize(1000);
                PageResult<TodoDTO> pageResult = todoService.listSceneGroupTodos(sceneGroupId, query);
                List<TodoDTO> todos = pageResult.getItems();

                List<Map<String, Object>> result = new ArrayList<>();
                for (TodoDTO dto : todos) {
                    result.add(dtoToMap(dto));
                }

                Map<String, Object> data = new LinkedHashMap<>();
                data.put("todos", result);
                data.put("total", result.size());
                return ActionResult.success(data);
            } catch (Exception e) {
                log.error("[ListTodoAction] 查询失败", e);
                return ActionResult.failure("查询失败: " + e.getMessage());
            }
        }
    }

    // ========== AssignTodoAction ==========

    public static class AssignTodoAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(AssignTodoAction.class);
        private final TodoService todoService;

        public AssignTodoAction(TodoService todoService) {
            this.todoService = todoService;
        }

        @Override
        public String getActionId() {
            return "todo.assign";
        }

        @Override
        public String getDescription() {
            return "分配待办任务给指定成员，需要COORDINATOR及以上角色";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("todoId", Map.of("type", "string", "description", "待办ID"));
            properties.put("assigneeId", Map.of("type", "string", "description", "被分配者ID"));
            properties.put("assigneeRole", Map.of("type", "string", "description", "被分配者角色，默认EMPLOYEE"));
            schema.put("properties", properties);
            schema.put("required", List.of("todoId", "assigneeId"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return "COORDINATOR";
        }

        @Override
        public String getCategory() {
            return "todo";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[AssignTodoAction] 执行分配待办...");
            Map<String, Object> params = context.getParams();
            String todoId = (String) params.get("todoId");
            String assigneeId = (String) params.get("assigneeId");
            String roleStr = (String) params.getOrDefault("assigneeRole", "EMPLOYEE");

            if (todoId == null || assigneeId == null) {
                return ActionResult.failure("缺少必要参数: todoId, assigneeId");
            }

            try {
                TodoDTO todo = todoService.getTodo(todoId);
                if (todo == null) {
                    return ActionResult.failure("分配失败：待办不存在");
                }
                if (todo.getStatus() != TodoStatus.CREATED && todo.getStatus() != TodoStatus.ASSIGNED) {
                    return ActionResult.failure("分配失败：待办状态不允许分配");
                }

                todo.setToUserId(assigneeId);
                todo.setAssigneeId(assigneeId);
                todo.setAssigneeRole(roleStr.toUpperCase());
                todo.setStatus(TodoStatus.ASSIGNED);
                todoService.createTodo(todo); // save

                log.info("[AssignTodoAction] 待办分配成功: todoId={}, assigneeId={}", todoId, assigneeId);
                return ActionResult.success("分配成功", dtoToMap(todo));
            } catch (Exception e) {
                log.error("[AssignTodoAction] 分配失败", e);
                return ActionResult.failure("分配失败: " + e.getMessage());
            }
        }
    }

    // ========== CompleteTodoAction ==========

    public static class CompleteTodoAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(CompleteTodoAction.class);
        private final TodoService todoService;

        public CompleteTodoAction(TodoService todoService) {
            this.todoService = todoService;
        }

        @Override
        public String getActionId() {
            return "todo.complete";
        }

        @Override
        public String getDescription() {
            return "完成待办任务，需要EMPLOYEE及以上角色";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("todoId", Map.of("type", "string", "description", "待办ID"));
            properties.put("result", Map.of("type", "string", "description", "结果描述"));
            schema.put("properties", properties);
            schema.put("required", List.of("todoId"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return "EMPLOYEE";
        }

        @Override
        public String getCategory() {
            return "todo";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[CompleteTodoAction] 执行完成待办...");
            Map<String, Object> params = context.getParams();
            String todoId = (String) params.get("todoId");
            String result = (String) params.getOrDefault("result", "");

            if (todoId == null || todoId.isEmpty()) {
                return ActionResult.failure("缺少必要参数: todoId");
            }

            try {
                boolean ok = todoService.completeTodo(context.getUserId(), todoId);
                if (!ok) {
                    return ActionResult.failure("完成失败：待办不存在或状态不允许完成");
                }
                TodoDTO todo = todoService.getTodo(todoId);
                if (result != null && !result.isEmpty() && todo != null) {
                    todo.setResult(result);
                    todoService.createTodo(todo); // save result
                }
                log.info("[CompleteTodoAction] 待办完成成功: todoId={}", todoId);
                return ActionResult.success("完成成功", dtoToMap(todo));
            } catch (Exception e) {
                log.error("[CompleteTodoAction] 完成失败", e);
                return ActionResult.failure("完成失败: " + e.getMessage());
            }
        }
    }

    // ========== AcceptTodoAction ==========

    public static class AcceptTodoAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(AcceptTodoAction.class);
        private final TodoService todoService;

        public AcceptTodoAction(TodoService todoService) {
            this.todoService = todoService;
        }

        @Override
        public String getActionId() {
            return "todo.accept";
        }

        @Override
        public String getDescription() {
            return "接受待办任务，需要EMPLOYEE及以上角色";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("todoId", Map.of("type", "string", "description", "待办ID"));
            schema.put("properties", properties);
            schema.put("required", List.of("todoId"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return "EMPLOYEE";
        }

        @Override
        public String getCategory() {
            return "todo";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[AcceptTodoAction] 执行接受待办...");
            Map<String, Object> params = context.getParams();
            String todoId = (String) params.get("todoId");

            if (todoId == null || todoId.isEmpty()) {
                return ActionResult.failure("缺少必要参数: todoId");
            }

            try {
                boolean ok = todoService.acceptTodo(context.getUserId(), todoId);
                if (!ok) {
                    return ActionResult.failure("接受失败：待办不存在或状态不允许接受");
                }
                log.info("[AcceptTodoAction] 待办接受成功: todoId={}", todoId);
                return ActionResult.success("接受成功", dtoToMap(todoService.getTodo(todoId)));
            } catch (Exception e) {
                log.error("[AcceptTodoAction] 接受失败", e);
                return ActionResult.failure("接受失败: " + e.getMessage());
            }
        }
    }

    // ========== RejectTodoAction ==========

    public static class RejectTodoAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(RejectTodoAction.class);
        private final TodoService todoService;

        public RejectTodoAction(TodoService todoService) {
            this.todoService = todoService;
        }

        @Override
        public String getActionId() {
            return "todo.reject";
        }

        @Override
        public String getDescription() {
            return "拒绝待办任务，需要EMPLOYEE及以上角色";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("todoId", Map.of("type", "string", "description", "待办ID"));
            properties.put("reason", Map.of("type", "string", "description", "拒绝原因"));
            schema.put("properties", properties);
            schema.put("required", List.of("todoId"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return "EMPLOYEE";
        }

        @Override
        public String getCategory() {
            return "todo";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[RejectTodoAction] 执行拒绝待办...");
            Map<String, Object> params = context.getParams();
            String todoId = (String) params.get("todoId");
            String reason = (String) params.getOrDefault("reason", "");

            if (todoId == null || todoId.isEmpty()) {
                return ActionResult.failure("缺少必要参数: todoId");
            }

            try {
                boolean ok = todoService.rejectTodo(context.getUserId(), todoId);
                if (!ok) {
                    return ActionResult.failure("拒绝失败：待办不存在或状态不允许拒绝");
                }
                TodoDTO todo = todoService.getTodo(todoId);
                if (todo != null && reason != null && !reason.isEmpty()) {
                    todo.setResult("拒绝原因: " + reason);
                    todoService.createTodo(todo);
                }
                log.info("[RejectTodoAction] 待办拒绝成功: todoId={}", todoId);
                return ActionResult.success("拒绝成功", dtoToMap(todo));
            } catch (Exception e) {
                log.error("[RejectTodoAction] 拒绝失败", e);
                return ActionResult.failure("拒绝失败: " + e.getMessage());
            }
        }
    }

    // ========== ApproveTodoAction ==========

    public static class ApproveTodoAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(ApproveTodoAction.class);
        private final TodoService todoService;

        public ApproveTodoAction(TodoService todoService) {
            this.todoService = todoService;
        }

        @Override
        public String getActionId() {
            return "todo.approve";
        }

        @Override
        public String getDescription() {
            return "审批通过待办任务，需要MANAGER及以上角色";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("todoId", Map.of("type", "string", "description", "待办ID"));
            schema.put("properties", properties);
            schema.put("required", List.of("todoId"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return "MANAGER";
        }

        @Override
        public String getCategory() {
            return "todo";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[ApproveTodoAction] 执行审批待办（approve在服务层等价于accept，角色权限通过requiredRole=MANAGER保障）...");
            Map<String, Object> params = context.getParams();
            String todoId = (String) params.get("todoId");

            if (todoId == null || todoId.isEmpty()) {
                return ActionResult.failure("缺少必要参数: todoId");
            }

            try {
                boolean ok = todoService.acceptTodo(context.getUserId(), todoId);
                if (!ok) {
                    return ActionResult.failure("审批失败：待办不存在或状态不允许审批");
                }
                log.info("[ApproveTodoAction] 待办审批成功: todoId={}", todoId);
                return ActionResult.success("审批成功", dtoToMap(todoService.getTodo(todoId)));
            } catch (Exception e) {
                log.error("[ApproveTodoAction] 审批失败", e);
                return ActionResult.failure("审批失败: " + e.getMessage());
            }
        }
    }

    // ========== CancelTodoAction ==========

    public static class CancelTodoAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(CancelTodoAction.class);
        private final TodoService todoService;

        public CancelTodoAction(TodoService todoService) {
            this.todoService = todoService;
        }

        @Override
        public String getActionId() {
            return "todo.cancel";
        }

        @Override
        public String getDescription() {
            return "取消待办任务，需要MANAGER及以上角色";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("todoId", Map.of("type", "string", "description", "待办ID"));
            properties.put("reason", Map.of("type", "string", "description", "取消原因"));
            schema.put("properties", properties);
            schema.put("required", List.of("todoId"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return "MANAGER";
        }

        @Override
        public String getCategory() {
            return "todo";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[CancelTodoAction] 执行取消待办...");
            Map<String, Object> params = context.getParams();
            String todoId = (String) params.get("todoId");
            String reason = (String) params.getOrDefault("reason", "");

            if (todoId == null || todoId.isEmpty()) {
                return ActionResult.failure("缺少必要参数: todoId");
            }

            try {
                boolean ok = todoService.cancelTodo(todoId, reason);
                if (!ok) {
                    return ActionResult.failure("取消失败：待办不存在或状态不允许取消");
                }
                log.info("[CancelTodoAction] 待办取消成功: todoId={}", todoId);
                return ActionResult.success("取消成功", dtoToMap(todoService.getTodo(todoId)));
            } catch (Exception e) {
                log.error("[CancelTodoAction] 取消失败", e);
                return ActionResult.failure("取消失败: " + e.getMessage());
            }
        }
    }

    // ========== 内部辅助方法 ==========

    private static Map<String, Object> dtoToMap(TodoDTO todo) {
        if (todo == null) return Collections.emptyMap();
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("todoId", todo.getId());
        map.put("title", todo.getTitle());
        map.put("description", todo.getDescription());
        map.put("status", todo.getStatus() != null ? todo.getStatus().name() : null);
        map.put("priority", todo.getPriority());
        map.put("assigneeId", todo.getAssigneeId() != null ? todo.getAssigneeId() : todo.getToUserId());
        map.put("assigneeRole", todo.getAssigneeRole());
        map.put("createdAt", todo.getCreateTime());
        map.put("sceneGroupId", todo.getSceneGroupId());
        if (todo.getStatus() != null && todo.getStatus().isTerminal()) {
            map.put("completedAt", todo.getCompletedTime());
            map.put("completedBy", todo.getCompletedBy());
            map.put("result", todo.getResult());
        }
        return map;
    }
}
