package net.ooder.sc.starter;

import net.ooder.sc.client.SkillCenterClientBuilder;
import net.ooder.sc.spi.SkillCenterClient;
import org.junit.jupiter.api.Test;
import org.springframework.context.SmartLifecycle;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ S5：生命周期单测（**脱离 Spring 上下文**）。
 *
 * <p>核心口径：**中心不可达不得阻断应用启动**（中心只承担寻址/通知，执行在本地）。</p>
 */
class SkillCenterLifecycleTest {

    /** 指向必然拒绝连接的端口，使接入立即失败。 */
    private static SkillCenterClient unreachable() {
        return SkillCenterClientBuilder.builder()
                .endpoint("http://127.0.0.1:1")
                .nodeName("it-lifecycle-node")
                .sseEnabled(false)
                .connectTimeoutMs(200)
                .readTimeoutMs(200)
                .build();
    }

    @Test
    void start_never_throws_when_center_unreachable() {
        SkillCenterClient client = unreachable();
        SkillCenterLifecycle lifecycle = new SkillCenterLifecycle(client, true);

        assertDoesNotThrow(lifecycle::start, "中心不可达必须 best-effort（否则中心抖动=全网起不来）");
        assertFalse(lifecycle.isRunning(), "未真正接入 ⇒ isRunning=false");
        assertEquals(SmartLifecycle.DEFAULT_PHASE, lifecycle.getPhase(), "接入排在最后一段（需 Web 端口）");
        assertTrue(lifecycle.isAutoStartup());
    }

    @Test
    void auto_start_flag_is_honored() {
        SkillCenterLifecycle lifecycle = new SkillCenterLifecycle(unreachable(), false);
        assertFalse(lifecycle.isAutoStartup(), "auto-start=false ⇒ 消费端自行 start()");
    }

    @Test
    void stop_is_idempotent_and_invokes_callback() {
        SkillCenterLifecycle lifecycle = new SkillCenterLifecycle(unreachable(), true);

        // 注意：stop 有重载（stop() / stop(Runnable)）⇒ 必须用 lambda 显式消歧，方法引用不可推断
        assertDoesNotThrow(() -> lifecycle.stop(), "未启动也可停（幂等）");
        AtomicBoolean cb = new AtomicBoolean(false);
        assertDoesNotThrow(() -> lifecycle.stop(() -> cb.set(true)));
        assertTrue(cb.get(), "Spring 要求 stop(callback) 必须回调，否则上下文关停挂起");
        assertFalse(lifecycle.isRunning());

        // 重复停：仍不抛、仍回调
        AtomicBoolean cb2 = new AtomicBoolean(false);
        assertDoesNotThrow(() -> lifecycle.stop(() -> cb2.set(true)));
        assertTrue(cb2.get());
        assertEquals(false, lifecycle.isRunning());
    }
}
