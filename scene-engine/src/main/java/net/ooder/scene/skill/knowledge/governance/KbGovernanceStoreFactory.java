package net.ooder.scene.skill.knowledge.governance;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicReference;

/**
 * 知识治理存储工厂 —— 全局单例入口，供 Spring 与非 Spring 上下文统一取用。
 *
 * <p>沿用 {@code KnowledgeRepositoryFactory} 的既有模式（静态持有 + 懒创建），
 * 使流程引擎、ChatScene、Controller 等各处无需各自持有引用即可拿到同一实例。</p>
 *
 * <p>存储路径解析优先级（高 → 低）：</p>
 * <ol>
 *   <li>{@link #configure(String)} 显式指定（Spring {@code @Bean} 会调用）</li>
 *   <li>系统属性 / 环境变量 {@code ooder.kb.governance.path}</li>
 *   <li>默认 {@code ${user.home}/.ooder/data/knowledge/governance}
 *       —— 与 {@code SceneEngineProperties.PersistenceProperties.basePath} 的默认值同根，便于统一备份</li>
 * </ol>
 *
 * @author ooder
 * @since 2.4 (T1-1)
 */
public final class KbGovernanceStoreFactory {

    private static final Logger log = LoggerFactory.getLogger(KbGovernanceStoreFactory.class);

    /** 治理数据根目录覆盖项（系统属性 / 环境变量同名） */
    public static final String PATH_PROPERTY = "ooder.kb.governance.path";

    /** 默认根目录：与 KB 持久化默认 basePath 同根 */
    public static final String DEFAULT_BASE_PATH =
            System.getProperty("user.home") + "/.ooder/data/knowledge/governance";

    private static final AtomicReference<KbGovernanceStore> INSTANCE = new AtomicReference<>();
    private static final AtomicReference<String> CONFIGURED_PATH = new AtomicReference<>();

    private KbGovernanceStoreFactory() {
    }

    /**
     * 获取治理存储单例（首次调用时按当前路径配置创建并初始化）。
     *
     * @return 治理存储
     */
    public static KbGovernanceStore getStore() {
        KbGovernanceStore store = INSTANCE.get();
        if (store == null) {
            synchronized (KbGovernanceStoreFactory.class) {
                store = INSTANCE.get();
                if (store == null) {
                    store = create(resolveBasePath());
                    store.initialize();
                    INSTANCE.set(store);
                }
            }
        }
        return store;
    }

    /**
     * 注入外部已构建的存储实例（Spring {@code @Bean} 场景）。
     *
     * @param store 已初始化的治理存储
     */
    public static void setStore(KbGovernanceStore store) {
        if (store == null) {
            throw new IllegalArgumentException("store 不能为空");
        }
        INSTANCE.set(store);
    }

    /**
     * 切换存储根目录（会关闭旧实例并重建）。仅供启动期或测试使用。
     *
     * @param basePath 新的根目录
     */
    public static synchronized void configure(String basePath) {
        if (basePath == null || basePath.trim().isEmpty()) {
            throw new IllegalArgumentException("basePath 不能为空");
        }
        CONFIGURED_PATH.set(basePath.trim());
        KbGovernanceStore old = INSTANCE.getAndSet(null);
        if (old != null) {
            old.close();
        }
        log.info("[KbGovernanceStoreFactory] 已配置治理存储路径: {}", basePath.trim());
    }

    /**
     * 重置工厂（关闭并清空单例），供测试与热切换使用。
     */
    public static synchronized void reset() {
        KbGovernanceStore old = INSTANCE.getAndSet(null);
        if (old != null) {
            old.close();
        }
        CONFIGURED_PATH.set(null);
        log.info("[KbGovernanceStoreFactory] 已重置");
    }

    /** 解析当前生效的存储根目录。 */
    public static String resolveBasePath() {
        String configured = CONFIGURED_PATH.get();
        if (configured != null && !configured.trim().isEmpty()) {
            return configured.trim();
        }
        String fromProp = System.getProperty(PATH_PROPERTY);
        if (fromProp != null && !fromProp.trim().isEmpty()) {
            return fromProp.trim();
        }
        String fromEnv = System.getenv(PATH_PROPERTY);
        if (fromEnv != null && !fromEnv.trim().isEmpty()) {
            return fromEnv.trim();
        }
        return DEFAULT_BASE_PATH;
    }

    private static KbGovernanceStore create(String basePath) {
        log.info("[KbGovernanceStoreFactory] 创建 JSON 治理存储: {}", basePath);
        return new JsonKbGovernanceStore(basePath);
    }
}
