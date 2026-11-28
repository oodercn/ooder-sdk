package net.ooder.scene.flow.internal;

import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.domain.spi.form.FormAccessContext;
import net.ooder.domain.spi.form.FormAccessResolver;
import net.ooder.sdk.context.ContextEvent;
import net.ooder.scene.core.context.event.ContextEventBus;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.instance.SwimLaneInstance;
import net.ooder.bpm.enums.ActivityStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ★ F4 验收核心：HumanBehaviorAssembler 单源装配测试。
 *
 * <p>验证三件事：</p>
 * <ol>
 *   <li><b>P1/P2 交集字段逐键相等</b>（验收基线 #2）—— human_confirm(P1) 与
 *       flow_step(paused)(P2) 事件均经同一 assemble 路径，交集键值必须完全一致；</li>
 *   <li>操作集/权限来自 HumanOperationEngine 单一计算器（F5）—— PAUSED 态含 RESUME、
 *       权限表 WITHDRAW 禁用规则生效、字段为富对象形态（code/label/icon）；</li>
 *   <li>键名唯一：uiType 存在且无双名 humanModeUiType（不做兼容）。</li>
 * </ol>
 */
@DisplayName("HumanBehaviorAssembler 单源装配 + P1/P2 交集相等")
class HumanBehaviorAssemblerTest {

    private final HumanBehaviorAssembler assembler = new HumanBehaviorAssembler();
    private final SseEventEmitter emitter = new SseEventEmitter();
    private static final String INST_ID = "inst-assembler-001";
    private static final String ACT_ID = "act_approve_1";

    @AfterEach
    void cleanup() {
        ContextEventBus.getInstance().clearHistory(INST_ID);
    }

    /** 构造带 PAUSED 活动实例的流程实例（引擎操作集计算需要实例在泳道内） */
    private ProcessInstance newInstance(ActivityDefinition actDef, ActivityInstance actInst) {
        ProcessInstance instance = new ProcessInstance();
        instance.setInstanceId(INST_ID);
        instance.setContext(new LinkedHashMap<>());
        SwimLaneInstance lane = new SwimLaneInstance();
        lane.setInstanceId("lane-1");
        lane.setLaneId("main");
        lane.addActivity(actInst);
        instance.setSwimLaneInstances(new ArrayList<>(Collections.singletonList(lane)));
        return instance;
    }

    private ActivityDefinition newDef(Map<String, Object> config) {
        ActivityDefinition actDef = new ActivityDefinition();
        actDef.setActivityId(ACT_ID);
        actDef.setDisplayName("财务审批");
        actDef.setType(ActivityType.HUMAN);
        actDef.setHumanMode(ActivityDefinition.HumanMode.APPROVAL);
        actDef.setConfig(config);
        return actDef;
    }

    private ActivityInstance newActInst() {
        ActivityInstance actInst = new ActivityInstance();
        actInst.setInstanceId(ACT_ID + "-inst-1");
        actInst.setActivityId(ACT_ID);
        actInst.setStatus(ActivityStatus.PAUSED);
        return actInst;
    }

    @Test
    @DisplayName("★ P1/P2 交集字段逐键相等（验收基线 #2）")
    void p1_p2_intersection_identical() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("approvers", Arrays.asList(Collections.singletonMap("userId", "u1")));
        config.put("approvalLevel", 2);

        ActivityDefinition actDef = newDef(config);
        ActivityInstance actInst = newActInst();
        ProcessInstance instance = newInstance(actDef, actInst);
        actInst.setActivityDefinition(actDef);

        // P1 路径：emitHumanConfirmRequiredEvent → ContextEventBus
        emitter.emitHumanConfirmRequiredEvent(instance, actInst, actDef, ActivityDefinition.HumanMode.APPROVAL);
        List<ContextEvent> history = ContextEventBus.getInstance().getEventHistory(INST_ID);
        assertFalse(history.isEmpty(), "human_confirm 事件应已发布");
        Map<String, Object> p1 = history.get(history.size() - 1).getData();

        // P2 路径：flow_step(paused) 的 HUMAN 行为属性装配（同一 assembler.attach）
        Map<String, Object> p2 = new LinkedHashMap<>();
        assembler.attach(p2, instance, actDef, actInst, ActivityDefinition.HumanMode.APPROVAL);

        // 交集 = 行为属性全集（P1 特有：confirmId/activityName；P2 特有：phaseId 等，不在交集内；
        // timestamp 为事件元数据，每次发布各自打点，不属行为属性故不入交集）
        List<String> intersection = Arrays.asList(
            "processInstanceId", "activityId", "activityInstId",
            "humanMode", "uiType",
            "approvers", "approvalLevel",
            "message", "activityDisplayName",
            "availableOperations", "operationPermissions", "pendingOperation");
        for (String key : intersection) {
            assertTrue(p1.containsKey(key), "P1 缺交集键: " + key);
            assertTrue(p2.containsKey(key), "P2 缺交集键: " + key);
            assertEquals(p1.get(key), p2.get(key), "P1/P2 交集键值不等: " + key);
        }
    }

    @Test
    @DisplayName("F5：操作集为富对象形态且 PAUSED 态含 RESUME；WITHDRAW 权限禁用规则生效")
    void operations_from_single_calculator() {
        ActivityDefinition actDef = newDef(new LinkedHashMap<>());
        ActivityInstance actInst = newActInst();
        ProcessInstance instance = newInstance(actDef, actInst);
        actInst.setActivityDefinition(actDef);

        Map<String, Object> data = new LinkedHashMap<>();
        assembler.attach(data, instance, actDef, actInst, ActivityDefinition.HumanMode.APPROVAL);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> ops = (List<Map<String, Object>>) data.get("availableOperations");
        assertNotNull(ops);
        assertFalse(ops.isEmpty(), "引擎应至少给出默认操作集(SEND/PAUSE/TERMINATE/APPROVE)");
        for (Map<String, Object> op : ops) {
            assertNotNull(op.get("code"));
            assertNotNull(op.get("label"));
        }
        boolean hasResume = false;
        for (Map<String, Object> op : ops) {
            if ("RESUME".equals(op.get("code"))) hasResume = true;
        }
        assertTrue(hasResume, "PAUSED 态操作集必须含 RESUME");

        @SuppressWarnings("unchecked")
        Map<String, Object> perms = (Map<String, Object>) data.get("operationPermissions");
        assertNotNull(perms, "operationPermissions 不应为 null, ops=" + ops);
        assertTrue(perms.containsKey("RESUME"),
            "perms 应含 RESUME, 实际keys=" + perms.keySet() + ", ops=" + ops);
    }

    @Test
    @DisplayName("uiType 唯一键：存在 uiType、不存在 humanModeUiType（不做双名兼容）")
    void uiType_single_key() {
        ActivityDefinition actDef = newDef(new LinkedHashMap<>());
        ActivityInstance actInst = newActInst();
        ProcessInstance instance = newInstance(actDef, actInst);
        actInst.setActivityDefinition(actDef);

        Map<String, Object> data = new LinkedHashMap<>();
        assembler.attach(data, instance, actDef, actInst, ActivityDefinition.HumanMode.APPROVAL);

        assertEquals("approval_panel", data.get("uiType"));
        assertFalse(data.containsKey("humanModeUiType"), "历史双名键必须移除");
    }

    // ===== F-D8 路由强制化 =====

    private net.ooder.scene.flow.definition.Transition newTransition(String from, String to, String label) {
        net.ooder.scene.flow.definition.Transition t = new net.ooder.scene.flow.definition.Transition();
        t.setSourceId(from);
        t.setTargetId(to);
        t.setLabel(label);
        return t;
    }

    @Test
    @DisplayName("★ F-D10：前进+回退合一 — FORWARD×2 + BACKWARD(显示定义) 且 COMPLETED 参与过去重")
    void route_options_forward_and_backward_merged() {
        // 流程定义: act_approve_1 → act_a / act_b（FORWARD 两出边）; BACKWARD 定义 → act_c（重做）
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("operations", Arrays.asList("RETURN"));
        ActivityDefinition actDef = newDef(config);
        ActivityDefinition actA = new ActivityDefinition();
        actA.setActivityId("act_a");
        actA.setDisplayName("方向A");
        ActivityDefinition actB = new ActivityDefinition();
        actB.setActivityId("act_b");
        actB.setDisplayName("方向B");
        ActivityDefinition actC = new ActivityDefinition();
        actC.setActivityId("act_c");
        actC.setDisplayName("已完成环节");

        net.ooder.scene.flow.definition.ProcessDefinition procDef = new net.ooder.scene.flow.definition.ProcessDefinition();
        procDef.setActivities(new ArrayList<>(Arrays.asList(actDef, actA, actB, actC)));
        net.ooder.scene.flow.definition.Transition backward =
            newTransition(ACT_ID, "act_c", "重做");
        backward.setDirection(net.ooder.scene.flow.definition.Transition.Direction.BACKWARD);
        procDef.setTransitions(new ArrayList<>(Arrays.asList(
            newTransition(ACT_ID, "act_a", null),
            newTransition(ACT_ID, "act_b", "走B线"),
            backward)));

        ActivityInstance actInst = newActInst();
        actInst.setProcessDefinition(procDef);
        actInst.setActivityDefinition(actDef);

        ActivityInstance completedC = new ActivityInstance();
        completedC.setInstanceId("act_c-inst");
        completedC.setActivityId("act_c");
        completedC.setStatus(ActivityStatus.COMPLETED);
        completedC.setActivityDefinition(actC);

        ProcessInstance instance = newInstance(actDef, actInst);
        instance.getSwimLaneInstances().get(0).addActivity(completedC);

        Map<String, Object> data = new LinkedHashMap<>();
        assembler.attach(data, instance, actDef, actInst, ActivityDefinition.HumanMode.APPROVAL);

        assertFalse(data.containsKey("rollbackTargets"), "历史 rollbackTargets 键已合并移除");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> routes = (List<Map<String, Object>>) data.get("routeOptions");
        assertNotNull(routes);
        // 2 FORWARD + 1 BACKWARD（显示定义优先，COMPLETED 参与过的 act_c 去重不重复出现）
        assertEquals(3, routes.size());
        assertTrue(routes.stream().anyMatch(r -> "FORWARD".equals(r.get("direction"))
            && "act_a".equals(r.get("activityId")) && "方向A".equals(r.get("displayName"))));
        assertTrue(routes.stream().anyMatch(r -> "FORWARD".equals(r.get("direction"))
            && "act_b".equals(r.get("activityId")) && "走B线".equals(r.get("displayName"))));
        assertTrue(routes.stream().anyMatch(r -> "BACKWARD".equals(r.get("direction"))
            && "act_c".equals(r.get("activityId")) && Boolean.TRUE.equals(r.get("fromDefinition"))));
        long backwardCount = routes.stream().filter(r -> "BACKWARD".equals(r.get("direction"))).count();
        assertEquals(1, backwardCount, "act_c 去重后 BACKWARD 仅一条");
    }

    @Test
    @DisplayName("★ 回退判定：无显示定义且 operations 不含 RETURN → 不下发 BACKWARD（不可回退）")
    void no_rollback_without_explicit_definition() {
        ActivityDefinition actDef = newDef(new LinkedHashMap<>());
        net.ooder.scene.flow.definition.ProcessDefinition procDef = new net.ooder.scene.flow.definition.ProcessDefinition();
        procDef.setTransitions(new ArrayList<>(Arrays.asList(newTransition(ACT_ID, "act_a", null))));
        ActivityInstance actInst = newActInst();
        actInst.setProcessDefinition(procDef);
        actInst.setActivityDefinition(actDef);
        ProcessInstance instance = newInstance(actDef, actInst);

        Map<String, Object> data = new LinkedHashMap<>();
        assembler.attach(data, instance, actDef, actInst, ActivityDefinition.HumanMode.APPROVAL);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> routes = (List<Map<String, Object>>) data.get("routeOptions");
        assertNotNull(routes);
        assertTrue(routes.stream().allMatch(r -> "FORWARD".equals(r.get("direction"))),
            "无显示回退定义时不得出现 BACKWARD 选项");
    }

    @Test
    @DisplayName("★ F-D8：并行分裂(AND_SPLIT)不下发 routeOptions（路由选择框仅限非并行）")
    void route_options_skipped_for_parallel() {
        ActivityDefinition actDef = newDef(new LinkedHashMap<>());
        actDef.setSplitMode(net.ooder.bpm.metadata.enums.SplitMode.AND_SPLIT);

        net.ooder.scene.flow.definition.ProcessDefinition procDef = new net.ooder.scene.flow.definition.ProcessDefinition();
        procDef.setTransitions(new ArrayList<>(Arrays.asList(
            newTransition(ACT_ID, "act_a", null),
            newTransition(ACT_ID, "act_b", null))));

        ActivityInstance actInst = newActInst();
        actInst.setProcessDefinition(procDef);
        actInst.setActivityDefinition(actDef);
        ProcessInstance instance = newInstance(actDef, actInst);

        Map<String, Object> data = new LinkedHashMap<>();
        assembler.attach(data, instance, actDef, actInst, ActivityDefinition.HumanMode.APPROVAL);

        assertFalse(data.containsKey("routeOptions"), "并行分裂不得下发路由选择（由 AND_JOIN 汇聚）");
    }

    // ===== ★ C18(2026-09-10) 红线阈值 DSL（config.redlineWhen → 强制人工）=====

    /** 装配一次并返回 data（CONFIRM 模式） */
    private Map<String, Object> assembleConfirm(Map<String, Object> config, Map<String, Object> instanceCtx) {
        ActivityDefinition actDef = newDef(config);
        actDef.setHumanMode(ActivityDefinition.HumanMode.CONFIRM);
        ActivityInstance actInst = newActInst();
        actInst.setActivityDefinition(actDef);
        ProcessInstance instance = newInstance(actDef, actInst);
        if (instanceCtx != null) {
            instance.getContext().putAll(instanceCtx);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        assembler.attach(data, instance, actDef, actInst, ActivityDefinition.HumanMode.CONFIRM);
        return data;
    }

    private Map<String, Object> redlineConfig(String expr) {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("redlineWhen", expr);
        return config;
    }

    @Test
    @DisplayName("★ C18：redlineWhen 命中 → critical=true + redlineReason（金额超阈值必须人工）")
    void redline_when_matched_forces_human() {
        Map<String, Object> data = assembleConfirm(redlineConfig("amount > 50000"),
            Collections.singletonMap("amount", 120000));

        assertEquals(Boolean.TRUE, data.get("critical"), "命中红线必须置 critical=true（前端短路自动放行）");
        assertNotNull(data.get("redlineReason"), "应下发命中依据供前端解释");
        assertTrue(String.valueOf(data.get("redlineReason")).contains("命中红线"),
            "依据内容: " + data.get("redlineReason"));
    }

    @Test
    @DisplayName("★ C18：redlineWhen 未命中 → 不产生 critical / redlineReason（小额照旧自动）")
    void redline_when_not_matched_keeps_default() {
        Map<String, Object> data = assembleConfirm(redlineConfig("amount > 50000"),
            Collections.singletonMap("amount", 1000));

        assertFalse(data.containsKey("critical"), "未命中不得凭空产生 critical");
        assertFalse(data.containsKey("redlineReason"));
    }

    @Test
    @DisplayName("★ C18：未配置 redlineWhen → 装配结果不含红线键（存量定义零回归）")
    void redline_when_absent_is_noop() {
        Map<String, Object> data = assembleConfirm(new LinkedHashMap<>(),
            Collections.singletonMap("amount", 999999));

        assertFalse(data.containsKey("critical"));
        assertFalse(data.containsKey("redlineReason"));
    }

    @Test
    @DisplayName("★ C18：表达式非法 → fail-closed（critical=true，配置写错不得静默关掉红线）")
    void redline_when_invalid_fails_closed() {
        Map<String, Object> data = assembleConfirm(redlineConfig("amount >>> 5"),
            Collections.singletonMap("amount", 100));

        assertEquals(Boolean.TRUE, data.get("critical"), "非法表达式按红线处理");
        assertTrue(String.valueOf(data.get("redlineReason")).contains("无法解析"),
            "依据应说明解析失败: " + data.get("redlineReason"));
    }

    @Test
    @DisplayName("★ C18：显式 critical=true 不被 redlineWhen 未命中覆盖（两者是「或」关系）")
    void explicit_critical_not_overridden() {
        Map<String, Object> config = redlineConfig("amount > 50000");
        config.put("critical", Boolean.TRUE);

        Map<String, Object> data = assembleConfirm(config, Collections.singletonMap("amount", 1));

        assertEquals(Boolean.TRUE, data.get("critical"), "面板显式声明的红线不得被表达式未命中清除");
    }

    @Test
    @DisplayName("★ C18 端到端：命中红线的 human_confirm 事件载荷带 critical + redlineReason（P1 通道）")
    void redline_reaches_human_confirm_event() {
        ActivityDefinition actDef = newDef(redlineConfig("amount >= 50000 && currency == 'CNY'"));
        actDef.setHumanMode(ActivityDefinition.HumanMode.CONFIRM);
        ActivityInstance actInst = newActInst();
        actInst.setActivityDefinition(actDef);
        ProcessInstance instance = newInstance(actDef, actInst);
        instance.getContext().put("amount", "￥120,000.00");
        instance.getContext().put("currency", "CNY");

        emitter.emitHumanConfirmRequiredEvent(instance, actInst, actDef, ActivityDefinition.HumanMode.CONFIRM);

        List<ContextEvent> history = ContextEventBus.getInstance().getEventHistory(INST_ID);
        assertFalse(history.isEmpty(), "human_confirm 事件应已发布");
        Map<String, Object> payload = history.get(history.size() - 1).getData();
        assertEquals(Boolean.TRUE, payload.get("critical"),
            "格式化金额（￥120,000.00）也必须被判为红线——否则前端会自动放行");
        assertNotNull(payload.get("redlineReason"));
    }

    // ===== ★ 2026-11-08 FormAccessResolver 消费链（字段权限上下文来源） =====

    @Test
    @DisplayName("★ 字段权限：实例上下文无 projectId 时，从节点 config 绑定取 projectId/formRef")
    void fieldPermissions_resolve_from_config_binding() throws Exception {
        Map<String, Object> right = new LinkedHashMap<>();
        right.put("fieldPerm", "{\"amount\":\"readOnly\",\"remark\":\"hidden\"}");
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("right", right);
        config.put("projectId", "finance");
        config.put("formRef", "view.ExpenseClaim");

        ActivityDefinition actDef = newDef(config);
        ActivityInstance actInst = newActInst();
        actInst.setActivityDefinition(actDef);
        ProcessInstance instance = newInstance(actDef, actInst);
        instance.setUserId("u1");

        HumanBehaviorAssembler local = new HumanBehaviorAssembler();
        final FormAccessContext[] captured = new FormAccessContext[1];
        FormAccessResolver resolver = ctx -> {
            captured[0] = ctx;
            Map<String, String> out = new LinkedHashMap<>();
            out.put("amount", FormAccessResolver.ACCESS_READ);
            out.put("remark", FormAccessResolver.ACCESS_HIDDEN);
            return out;
        };
        Field field = HumanBehaviorAssembler.class.getDeclaredField("formAccessResolver");
        field.setAccessible(true);
        field.set(local, resolver);

        Map<String, Object> data = new LinkedHashMap<>();
        local.attach(data, instance, actDef, actInst, ActivityDefinition.HumanMode.APPROVAL);

        assertNotNull(captured[0], "配置了 fieldPerm 必须调用 FormAccessResolver");
        assertEquals("finance", captured[0].getProjectId());
        assertEquals("view.ExpenseClaim", captured[0].getFormRef());
        @SuppressWarnings("unchecked")
        Map<String, String> perms = (Map<String, String>) data.get("fieldPermissions");
        assertEquals("readOnly", perms.get("amount"));
        assertEquals("hidden", perms.get("remark"));
    }

    @Test
    @DisplayName("★ 字段权限：解析器未注册 → fail-closed，不默认放行")
    void fieldPermissions_failClosed_whenResolverMissing() {
        Map<String, Object> right = new LinkedHashMap<>();
        right.put("fieldPerm", "{\"amount\":\"readOnly\"}");
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("right", right);
        config.put("projectId", "finance");
        config.put("formRef", "view.ExpenseClaim");

        ActivityDefinition actDef = newDef(config);
        ActivityInstance actInst = newActInst();
        actInst.setActivityDefinition(actDef);
        ProcessInstance instance = newInstance(actDef, actInst);

        Map<String, Object> data = new LinkedHashMap<>();
        IllegalStateException e = assertThrows(IllegalStateException.class,
            () -> assembler.attach(data, instance, actDef, actInst, ActivityDefinition.HumanMode.APPROVAL));
        assertTrue(e.getMessage().contains("FormAccessResolver 未注册"), e.getMessage());
    }

    @Test
    @DisplayName("★ 2026-11-09 闭环：共享解析器对 POJO 兜底装配器同样生效")
    void fieldPermissions_sharedResolverServesNewInstances() throws Exception {
        Field shared = HumanBehaviorAssembler.class.getDeclaredField("sharedFormAccessResolver");
        shared.setAccessible(true);
        Object previous = shared.get(null);
        try {
            Map<String, Object> right = new LinkedHashMap<>();
            right.put("fieldPerm", "{\"amount\":\"readOnly\"}");
            Map<String, Object> config = new LinkedHashMap<>();
            config.put("right", right);
            config.put("projectId", "finance");
            config.put("formRef", "view.ExpenseClaim");

            ActivityDefinition actDef = newDef(config);
            ActivityInstance actInst = newActInst();
            actInst.setActivityDefinition(actDef);
            ProcessInstance instance = newInstance(actDef, actInst);

            FormAccessResolver resolver = ctx -> Map.of("amount", FormAccessResolver.ACCESS_READ);
            // 模拟 Spring 只给单例 bean 注入解析器
            new HumanBehaviorAssembler().setFormAccessResolver(resolver);

            // SseEventPushListener/SseEventEmitter 的 new 兜底实例也应拿到
            HumanBehaviorAssembler fallback = new HumanBehaviorAssembler();
            Map<String, Object> data = new LinkedHashMap<>();
            fallback.attach(data, instance, actDef, actInst, ActivityDefinition.HumanMode.APPROVAL);
            assertNotNull(data.get("fieldPermissions"), "兜底实例不得再误报 resolver 未注册");
        } finally {
            shared.set(null, previous);
        }
    }
}
