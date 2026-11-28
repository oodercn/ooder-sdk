package net.ooder.sdk.agent.command;

import lombok.Builder;
import lombok.Data;

import java.io.Serializable;
import java.util.Map;

/**
 * ★ L3 执行体目录层（2026-09-11 A2A 跨层重构）：场景协作命令 DTO（包内内联，不依赖协议层 net.ooder.a2a）。
 *
 * <p>字段自原 A2ACommand（协议层，已随本次跨层重构删除）裁剪，仅保留场景安装/激活/停用/卸载/状态/同步命令所需部分。</p>
 *
 * @author Agent-SDK Team
 * @version 3.0
 * @since 3.0
 */
@Data
@Builder
public class A2ACommand implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 命令 ID */
    private String commandId;

    /** 命令类型（见 {@link SceneCollaborationCommands} 常量） */
    private String commandType;

    /** 目标 Agent ID */
    private String targetAgentId;

    /** 命令负载 */
    private Map<String, Object> payload;

    /** 命令时间戳 */
    private long timestamp;
}
