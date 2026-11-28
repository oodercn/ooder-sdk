package net.ooder.scene.flow.internal;

import net.ooder.scene.flow.spi.ExecutionTarget;
import net.ooder.scene.flow.spi.ExecutionTargetResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ 2026-10-11（执行体选择接入中心寻址）：{@link ExecutionTargetSelector} 决策回归用例。
 *
 * <p>锁定：静态优先 → 中心解析 → 未命中/异常回落；且**未命中绝不伪造目标**。</p>
 */
class ExecutionTargetSelectorTest {

    @Test
    @DisplayName("SEL-1 静态 remoteAgent 优先：不调用中心解析")
    void staticWins() throws Exception {
        AtomicBoolean called = new AtomicBoolean(false);
        ExecutionTargetSelector sel = newSelector((s, c, ctx) -> {
            called.set(true);
            return new ExecutionTarget("center-agent", "center-node", "center");
        }, true);

        ExecutionTargetSelector.Decision d = sel.select("skill.a", "cap", new HashMap<>(), "static-agent");

        assertEquals("static-agent", d.agentId);
        assertEquals("static", d.source);
        assertFalse(called.get(), "有静态目标时不得再打中心");
    }

    @Test
    @DisplayName("SEL-2 中心命中：返回 agentId/nodeId/source")
    void centerHit() throws Exception {
        ExecutionTargetSelector sel = newSelector(
            (s, c, ctx) -> new ExecutionTarget("agent-x", "node-y", "center"), true);

        ExecutionTargetSelector.Decision d = sel.select("skill.a", "cap", new HashMap<>(), null);

        assertTrue(d.hasTarget());
        assertEquals("agent-x", d.agentId);
        assertEquals("node-y", d.nodeId);
        assertEquals("center", d.source);
    }

    @Test
    @DisplayName("SEL-2b 中心命中：透传节点可达基址 nodeUrl（供按节点寻址派发）")
    void centerHitCarriesNodeUrl() throws Exception {
        ExecutionTargetSelector sel = newSelector(
            (s, c, ctx) -> new ExecutionTarget("agent-x", "node-y", "http://10.0.0.9:8106", "center"), true);

        ExecutionTargetSelector.Decision d = sel.select("skill.a", "cap", new HashMap<>(), null);

        assertTrue(d.hasTarget());
        assertEquals("http://10.0.0.9:8106", d.nodeUrl);
    }

    @Test
    @DisplayName("SEL-3 中心未命中：不伪造目标，source=center-miss")
    void centerMiss() throws Exception {
        ExecutionTargetSelector sel = newSelector((s, c, ctx) -> null, true);

        ExecutionTargetSelector.Decision d = sel.select("skill.a", null, new HashMap<>(), null);

        assertFalse(d.hasTarget());
        assertNull(d.agentId);
        assertEquals("center-miss", d.source);
    }

    @Test
    @DisplayName("SEL-4 中心异常：回落，不抛，source=center-error")
    void centerError() throws Exception {
        ExecutionTargetSelector sel = newSelector((s, c, ctx) -> {
            throw new RuntimeException("center down");
        }, true);

        ExecutionTargetSelector.Decision d = sel.select("skill.a", null, new HashMap<>(), null);

        assertFalse(d.hasTarget());
        assertEquals("center-error", d.source);
    }

    @Test
    @DisplayName("SEL-5 未注入 resolver：source=none")
    void noResolver() throws Exception {
        ExecutionTargetSelector sel = newSelector(null, true);

        ExecutionTargetSelector.Decision d = sel.select("skill.a", "cap", new HashMap<>(), null);

        assertFalse(d.hasTarget());
        assertEquals("none", d.source);
    }

    @Test
    @DisplayName("SEL-6 开关关闭：即使有 resolver 也不解析")
    void disabled() throws Exception {
        AtomicBoolean called = new AtomicBoolean(false);
        ExecutionTargetSelector sel = newSelector((s, c, ctx) -> {
            called.set(true);
            return new ExecutionTarget("agent-x", "node-y", "center");
        }, false);

        ExecutionTargetSelector.Decision d = sel.select("skill.a", "cap", new HashMap<>(), null);

        assertFalse(d.hasTarget());
        assertEquals("none", d.source);
        assertFalse(called.get(), "开关关闭时不得调用中心");
    }

    /** 反射装配（依赖为私有字段注入，无需 Spring 容器）。 */
    private static ExecutionTargetSelector newSelector(ExecutionTargetResolver resolver,
                                                       boolean enabled) throws Exception {
        ExecutionTargetSelector sel = new ExecutionTargetSelector();
        setField(sel, "resolver", resolver);
        setField(sel, "enabled", enabled);
        return sel;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }
}
