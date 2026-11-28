package net.ooder.scene.flow;

import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.remote.WorkflowBridge;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ★ E 批（2026-11-06）：办理人"创建时一次写对" + fail-closed 口径。
 *
 * <ul>
 *   <li>配置里有几个 USER 办理人就传几个（不再截断为首个）；</li>
 *   <li>一个都解析不了 ⇒ 整条活动不创建：不调用 routeToWithAssignees，executeRouteTo 返回 false。</li>
 * </ul>
 */
class RouteToEnginePerformerResolveTest {

    private ProcessDefinition definitionWithPerformers(String... performerIds) {
        ActivityDefinition target = new ActivityDefinition();
        target.setActivityId("__apply");
        target.setType(ActivityType.HUMAN);

        List<Map<String, Object>> performers = new ArrayList<>();
        for (String id : performerIds) {
            Map<String, Object> p = new HashMap<>();
            p.put("performerType", "USER");
            p.put("performerId", id);
            p.put("performerName", id);
            performers.add(p);
        }
        Map<String, Object> config = new HashMap<>();
        config.put("performerList", performers);
        target.setConfig(config);

        ProcessDefinition definition = new ProcessDefinition();
        definition.setDefinitionId("doc-leave-approval");
        definition.setActivities(Collections.singletonList(target));
        return definition;
    }

    private ProcessInstance instance() {
        ProcessInstance instance = new ProcessInstance();
        instance.setInstanceId("pi-test");
        instance.setUserId("admin");
        Map<String, Object> ctx = new HashMap<>();
        Map<String, String> actMap = new HashMap<>();
        actMap.put("apply", "remote-ai-apply");
        ctx.put("_remoteActivityInstMap", actMap);
        instance.setContext(ctx);
        return instance;
    }

    @Test
    @DisplayName("全部办理人解析失败 → 整条活动不创建（不调 routeToWithAssignees，返回 false）")
    void allUnresolvedSkipsActivityCreation() {
        WorkflowBridge bridge = mock(WorkflowBridge.class);
        when(bridge.isRemoteAvailable()).thenReturn(true);
        when(bridge.resolvePersons(anyList())).thenReturn(Collections.emptyList());

        RouteToEngine engine = new RouteToEngine();
        engine.setWorkflowBridge(bridge);

        boolean success = engine.executeRouteTo(instance(), "apply", "__apply",
                definitionWithPerformers("hft-doc-02", "admin"));

        assertFalse(success);
        verify(bridge, never()).routeToWithAssignees(anyString(), anyString(), anyString(), anyList());
        verify(bridge, never()).routeTo(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("多办理人保真透传：配置 2 个就传 2 个（不截断为首个）")
    void multiplePerformersPassedThrough() {
        WorkflowBridge bridge = mock(WorkflowBridge.class);
        when(bridge.isRemoteAvailable()).thenReturn(true);
        when(bridge.resolvePersons(anyList())).thenReturn(java.util.Arrays.asList("hft-doc-02", "admin"));
        when(bridge.routeToWithAssignees(anyString(), anyString(), anyString(), anyList())).thenReturn(true);

        RouteToEngine engine = new RouteToEngine();
        engine.setWorkflowBridge(bridge);

        boolean success = engine.executeRouteTo(instance(), "apply", "__apply",
                definitionWithPerformers("hft-doc-02", "admin"));

        assertTrue(success);
        verify(bridge).routeToWithAssignees(eq("remote-ai-apply"), eq("__apply"), eq("admin"),
                eq(java.util.Arrays.asList("hft-doc-02", "admin")));
    }

    @Test
    @DisplayName("部分可解析：只写可解析者（不因个别失败而整条不建）")
    void partiallyResolvedStillCreatesActivity() {
        WorkflowBridge bridge = mock(WorkflowBridge.class);
        when(bridge.isRemoteAvailable()).thenReturn(true);
        when(bridge.resolvePersons(anyList())).thenReturn(Collections.singletonList("admin"));
        when(bridge.routeToWithAssignees(anyString(), anyString(), anyString(), anyList())).thenReturn(true);

        RouteToEngine engine = new RouteToEngine();
        engine.setWorkflowBridge(bridge);

        boolean success = engine.executeRouteTo(instance(), "apply", "__apply",
                definitionWithPerformers("hft-doc-02", "admin"));

        assertTrue(success);
        verify(bridge).routeToWithAssignees(anyString(), anyString(), anyString(),
                eq(Collections.singletonList("admin")));
        verify(bridge, never()).routeTo(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("无 performerList 配置 → 保持既有路径（不触发 resolvePersons）")
    void noPerformerConfigKeepsLegacyPath() {
        WorkflowBridge bridge = mock(WorkflowBridge.class);
        when(bridge.isRemoteAvailable()).thenReturn(true);
        when(bridge.routeToWithType(anyString(), anyString(), anyString(), any(), any())).thenReturn(true);

        RouteToEngine engine = new RouteToEngine();
        engine.setWorkflowBridge(bridge);

        ProcessDefinition definition = definitionWithPerformers();
        boolean success = engine.executeRouteTo(instance(), "apply", "__apply", definition);

        assertTrue(success);
        verify(bridge, never()).resolvePersons(anyList());
        verify(bridge, never()).routeToWithAssignees(anyString(), anyString(), anyString(), anyList());
    }
}
