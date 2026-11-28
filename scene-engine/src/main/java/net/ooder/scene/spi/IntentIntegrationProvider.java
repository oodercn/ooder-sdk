package net.ooder.scene.spi;

import java.util.Map;
import net.ooder.sdk.llm.tool.impl.ExtensionPointRegistry;

/**
 * 意图集成 SPI 扩展点 — 替代 IntentClassificationStep 中的反射调用
 *
 * <p>scene-engine 不能反向依赖 ooder-pro，因此通过 SPI 机制解耦。
 * ooder-pro 中的 LlmIntentIntegration 实现此接口并注册到 ExtensionPointRegistry。</p>
 *
 * <p>使用方式：
 * <ol>
 *   <li>ooder-pro 中 LlmIntentIntegration 实现 IntentIntegrationProvider</li>
 *   <li>通过 Spring @Service 自动注册到 ExtensionPointRegistry</li>
 *   <li>IntentClassificationStep 通过 ExtensionPointRegistry 获取实现</li>
 * </ol>
 */
public interface IntentIntegrationProvider {

    /**
     * 集成意图
     *
     * @param query 用户原始查询
     * @param legacyIntent 现有4级意图分发标识
     * @param contextMetadata 上下文元数据（含 buildLevel、entities 等）
     * @return 集成结果（含 primaryIntent、secondaryIntents、confidences、reasoningChain），null 表示不可用
     */
    Map<String, Object> integrate(String query, String legacyIntent, Map<String, Object> contextMetadata);

    /**
     * 优先级（数值越大优先级越高）
     */
    default int priority() {
        return 0;
    }
}
