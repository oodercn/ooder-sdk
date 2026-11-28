package net.ooder.scene.core;

/**
 * SceneEngine不可用异常 - 当SE核心服务（如向量检索、连接等）调用失败时抛出，中止流程。
 * <p>
 * 不再对SE故障做降级处理，而是直接暴露错误让调用方感知。
 */
public class SceneEngineUnavailableException extends RuntimeException {

    public SceneEngineUnavailableException(String message) {
        super(message);
    }

    public SceneEngineUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
