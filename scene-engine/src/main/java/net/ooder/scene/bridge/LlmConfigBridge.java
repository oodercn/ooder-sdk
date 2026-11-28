package net.ooder.scene.bridge;

import java.util.Map;
import net.ooder.sdk.llm.tool.impl.ExtensionPointRegistry;

/**
 * LLM配置桥接接口 — scene-engine侧SPI接口
 * <p>
 * 由ooder-pro中的net.ooder.studio.chat.nlp.bridge.LlmConfigBridge实现，
 * 通过ExtensionPointRegistry或SceneEngineHolder获取实例。
 * </p>
 *
 * @since 2.5.0
 */
public interface LlmConfigBridge {

    /**
     * 按场景组+管线阶段获取LLM配置参数
     *
     * @param sceneGroupId 场景组ID
     * @param pipelinePhase 管线阶段 (QUALITY/GENERATE等)
     * @return LLM配置参数Map，失败返回null
     */
    Map<String, Object> resolveForPipeline(String sceneGroupId, String pipelinePhase);
}
