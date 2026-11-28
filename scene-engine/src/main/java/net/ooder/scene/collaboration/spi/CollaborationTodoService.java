package net.ooder.scene.collaboration.spi;

import net.ooder.scene.todo.TodoDTO;

import java.util.List;

/**
 * 协同专用 Todo 服务扩展接口 — 提供协同组查询和进度更新能力
 *
 * <p>TotoService 已有通用 CRUD，本接口补充协同场景专用方法：
 * 按协同组查询、进度更新、协同任务完成。</p>
 *
 * <h3>实现方式：</h3>
 * <p>由 ooder-pro 模块的 TodoServiceImpl 实现本接口（或通过适配器扩展）。
 * 在未实现前，使用 {@link NoOpCollaborationTodoService} 空桩。</p>
 *
 * <h3>协同组语义：</h3>
 * <ul>
 *   <li>会签场景：一个 collaborationGroupId 对应 N 个 Todo（N 个办理人各一个）</li>
 *   <li>或签场景：一个 collaborationGroupId 对应 N 个 Todo，任一完成则其他作废</li>
 *   <li>顺序场景：一个 collaborationGroupId 对应 N 个 Todo，按顺序激活</li>
 * </ul>
 *
 * @author SE Team
 * @version 1.0.0
 * @since 多机多人协同方案 v1.2 (P2.5 阶段 — 外部协作接口空桩)
 */
public interface CollaborationTodoService {

    /**
     * 按协同组查询所有 Todo
     *
     * @param collaborationGroupId 协同组ID
     * @return 同组所有 Todo 列表
     */
    List<TodoDTO> listByCollaborationGroupId(String collaborationGroupId);

    /**
     * 更新协同组进度
     *
     * @param todoId             待办ID
     * @param completedCount     已完成人数
     * @param totalCount         总人数
     */
    void updateCollaborationProgress(String todoId, int completedCount, int totalCount);

    /**
     * 完成协同任务并检查协同组是否全部完成
     *
     * @param todoId    待办ID
     * @param result    完成结果
     * @return 如果该协同组全部完成，返回 true
     */
    boolean completeCollaborationTask(String todoId, String result);

    /**
     * 取消协同组内未完成的任务（或签场景：一人完成则其他人作废）
     *
     * @param collaborationGroupId 协同组ID
     * @param excludeTodoId       排除的待办ID（完成者）
     * @return 被取消的待办数量
     */
    int cancelPendingInCollaborationGroup(String collaborationGroupId, String excludeTodoId);

    /**
     * 激活顺序办理的下一个任务
     *
     * @param collaborationGroupId 协同组ID
     * @param currentTodoId       当前完成的待办ID
     * @return 下一个激活的待办，如果没有下一个则返回 null
     */
    TodoDTO activateNextInSequence(String collaborationGroupId, String currentTodoId);
}
