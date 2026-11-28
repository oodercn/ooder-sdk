package net.ooder.scene.collaboration.spi;

import net.ooder.scene.todo.TodoDTO;
import net.ooder.scene.todo.TodoService;
import net.ooder.scene.todo.TodoStatus;
import net.ooder.scene.todo.persistence.TodoRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * CollaborationTodoService 真实实现 — 基于 TodoService + TodoRepository
 *
 * <p>替换 NoOpCollaborationTodoService 空桩，提供协同组任务的完整生命周期管理。</p>
 *
 * <h3>实现策略：</h3>
 * <ul>
 *   <li>listByCollaborationGroupId — 通过 TodoRepository.findAll() 按 collaborationGroupId 过滤</li>
 *   <li>updateCollaborationProgress — getTodo + setCollaborationCompleted + repository.save</li>
 *   <li>completeCollaborationTask — 调用 todoService.completeTodo，并检查协同组是否全部完成</li>
 *   <li>cancelPendingInCollaborationGroup — 遍历同组未完成任务，调用 cancelTodo</li>
 *   <li>activateNextInSequence — 从 metadata 读取 sequence，创建下一个办理人任务</li>
 * </ul>
 *
 * <p>使用 @Primary 覆盖 NoOpCollaborationTodoService 空桩，Spring 优先注入本实现。</p>
 *
 * @author SE Team
 * @version 1.1.0
 * @since 多机多人协同方案 v1.1（不留技术债版本）
 */
@Component
@Primary
public class CollaborationTodoServiceImpl implements CollaborationTodoService {

    private static final Logger log = LoggerFactory.getLogger(CollaborationTodoServiceImpl.class);

    private final TodoService todoService;
    private final TodoRepository todoRepository;

    @Autowired
    public CollaborationTodoServiceImpl(TodoService todoService, TodoRepository todoRepository) {
        this.todoService = todoService;
        this.todoRepository = todoRepository;
        log.info("[CollaborationTodoServiceImpl] Initialized with TodoService={} and TodoRepository={}",
            todoService != null ? todoService.getClass().getSimpleName() : "null",
            todoRepository != null ? todoRepository.getClass().getSimpleName() : "null");
    }

    @Override
    public List<TodoDTO> listByCollaborationGroupId(String collaborationGroupId) {
        if (collaborationGroupId == null || collaborationGroupId.isEmpty()) {
            return Collections.emptyList();
        }
        try {
            // 通过 TodoRepository.findAll() 按 collaborationGroupId 过滤
            List<TodoDTO> all = todoRepository.findAll();
            if (all == null || all.isEmpty()) {
                return Collections.emptyList();
            }
            List<TodoDTO> result = all.stream()
                .filter(t -> collaborationGroupId.equals(t.getCollaborationGroupId()))
                .collect(Collectors.toList());
            log.debug("[CollaborationTodoServiceImpl] listByCollaborationGroupId: group={}, found={}",
                collaborationGroupId, result.size());
            return result;
        } catch (Exception e) {
            log.error("[CollaborationTodoServiceImpl] listByCollaborationGroupId failed: group={}",
                collaborationGroupId, e);
            return Collections.emptyList();
        }
    }

    @Override
    public void updateCollaborationProgress(String todoId, int completedCount, int totalCount) {
        if (todoId == null) return;
        try {
            TodoDTO todo = todoService.getTodo(todoId);
            if (todo == null) {
                log.warn("[CollaborationTodoServiceImpl] updateProgress: todo not found, todoId={}", todoId);
                return;
            }
            todo.setCollaborationCompleted(completedCount);
            todo.setCollaborationTotal(totalCount);
            todoRepository.save(todo);
            log.info("[CollaborationTodoServiceImpl] Updated progress: todoId={}, {}/{}",
                todoId, completedCount, totalCount);
        } catch (Exception e) {
            log.error("[CollaborationTodoServiceImpl] updateCollaborationProgress failed: todoId={}",
                todoId, e);
        }
    }

    @Override
    public boolean completeCollaborationTask(String todoId, String result) {
        if (todoId == null) return false;
        try {
            TodoDTO todo = todoService.getTodo(todoId);
            if (todo == null) {
                log.warn("[CollaborationTodoServiceImpl] completeTask: todo not found, todoId={}", todoId);
                return false;
            }

            // 调用 TodoService 完成任务（使用 system 用户作为协同回调者）
            boolean completed = todoService.completeTodo("system", todoId);
            if (!completed) {
                log.warn("[CollaborationTodoServiceImpl] completeTodo failed: todoId={}", todoId);
                return false;
            }

            // 将结果写入 metadata
            if (result != null) {
                Map<String, Object> metadata = todo.getMetadata();
                if (metadata != null) {
                    metadata.put("result", result);
                    metadata.put("completedAt", System.currentTimeMillis());
                    todoRepository.save(todo);
                }
            }

            // 检查协同组是否全部完成
            String groupId = todo.getCollaborationGroupId();
            if (groupId != null && !groupId.isEmpty()) {
                int total = todo.getCollaborationTotal() != null ? todo.getCollaborationTotal() : 1;
                List<TodoDTO> groupTodos = listByCollaborationGroupId(groupId);
                long completedCount = groupTodos.stream()
                    .filter(t -> t.getStatus() == TodoStatus.COMPLETED)
                    .count();

                boolean groupComplete = completedCount >= total;
                log.info("[CollaborationTodoServiceImpl] Task completed: todoId={}, group={}/{}/{}, groupComplete={}",
                    todoId, completedCount, total, groupId, groupComplete);

                // 更新同组所有任务的进度
                for (TodoDTO t : groupTodos) {
                    if (t.getStatus() != TodoStatus.COMPLETED && t.getStatus() != TodoStatus.CANCELLED) {
                        t.setCollaborationCompleted((int) completedCount);
                        todoRepository.save(t);
                    }
                }
                return groupComplete;
            }

            return true;
        } catch (Exception e) {
            log.error("[CollaborationTodoServiceImpl] completeCollaborationTask failed: todoId={}",
                todoId, e);
            return false;
        }
    }

    @Override
    public int cancelPendingInCollaborationGroup(String collaborationGroupId, String excludeTodoId) {
        if (collaborationGroupId == null || collaborationGroupId.isEmpty()) {
            return 0;
        }
        try {
            List<TodoDTO> groupTodos = listByCollaborationGroupId(collaborationGroupId);
            int cancelled = 0;
            for (TodoDTO t : groupTodos) {
                if (excludeTodoId != null && excludeTodoId.equals(t.getId())) {
                    continue;
                }
                if (t.getStatus() == TodoStatus.COMPLETED || t.getStatus() == TodoStatus.CANCELLED) {
                    continue;
                }
                boolean ok = todoService.cancelTodo(t.getId(), "Collaboration group completed by other member");
                if (ok) {
                    cancelled++;
                }
            }
            log.info("[CollaborationTodoServiceImpl] Cancelled {} pending todos in group {} (exclude={})",
                cancelled, collaborationGroupId, excludeTodoId);
            return cancelled;
        } catch (Exception e) {
            log.error("[CollaborationTodoServiceImpl] cancelPendingInCollaborationGroup failed: group={}",
                collaborationGroupId, e);
            return 0;
        }
    }

    @Override
    public TodoDTO activateNextInSequence(String collaborationGroupId, String currentTodoId) {
        if (collaborationGroupId == null || currentTodoId == null) {
            return null;
        }
        try {
            TodoDTO currentTodo = todoService.getTodo(currentTodoId);
            if (currentTodo == null) {
                log.warn("[CollaborationTodoServiceImpl] activateNext: current todo not found, todoId={}", currentTodoId);
                return null;
            }

            Map<String, Object> metadata = currentTodo.getMetadata();
            if (metadata == null) {
                log.warn("[CollaborationTodoServiceImpl] activateNext: no metadata in todo, todoId={}", currentTodoId);
                return null;
            }

            // 从 metadata 读取 sequence 和 currentIndex
            Object seqObj = metadata.get("sequence");
            Object currentIdxObj = metadata.get("currentIndex");
            Object totalStepsObj = metadata.get("totalSteps");

            if (!(seqObj instanceof List) || !(currentIdxObj instanceof Integer)) {
                log.warn("[CollaborationTodoServiceImpl] activateNext: invalid sequence metadata, todoId={}", currentTodoId);
                return null;
            }

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> sequence = (List<Map<String, Object>>) seqObj;
            int currentIdx = (Integer) currentIdxObj;
            int nextIdx = currentIdx + 1;

            if (nextIdx >= sequence.size()) {
                log.info("[CollaborationTodoServiceImpl] activateNext: sequence exhausted, group={}", collaborationGroupId);
                return null;  // 全部完成
            }

            Map<String, Object> nextAssignee = sequence.get(nextIdx);
            String type = (String) nextAssignee.get("type");
            String id = (String) nextAssignee.get("id");
            String name = (String) nextAssignee.get("name");

            // 创建下一个任务
            TodoDTO nextTodo = TodoDTO.builder()
                .type(currentTodo.getType())
                .title(currentTodo.getTitle())
                .description(currentTodo.getDescription())
                .sceneGroupId(currentTodo.getSceneGroupId())
                .toUserId("USER".equals(type) ? id : null)
                .assigneeId(id)
                .assigneeType(type)
                .assigneeRole(currentTodo.getAssigneeRole())
                .priority(currentTodo.getPriority())
                .status("USER".equals(type) ? TodoStatus.ASSIGNED : TodoStatus.IN_PROGRESS)
                .build();
            nextTodo.setCollaborationGroupId(collaborationGroupId);
            nextTodo.setCollaborationTotal(sequence.size());
            nextTodo.setCollaborationCompleted(nextIdx);
            nextTodo.setDelegateStrategy("SEQUENTIAL");

            // 复制 metadata 并更新 currentIndex
            Map<String, Object> nextMetadata = new java.util.HashMap<>(metadata);
            nextMetadata.put("currentIndex", nextIdx);
            nextMetadata.put("activatedAt", System.currentTimeMillis());
            nextTodo.setMetadata(nextMetadata);

            if (currentTodo.getAssigneeEndpoint() != null) {
                nextTodo.setAssigneeEndpoint(currentTodo.getAssigneeEndpoint());
            }
            if (currentTodo.getAssigneeProtocol() != null) {
                nextTodo.setAssigneeProtocol(currentTodo.getAssigneeProtocol());
            }

            TodoDTO created = todoService.createTodo(nextTodo);
            log.info("[CollaborationTodoServiceImpl] Activated next sequential task: group={}, idx={}/{}, todoId={}, assignee={}({})",
                collaborationGroupId, nextIdx + 1, sequence.size(), created.getId(), id, type);
            return created;
        } catch (Exception e) {
            log.error("[CollaborationTodoServiceImpl] activateNextInSequence failed: group={}, current={}",
                collaborationGroupId, currentTodoId, e);
            return null;
        }
    }
}
