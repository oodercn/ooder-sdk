package net.ooder.scene.collaboration.spi;

import net.ooder.scene.collaboration.UnifiedCollaborationService.AssigneeInfo;
import net.ooder.scene.todo.TodoDTO;

import java.util.Map;

/**
 * 远程机器任务调度器 SPI — 跨机派发协同任务
 *
 * <p>本接口属于协同方案的外部协作接口，由具备跨机通讯能力的模块实现
 * （如 McpAgentNode 的跨机调度层 / A2AProtocolService 的远程派发）。
 * 当前真实实现为 {@link A2ABasedRemoteMachineDispatcher}（基于 L2 A2A 协议跨机派发）。</p>
 *
 * <h3>与 AgentDispatcher 的区别：</h3>
 * <ul>
 *   <li>AgentDispatcher：派发到"智能体"（Agent），期望 Agent 自主决策并返回结果</li>
 *   <li>RemoteMachineDispatcher：派发到"远程机器"，通常是执行确定性任务的工作节点</li>
 *   <li>两者底层可能复用同一套 McpAgent 通讯机制，但语义和返回处理不同</li>
 * </ul>
 *
 * <h3>典型场景：</h3>
 * <ul>
 *   <li>跨机代码构建任务派发</li>
 *   <li>分布式文件处理任务</li>
 *   <li>远程环境部署任务</li>
 * </ul>
 *
 * @author SE Team
 * @version 1.0.0
 * @since 多机多人协同方案 v1.2 (P2.5 阶段 — 外部协作接口空桩)
 */
public interface RemoteMachineDispatcher {

    /**
     * 派发任务到远程机器
     *
     * @param machine 目标机器信息（含 endpoint/protocol/auth）
     * @param task    待办任务
     * @return 远程任务ID
     */
    String dispatchToRemote(AssigneeInfo machine, TodoDTO task);

    /**
     * 查询远程机器任务状态
     *
     * @param remoteTaskId 远程任务ID
     * @return 状态：QUEUED / RUNNING / COMPLETED / FAILED / NODE_UNREACHABLE
     */
    String checkStatus(String remoteTaskId);

    /**
     * 取消远程机器任务
     *
     * @param remoteTaskId 远程任务ID
     * @return 是否取消成功
     */
    boolean cancelTask(String remoteTaskId);

    /**
     * 获取远程机器任务结果
     *
     * @param remoteTaskId 远程任务ID
     * @return 结果 Map（包含 output/artifacts/logs 等）
     */
    Map<String, Object> getResult(String remoteTaskId);

    /**
     * 探测远程机器健康状态
     *
     * @param machine 目标机器
     * @return 是否可达
     */
    boolean healthCheck(AssigneeInfo machine);
}
