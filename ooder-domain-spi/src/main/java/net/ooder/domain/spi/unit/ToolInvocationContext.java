package net.ooder.domain.spi.unit;

import java.util.Map;

/**
 * 工具执行上下文（SPI 只读视图）—— 内核 {@code net.ooder.studio.chat.context.ChatContext} 的业务侧切片。
 *
 * <p>业务工具实现只需要这几个能力（实测 finance 的 12 个工具类只用到
 * {@code getUserId/getSceneId/getVariable/setVariable}），因此用最小接口隔离，
 * 避免把整个 {@code ChatContext}（400+ 行、含 LLM 消息历史与附件）拖进 SPI。</p>
 *
 * <p>内核侧：{@code ChatContext implements ToolInvocationContext}，方法签名保持一致
 * （{@code getVariable} 同为泛型方法，避免桥接冲突）。</p>
 *
 * @author OODER Team
 * @since 2026-10-29（finance 内核解耦 P2-1）
 */
public interface ToolInvocationContext {

    String getSessionId();

    String getUserId();

    String getSceneId();

    /** 读取会话变量（含流程上下文注入的键）。 */
    <T> T getVariable(String key);

    /**
     * 会话变量的只读快照（P2-c 补齐：{@code BankStatementConvertTool} 需要遍历全部键做 pid/会话号兜底反查）。
     *
     * <p>返回的 Map 只用于读取，写入一律走 {@link #setVariable(String, Object)}。</p>
     */
    Map<String, Object> getVariables();

    /**
     * 写入会话变量。
     *
     * <p>返回 {@code Object} 而非 {@code void}：内核 {@code ChatContext#setVariable} 返回
     * {@code this}（链式），声明为 {@code Object} 可让实现以协变返回直接满足本接口。</p>
     */
    Object setVariable(String key, Object value);
}
