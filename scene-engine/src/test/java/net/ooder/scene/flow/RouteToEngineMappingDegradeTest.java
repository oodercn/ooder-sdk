package net.ooder.scene.flow;

import net.ooder.bpm.enums.ProcessStatus;
import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.remote.WorkflowBridge;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ★ 2026-11-11（映射缺失降级 · 方案1）：远端无活动实例映射时**仅本地推进**。
 *
 * <p>背景：本地优先部署下远端 BPM 可能从未登记某活动的实例映射，此前
 * {@code executeRouteTo} 直接返回 false，调用方留 ERROR 并把实例留在 PAUSED；
 * 其实这只是"远端镜像未建"，不是远端拒绝路由。现在统一降级：WARN + 返回 true，
 * 实例状态不变（不置 ERROR/PAUSED），与 HUMAN 目标的既有降级口径一致。</p>
 */
@DisplayName("RouteToEngine 映射缺失降级：仅本地推进")
class RouteToEngineMappingDegradeTest {

    private static ActivityDefinition activity(String id, ActivityType type) {
        ActivityDefinition a = new ActivityDefinition();
        a.setActivityId(id);
        a.setDisplayName(id);
        a.setType(type);
        return a;
    }

    private static ProcessDefinition definition(ActivityType targetType) {
        ProcessDefinition def = new ProcessDefinition();
        def.setDefinitionId("demo-def");
        List<ActivityDefinition> activities = new ArrayList<>(Arrays.asList(
                activity("from", ActivityType.TASK),
                activity("to", targetType)));
        def.setActivities(activities);
        return def;
    }

    private static ProcessInstance instance() {
        ProcessInstance instance = new ProcessInstance();
        instance.setInstanceId("pi-degrade");
        instance.setDefinitionId("demo-def");
        instance.setUserId("admin");
        instance.setContext(new HashMap<>());
        return instance;
    }

    @Test
    @DisplayName("非 HUMAN 目标映射缺失 → 仅本地推进：返回 true、不调 routeTo、不置 ERROR/PAUSED")
    void nonHumanMappingMissingDegradesToLocalOnly() {
        WorkflowBridge bridge = mock(WorkflowBridge.class);
        when(bridge.isRemoteAvailable()).thenReturn(true);
        when(bridge.getRemoteActivityInstId(anyString(), anyString(), anyString())).thenReturn(null);

        RouteToEngine engine = new RouteToEngine();
        engine.setWorkflowBridge(bridge);

        ProcessInstance inst = instance();
        boolean success = engine.executeRouteTo(inst, "from", "to", definition(ActivityType.TASK));

        assertTrue(success, "映射缺失属于远端镜像未建，应降级为仅本地推进");
        assertTrue(engine.isLastRouteDegraded(), "降级标记应置位，供调用方区分 WARN/INFO");
        assertNotEquals(ProcessStatus.ERROR, inst.getStatus());
        assertNotEquals(ProcessStatus.PAUSED, inst.getStatus());
        verify(bridge, never()).routeTo(anyString(), anyString(), anyString());
        verify(bridge, never()).routeToWithType(anyString(), anyString(), anyString(), any(), any());
    }

    @Test
    @DisplayName("HUMAN 目标映射缺失 → 与既有降级口径一致：仅本地推进，不置 ERROR")
    void humanMappingMissingAlsoDegradesToLocalOnly() {
        WorkflowBridge bridge = mock(WorkflowBridge.class);
        when(bridge.isRemoteAvailable()).thenReturn(true);
        when(bridge.getRemoteActivityInstId(anyString(), anyString(), anyString())).thenReturn(null);

        RouteToEngine engine = new RouteToEngine();
        engine.setWorkflowBridge(bridge);

        ProcessInstance inst = instance();
        boolean success = engine.executeRouteTo(inst, "from", "to", definition(ActivityType.HUMAN));

        assertTrue(success);
        assertTrue(engine.isLastRouteDegraded());
        assertNotEquals(ProcessStatus.ERROR, inst.getStatus());
        assertNotEquals(ProcessStatus.PAUSED, inst.getStatus());
        verify(bridge, never()).routeTo(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("远端回查命中映射 → 正常执行 routeTo，不降级")
    void mappingFoundProceedsNormally() {
        WorkflowBridge bridge = mock(WorkflowBridge.class);
        when(bridge.isRemoteAvailable()).thenReturn(true);
        when(bridge.getRemoteActivityInstId("pi-degrade", "from", "admin")).thenReturn("remote-from");
        when(bridge.routeToWithType(anyString(), anyString(), anyString(), any(), any())).thenReturn(true);

        RouteToEngine engine = new RouteToEngine();
        engine.setWorkflowBridge(bridge);

        ProcessInstance inst = instance();
        boolean success = engine.executeRouteTo(inst, "from", "to", definition(ActivityType.TASK));

        assertTrue(success);
        assertFalse(engine.isLastRouteDegraded(), "映射命中时不得标记为降级");
        verify(bridge).routeToWithType(eq("remote-from"), eq("to"), eq("admin"), eq("TASK"), eq("SKILLS"));
    }
}
