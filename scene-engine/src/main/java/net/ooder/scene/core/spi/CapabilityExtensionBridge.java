package net.ooder.scene.core.spi;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import net.ooder.sdk.llm.tool.impl.ExtensionPointRegistry;

/**
 * Capability 与 ExtensionPointRegistry 的桥接器。
 *
 * <p>将 ooder-pro 中的 CapabilityUnit/CapabilityRegistry 体系与
 * scene-engine 的 ExtensionPointRegistry 统一对接，实现：</p>
 * <ul>
 *   <li>CapabilityUnit 实例注册到 ExtensionPointRegistry（以 CapabilityUnit 接口为扩展点类型）</li>
 *   <li>通过 ExtensionPointRegistry 发现 CapabilityUnit 实现</li>
 *   <li>工具名 → 能力ID 的映射注册到 ExtensionPointRegistry（命名扩展点）</li>
 * </ul>
 *
 * <p>桥接在 Spring 启动阶段自动完成，由 CapabilityRegistry.init() 触发。</p>
 *
 * @author ooder Team
 * @since 2.5.0
 */
public class CapabilityExtensionBridge {

    private static final Logger log = LoggerFactory.getLogger(CapabilityExtensionBridge.class);

    /** 桥接存储：capabilityId → CapabilityUnit（由 ooder-pro CapabilityRegistry 写入） */
    private static final Map<String, Object> bridgeCapabilities = new ConcurrentHashMap<>();

    /** 桥接存储：toolName → capabilityId（由 ooder-pro CapabilityRegistry 写入） */
    private static final Map<String, String> bridgeToolCapabilityMap = new ConcurrentHashMap<>();

    /** 桥接存储：capabilityId → List<toolName>（反向索引） */
    private static final Map<String, List<String>> bridgeCapabilityTools = new ConcurrentHashMap<>();

    /**
     * 注册一个 Capability 到桥接器。
     * <p>由 ooder-pro 的 CapabilityRegistry.init() 调用。</p>
     *
     * @param capabilityId  能力 ID
     * @param function      CapabilityUnit 实例
     * @param toolNames     该能力包含的工具名列表
     */
    public static void registerCapability(String capabilityId, Object function, List<String> toolNames) {
        if (capabilityId == null || function == null) return;

        bridgeCapabilities.put(capabilityId, function);
        if (toolNames != null) {
            bridgeCapabilityTools.put(capabilityId, new ArrayList<>(toolNames));
            for (String toolName : toolNames) {
                bridgeToolCapabilityMap.put(toolName, capabilityId);
            }
        }

        // 同时注册到 ExtensionPointRegistry
        ExtensionPointRegistry registry = ExtensionPointRegistry.getInstance();
        try {
            registry.register(Object.class, function, capabilityId);
        } catch (Exception e) {
            log.debug("[CapabilityExtensionBridge] ExtensionPointRegistry 注册降级: capId={}, error={}",
                capabilityId, e.getMessage());
        }

        log.debug("[CapabilityExtensionBridge] 注册能力: capId={}, tools={}", capabilityId, toolNames);
    }

    /**
     * 通过能力 ID 获取 CapabilityUnit
     */
    public static Object getCapability(String capabilityId) {
        return bridgeCapabilities.get(capabilityId);
    }

    /**
     * 通过工具名查找所属能力 ID
     */
    public static String getCapabilityIdByTool(String toolName) {
        return bridgeToolCapabilityMap.get(toolName);
    }

    /**
     * 获取能力包含的工具名列表
     */
    public static List<String> getToolNames(String capabilityId) {
        return bridgeCapabilityTools.getOrDefault(capabilityId, Collections.emptyList());
    }

    /**
     * 获取所有已注册能力 ID
     */
    public static Set<String> getCapabilityIds() {
        return Collections.unmodifiableSet(bridgeCapabilities.keySet());
    }

    /**
     * 清除桥接数据（测试用）
     */
    public static void reset() {
        bridgeCapabilities.clear();
        bridgeToolCapabilityMap.clear();
        bridgeCapabilityTools.clear();
    }
}
