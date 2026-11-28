package net.ooder.sdk.agent.command;

import lombok.Builder;
import lombok.Data;

/**
 * ★ L3 执行体目录层（2026-09-11 A2A 跨层重构）：场景协作命令响应 DTO（包内内联，不依赖协议层 net.ooder.a2a）。
 *
 * @author Agent-SDK Team
 * @version 3.0
 * @since 3.0
 */
@Data
@Builder
public class A2ACommandResponse {

    /** 是否成功 */
    private boolean success;

    /** 响应数据 */
    private Object data;

    /** 错误信息 */
    private String error;

    /** 响应时间戳 */
    private long timestamp;
}
