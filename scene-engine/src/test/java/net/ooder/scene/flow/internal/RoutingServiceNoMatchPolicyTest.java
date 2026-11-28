package net.ooder.scene.flow.internal;

import net.ooder.bpm.metadata.enums.NoMatchPolicy;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.bpm.enums.ProcessStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Deque;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ★ W-05（2026-11-06）：条件恒 false 时不得自旋。
 *
 * <p>背景：定义里写 {@code noMatchPolicy="RETRY"} 时，枚举 {@code fromCode()} 静默降级为
 * {@code DEFAULT}，实际走 SKIP 分支；若换成一个"真会重试"的策略，无匹配又无条件重试
 * 就是自旋。本用例钉住当前语义：{@code WAIT} 明确落 PAUSED（不重派发）、{@code SKIP}
 * 同样不产生队列项，重复调用 N 次队列仍为空、实例状态与 lastError 不被改写。</p>
 */
class RoutingServiceNoMatchPolicyTest {

    /** 目标方法为私有（不改变生产可见性），测试用反射调用。 */
    private static void noMatch(RoutingService service, ProcessInstance instance,
                                ActivityDefinition activity, Deque<String> queue) throws Exception {
        java.lang.reflect.Method m = RoutingService.class.getDeclaredMethod(
                "handleNoMatch", ProcessInstance.class, ActivityDefinition.class, Deque.class);
        m.setAccessible(true);
        m.invoke(service, instance, activity, queue);
    }

    private static ActivityDefinition activity(NoMatchPolicy policy) {
        ActivityDefinition a = new ActivityDefinition();
        a.setActivityId("fin_archive");
        a.setNoMatchPolicy(policy);
        return a;
    }

    @Test
    @DisplayName("WAIT：条件恒 false → 保持 PAUSED，重复 10 次不入队（不自旋）")
    void waitPolicyDoesNotSpin() throws Exception {
        RoutingService service = new RoutingService();
        ProcessInstance instance = new ProcessInstance();
        instance.setInstanceId("pi-nomatch-wait");
        instance.setStatus(ProcessStatus.PAUSED);
        instance.setLastError("before");

        Deque<String> queue = new ArrayDeque<>();
        ActivityDefinition act = activity(NoMatchPolicy.WAIT);

        for (int i = 0; i < 10; i++) {
            noMatch(service, instance, act, queue);
        }

        assertEquals(ProcessStatus.PAUSED, instance.getStatus(), "WAIT 不得改实例状态");
        assertEquals("before", instance.getLastError(), "WAIT 不得改写 lastError");
        assertTrue(queue.isEmpty(), "WAIT 不得入队任何活动");
    }

    @Test
    @DisplayName("SKIP/DEFAULT：条件恒 false → 不入队、不改状态")
    void skipPolicyDoesNotQueue() throws Exception {
        RoutingService service = new RoutingService();
        ProcessInstance instance = new ProcessInstance();
        instance.setInstanceId("pi-nomatch-skip");
        instance.setStatus(ProcessStatus.PAUSED);

        Deque<String> queue = new ArrayDeque<>();
        noMatch(service, instance, activity(NoMatchPolicy.SKIP), queue);
        noMatch(service, instance, activity(NoMatchPolicy.DEFAULT), queue);

        assertTrue(queue.isEmpty());
        assertEquals(ProcessStatus.PAUSED, instance.getStatus());
    }

    @Test
    @DisplayName("FAIL：条件恒 false → 显式 FAILED + lastError，仍有界（不重派发）")
    void failPolicyIsTerminal() throws Exception {
        RoutingService service = new RoutingService();
        ProcessInstance instance = new ProcessInstance();
        instance.setInstanceId("pi-nomatch-fail");
        instance.setStatus(ProcessStatus.PAUSED);

        Deque<String> queue = new ArrayDeque<>();
        noMatch(service, instance, activity(NoMatchPolicy.FAIL), queue);

        assertEquals(ProcessStatus.FAILED, instance.getStatus());
        assertNotNull(instance.getLastError());
        assertTrue(instance.getLastError().contains("fin_archive"));
        assertTrue(queue.isEmpty());
    }
}
