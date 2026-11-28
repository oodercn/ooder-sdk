package net.ooder.scene.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;

/**
 * SceneScheduledExecutorManager 的静态持有者。
 * <p>用于非 Spring Bean 类（如 ActivityDispatcher）获取调度器实例。</p>
 *
 * @author ooder Team
 * @since 2.5.0
 */
@Component
public class SceneScheduledExecutorManagerHolder {

    private static final Logger log = LoggerFactory.getLogger(SceneScheduledExecutorManagerHolder.class);

    private static volatile SceneScheduledExecutorManager instance;

    @Autowired
    private SceneScheduledExecutorManager manager;

    @PostConstruct
    public void init() {
        instance = manager;
        log.info("[SceneScheduledExecutorManagerHolder] Static reference initialized");
    }

    /**
     * 获取 SceneScheduledExecutorManager 静态实例
     * @return 实例，如果 Spring 容器尚未初始化则返回 null
     */
    public static SceneScheduledExecutorManager getInstance() {
        return instance;
    }
}
