package net.ooder.scene.flow;

import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.bpm.metadata.enums.SplitMode;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.definition.Transition;
import net.ooder.scene.flow.instance.ProcessInstance;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * ★ 2026-11-11（条件路由专项）：TASK 出边条件求值测试。
 *
 * <p>背景：bridge 只返回"定义级候选"，不做条件决策；RouteToEngine 此前直接按 XOR 取第一条，
 * 导致 {@code tables != null} 这类条件被忽略 —— DBFirst 在 tables 为空时仍推进到下游，
 * 最终 stage5 跳过、产物为 0。</p>
 *
 * <p>本用例钉住：条件不命中 → 走默认兜底边（END=归档）；条件命中 → 自动推进到目标活动。</p>
 */
@DisplayName("RouteToEngine 条件路由：tables != null")
class RouteToEngineConditionTest {

    private static ActivityDefinition activity(String id, ActivityType type) {
        ActivityDefinition a = new ActivityDefinition();
        a.setActivityId(id);
        a.setDisplayName(id);
        a.setType(type);
        a.setSplitMode(SplitMode.XOR_SPLIT);
        return a;
    }

    private static Transition transition(String id, String source, String target, String condition, int priority) {
        Transition t = new Transition();
        t.setTransitionId(id);
        t.setSourceId(source);
        t.setTargetId(target);
        t.setCondition(condition);
        t.setPriority(priority);
        t.setDirection(Transition.Direction.FORWARD);
        return t;
    }

    private static ProcessDefinition definition() {
        ProcessDefinition def = ProcessDefinition.builder()
                .definitionId("dbfirst-test")
                .addTransition(transition("t_tables_to_relation", "tables-query", "relation-analyze",
                        "tables != null", 999))
                .addTransition(transition("t_tables_default", "tables-query", "end_node", "", 1999))
                .build();
        List<ActivityDefinition> activities = new ArrayList<>(Arrays.asList(
                activity("tables-query", ActivityType.TASK),
                activity("relation-analyze", ActivityType.TASK),
                activity("end_node", ActivityType.END)));
        def.setActivities(activities);
        return def;
    }

    private static ProcessInstance instance(Map<String, Object> context) {
        ProcessInstance instance = new ProcessInstance();
        instance.setInstanceId("pi-route-condition");
        instance.setDefinitionId("dbfirst-test");
        instance.setContext(context);
        return instance;
    }

    @Test
    @DisplayName("tables 为空：条件不命中 → 走默认兜底边归档")
    void tablesNullGoesDefaultArchive() {
        ProcessDefinition def = definition();
        ActivityRouteResult result = new RouteToEngine().resolveRoute(
                instance(new HashMap<>()), def, def.findActivity("tables-query").orElseThrow(), null);

        assertEquals(ActivityRouteResult.RouteAction.ARCHIVE, result.getAction(),
                "tables 为空时不得推进到 relation-analyze，应由默认兜底边归档");
    }

    @Test
    @DisplayName("tables 非空：条件命中 → 自动推进到 relation-analyze")
    void tablesPresentAdvancesToRelation() {
        ProcessDefinition def = definition();
        Map<String, Object> ctx = new HashMap<>();
        ctx.put("tables", Arrays.asList(new HashMap<String, Object>()));

        ActivityRouteResult result = new RouteToEngine().resolveRoute(
                instance(ctx), def, def.findActivity("tables-query").orElseThrow(), null);

        assertEquals(ActivityRouteResult.RouteAction.AUTO_ADVANCE, result.getAction());
        assertEquals("relation-analyze", result.getNextActivityId());
        assertEquals("t_tables_to_relation", result.getTransitionId());
    }
}
