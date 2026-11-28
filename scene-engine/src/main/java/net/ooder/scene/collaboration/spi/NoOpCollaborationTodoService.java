package net.ooder.scene.collaboration.spi;

import net.ooder.scene.todo.TodoDTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;

/**
 * CollaborationTodoService 空桩实现 — 协同专用 Todo 服务扩展的默认实现
 *
 * <p>当 ooder-pro 的 TodoServiceImpl 尚未实现 CollaborationTodoService 接口时，
 * 使用本空桩。所有方法返回空数据或 false，记录 WARN 日志。</p>
 *
 * <h3>替换为真实实现：</h3>
 * <ol>
 *   <li>让 TodoServiceImpl 实现 CollaborationTodoService 接口</li>
 *   <li>或创建 CollaborationTodoServiceImpl 适配器，委托给 TodoService</li>
 *   <li>用 @Primary 覆盖本空桩</li>
 * </ol>
 *
 * @author SE Team
 * @version 1.0.0
 */
@Component
public class NoOpCollaborationTodoService implements CollaborationTodoService {

    private static final Logger log = LoggerFactory.getLogger(NoOpCollaborationTodoService.class);

    @Override
    public List<TodoDTO> listByCollaborationGroupId(String collaborationGroupId) {
        log.warn("[NoOpCollaborationTodoService] STUB listByCollaborationGroupId: {} (returns empty)", collaborationGroupId);
        return Collections.emptyList();
    }

    @Override
    public void updateCollaborationProgress(String todoId, int completedCount, int totalCount) {
        log.warn("[NoOpCollaborationTodoService] STUB updateCollaborationProgress: todo={}, {}/{} (no actual update)",
            todoId, completedCount, totalCount);
    }

    @Override
    public boolean completeCollaborationTask(String todoId, String result) {
        log.warn("[NoOpCollaborationTodoService] STUB completeCollaborationTask: todo={} (returns false, group not complete)", todoId);
        return false;
    }

    @Override
    public int cancelPendingInCollaborationGroup(String collaborationGroupId, String excludeTodoId) {
        log.warn("[NoOpCollaborationTodoService] STUB cancelPendingInCollaborationGroup: group={}, exclude={} (returns 0)",
            collaborationGroupId, excludeTodoId);
        return 0;
    }

    @Override
    public TodoDTO activateNextInSequence(String collaborationGroupId, String currentTodoId) {
        log.warn("[NoOpCollaborationTodoService] STUB activateNextInSequence: group={}, current={} (returns null)",
            collaborationGroupId, currentTodoId);
        return null;
    }
}
