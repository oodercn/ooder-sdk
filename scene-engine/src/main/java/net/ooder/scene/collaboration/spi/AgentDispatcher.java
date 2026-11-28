package net.ooder.scene.collaboration.spi;

import net.ooder.scene.collaboration.UnifiedCollaborationService.AssigneeInfo;
import net.ooder.scene.todo.TodoDTO;

import java.util.Map;

/**
 * Agent 任务调度器 SPI — 将协同任务派发到远程 Agent 执行
 *
 * <p>本接口属于协同方案的外部协作接口，由具备远程 Agent 通讯能力的模块实现
 * （如 McpAgentNode / A2AProtocolService 的适配层）。当前真实实现为
 * {@link A2ABasedAgentDispatcher}（基于 L2 A2A 协议派发）。</p>
 *
 * <h3>调用时机：</h3>
 * <ul>
 *   <li>{@link net.ooder.scene.collaboration.UnifiedCollaborationService#createCollaborationTask}
 *       在创建 AGENT 类型任务后，调用 {@link #dispatchTask} 派发到远程 Agent</li>
 *   <li>远程 Agent 执行完成后，通过回调接口更新 Todo 状态</li>
 * </ul>
 *
 * <h3>实现要求：</h3>
 * <ul>
 *   <li>实现应为 Spring @Component，通过 @Autowired 注入到 UnifiedCollaborationService</li>
 *   <li>dispatchTask 应异步执行，立即返回远程任务ID，不阻塞主流程</li>
 *   <li>需处理网络异常、超时、重试等场景</li>
 * </ul>
 *
 * @author SE Team
 * @version 1.0.0
 * @since 多机多人协同方案 v1.2 (P2.5 阶段 — 外部协作接口空桩)
 */
public interface AgentDispatcher {

    /**
     * 派发任务到远程 Agent
     *
     * @param agent 目标 Agent 信息（含 endpoint/protocol/auth）
     * @param task  待办任务（含 title/description/metadata）
     * @return 远程任务ID（用于后续状态查询和回调匹配）
     */
    String dispatchTask(AssigneeInfo agent, TodoDTO task);

    /**
     * 查询远程任务状态
     *
     * @param remoteTaskId 远程任务ID（dispatchTask 返回值）
     * @return 状态字符串：PENDING / RUNNING / COMPLETED / FAILED / TIMEOUT
     */
    String checkStatus(String remoteTaskId);

    /**
     * 取消远程任务
     *
     * @param remoteTaskId 远程任务ID
     * @return 是否取消成功
     */
    boolean cancelTask(String remoteTaskId);

    /**
     * 获取远程任务执行结果
     *
     * @param remoteTaskId 远程任务ID
     * @return 结果 Map（包含 output/status/error 等）
     */
    Map<String, Object> getResult(String remoteTaskId);
}
