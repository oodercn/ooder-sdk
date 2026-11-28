package net.ooder.scene.core.spi;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.annotation.PostConstruct;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import net.ooder.sdk.llm.tool.impl.ExtensionPointRegistry;
import net.ooder.scene.component.ComponentKnowledgeProvider;

/**
 * SPI 双轨制桥接器 — 将 java.util.ServiceLoader 发现的实现自动注册到 ExtensionPointRegistry。
 *
 * <p>当前项目中 ServiceLoader 和 ExtensionPointRegistry 两套 SPI 体系并存：
 * <ul>
 *   <li>ServiceLoader: 传统的 META-INF/services 机制（OrgService, LlmProvider, StorageProvider 等）</li>
 *   <li>ExtensionPointRegistry: 自研 SPI 注册中心（支持优先级、命名注册等）</li>
 * </ul>
 * 本桥接器在 @PostConstruct 中扫描已知 ServiceLoader 接口，
 * 将发现的实现实例自动注册到 ExtensionPointRegistry，实现双轨统一。</p>
 *
 * <h3>已桥接的 ServiceLoader 接口：</h3>
 * <ul>
 *   <li>{@code OrgService} — 组织能力服务</li>
 *   <li>{@code LlmProvider} — LLM 提供者</li>
 *   <li>{@code StorageProvider} — 存储提供者</li>
 *   <li>{@code SchedulerProvider} — 调度提供者</li>
 *   <li>{@code HttpClientProvider} — HTTP 客户端提供者</li>
 *   <li>{@code ComponentKnowledgeProvider} — 组件知识提供者</li>
 *   <li>{@code SceneEngineServiceProvider} — 场景引擎服务提供者</li>
 * </ul>
 *
 * <p>新增 ServiceLoader 接口时，只需在 {@link #SPI_INTERFACE_CLASSES} 中添加即可自动桥接。</p>
 *
 * @author Ooder Team
 * @version 1.0
 * @since Phase3B-3.7
 */
public class SpiBridge {

    private static final Logger log = LoggerFactory.getLogger(SpiBridge.class);

    /**
     * 需要桥接的 ServiceLoader 接口全限定名列表。
     * 新增 ServiceLoader 接口时，只需在此添加全限定类名。
     */
    private static final List<String> SPI_INTERFACE_CLASSES = Arrays.asList(
        "net.ooder.bpm.config.OrgService",
        "net.ooder.scene.skill.llm.LlmProvider",
        "net.ooder.scene.skill.storage.StorageProvider",
        "net.ooder.scene.skill.scheduler.SchedulerProvider",
        "net.ooder.scene.skill.http.HttpClientProvider",
        "net.ooder.scene.component.ComponentKnowledgeProvider",
        "net.ooder.scene.spi.SceneEngineServiceProvider"
    );

    /** 已注册的接口-实现映射（用于去重和查询） */
    private final Map<String, List<String>> registeredMappings = new ConcurrentHashMap<>();

    /** 桥接统计 */
    private int totalBridged = 0;
    private int totalFailed = 0;

    /**
     * @PostConstruct 自动扫描并桥接。
     * 在 Spring 容器初始化后自动执行。
     */
    @PostConstruct
    public void init() {
        log.info("[SpiBridge] Starting SPI bridge scan for {} interfaces", SPI_INTERFACE_CLASSES.size());
        ExtensionPointRegistry registry = ExtensionPointRegistry.getInstance();

        for (String interfaceClassName : SPI_INTERFACE_CLASSES) {
            try {
                Class<?> interfaceClass = Class.forName(interfaceClassName);
                bridgeServiceLoader(interfaceClass, registry);
            } catch (ClassNotFoundException e) {
                log.debug("[SpiBridge] Interface not found, skipping: {}", interfaceClassName);
            } catch (Exception e) {
                log.warn("[SpiBridge] Failed to bridge interface {}: {}", interfaceClassName, e.getMessage());
                totalFailed++;
            }
        }

        log.info("[SpiBridge] Bridge scan completed: bridged={}, failed={}", totalBridged, totalFailed);
    }

    /**
     * 扫描指定接口的 ServiceLoader 实现并注册到 ExtensionPointRegistry。
     *
     * @param interfaceClass SPI 接口类
     * @param registry       扩展点注册中心
     * @param <T>            接口类型
     */
    @SuppressWarnings("unchecked")
    private <T> void bridgeServiceLoader(Class<T> interfaceClass, ExtensionPointRegistry registry) {
        java.util.ServiceLoader<T> loader = java.util.ServiceLoader.load(interfaceClass);
        Iterator<T> iterator = loader.iterator();
        int count = 0;

        while (iterator.hasNext()) {
            try {
                T implementation = iterator.next();
                String implName = implementation.getClass().getSimpleName();

                // 注册到 ExtensionPointRegistry（名称=实现类简单名）
                registry.register(interfaceClass, implementation, implName);

                // 记录映射
                registeredMappings.computeIfAbsent(interfaceClass.getName(), k -> new ArrayList<>())
                    .add(implementation.getClass().getName());

                count++;
                totalBridged++;

                log.debug("[SpiBridge] Bridged: {} -> {} (as '{}')",
                    interfaceClass.getSimpleName(), implementation.getClass().getName(), implName);
            } catch (Exception e) {
                log.warn("[SpiBridge] Failed to bridge implementation of {}: {}",
                    interfaceClass.getName(), e.getMessage());
                totalFailed++;
            }
        }

        if (count > 0) {
            log.info("[SpiBridge] Bridged {} implementations of {}", count, interfaceClass.getSimpleName());
        }
    }

    /**
     * 获取已桥接的映射信息。
     *
     * @return 接口名 -> 实现类名列表
     */
    public Map<String, List<String>> getRegisteredMappings() {
        return Collections.unmodifiableMap(registeredMappings);
    }

    /**
     * 获取桥接统计。
     *
     * @return 统计信息字符串
     */
    public String getStats() {
        return String.format("SpiBridge{bridged=%d, failed=%d, interfaces=%d}",
            totalBridged, totalFailed, registeredMappings.size());
    }
}
