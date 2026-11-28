package net.ooder.scene.flow.operation;

import net.ooder.bpm.enums.ActivityStatus;
import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.instance.SwimLaneInstance;
import net.ooder.scene.flow.operation.HumanOperationEngine.OperationResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ★ 委托行为判定环修复测试（F-D2/F-D3，闭环分析 GAP#1/#2/#6）。
 *
 * <p>验证 executeDelegate 消费用户选择（delegateContext.targetId）并写入生效目标；
 * executeApprove 消费 params.reason；二者均有 flow_step 之外的上下文留痕供 RouteToEngine 执行。</p>
 */
@DisplayName("委托/认可判定环：用户选择消费 + 留痕")
class HumanOperationDelegateTest {

    private static final String INST_ID = "inst-delegate-001";
    private static final String ACT_ID = "act_delegate_1";

    private final HumanOperationEngine engine = new HumanOperationEngine();

    private ProcessInstance newFixture(Map<String, Object> actConfig) {
        ActivityDefinition actDef = new ActivityDefinition();
        actDef.setActivityId(ACT_ID);
        actDef.setDisplayName("委托节点");
        actDef.setType(ActivityType.HUMAN);
        actDef.setHumanMode(ActivityDefinition.HumanMode.DELEGATE);
        actDef.setConfig(actConfig);

        ActivityInstance actInst = new ActivityInstance();
        actInst.setInstanceId(ACT_ID + "-inst");
        actInst.setActivityId(ACT_ID);
        actInst.setStatus(ActivityStatus.PAUSED);
        actInst.setActivityDefinition(actDef);

        ProcessInstance instance = new ProcessInstance();
        instance.setInstanceId(INST_ID);
        instance.setContext(new LinkedHashMap<>());
        SwimLaneInstance lane = new SwimLaneInstance();
        lane.setInstanceId("lane-1");
        lane.addActivity(actInst);
        instance.setSwimLaneInstances(new ArrayList<>(Collections.singletonList(lane)));
        return instance;
    }

    private Map<String, Object> delegateConfig() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("operations", Arrays.asList("DELEGATE_H2H", "DELEGATE_H2A"));
        Map<String, Object> h2h = new LinkedHashMap<>();
        h2h.put("targetActivityId", "act_from_designer");
        config.put("h2hConfig", h2h);
        return config;
    }

    @Test
    @DisplayName("★ 用户选择优先于 DESIGNER 预置目标（GAP#1/#2 判定环修复）")
    void user_target_wins_over_designer() {
        ProcessInstance instance = newFixture(delegateConfig());
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("delegateContext", Collections.singletonMap("targetId", "act_user_choice"));

        OperationResult r = engine.executeOperation(instance, ACT_ID,
            HumanOperationEngine.HumanOperation.DELEGATE_H2H, params);

        assertTrue(r.isSuccess(), r.getMessage());
        @SuppressWarnings("unchecked")
        Map<String, Object> effective = (Map<String, Object>)
            instance.getContext().get("_delegateConfig_" + ACT_ID);
        assertEquals("act_user_choice", effective.get("targetActivityId"),
            "用户选择必须覆盖 DESIGNER targetActivityId");
        assertEquals("act_user_choice", instance.getContext().get("_delegateTargetUser_" + ACT_ID));
        assertNotNull(instance.getContext().get("_delegatedFrom_" + ACT_ID));
        // DESIGNER 原始 config 不被改动
        assertEquals("act_from_designer",
            ((Map<String, Object>) instance.findActivityInstance(ACT_ID)
                .getActivityDefinition().getConfig().get("h2hConfig")).get("targetActivityId"));
    }

    @Test
    @DisplayName("用户未选择时回退 DESIGNER 预置目标（两合法来源，明确优先级）")
    void designer_target_used_when_no_user_choice() {
        ProcessInstance instance = newFixture(delegateConfig());

        OperationResult r = engine.executeOperation(instance, ACT_ID,
            HumanOperationEngine.HumanOperation.DELEGATE_H2H, new LinkedHashMap<>());

        assertTrue(r.isSuccess(), r.getMessage());
        assertTrue(r.getMessage().contains("act_from_designer"));
    }

    @Test
    @DisplayName("用户未选择且无 DESIGNER 目标 → 明确 fail（不再静默写无目标标记）")
    void missing_target_fails_explicitly() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("operations", Arrays.asList("DELEGATE_H2A"));
        config.put("h2aConfig", Collections.singletonMap("agentId", "agent-1"));
        ProcessInstance instance = newFixture(config);

        OperationResult r = engine.executeOperation(instance, ACT_ID,
            HumanOperationEngine.HumanOperation.DELEGATE_H2A, new LinkedHashMap<>());

        assertFalse(r.isSuccess());
        assertTrue(r.getMessage().contains("委托目标未指定"), r.getMessage());
        assertNull(instance.getContext().get("_delegatedFrom_" + ACT_ID), "失败不得写入委托标记");
    }

    @Test
    @DisplayName("APPROVE：params.reason(审批意见) 写入 _approveReason_（GAP#2 判定环）")
    void approve_consumes_reason() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("operations", Arrays.asList("APPROVE"));
        ProcessInstance instance = newFixture(config);

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("reason", "同意发布");

        OperationResult r = engine.executeOperation(instance, ACT_ID,
            HumanOperationEngine.HumanOperation.APPROVE, params);

        assertTrue(r.isSuccess(), r.getMessage());
        assertEquals("同意发布", instance.getContext().get("_approveReason_" + ACT_ID));
        assertNotNull(instance.getContext().get("_approvedActivity"));
        // ★ T3-2(2026-09-15): 常规审批/确认节点 APPROVE 不再 PENDING 化 —— 保持 PAUSED，
        //   交 ResumeService.resumeActivity 标准路径（完成活动 + 评估 approvalAction/userAction 转移条件）；
        //   旧行为(无条件 PENDING)会让 resumeActivity 既找不到 PAUSED 活动、B-5 兜底也扫不到 → 流程卡死。
        assertEquals(ActivityStatus.PAUSED,
            instance.findActivityInstance(ACT_ID).getStatus());
    }

    @Test
    @DisplayName("APPROVE（例外介入语境）：清阻断标记并 PAUSED → PENDING 交 RouteToEngine 重路由")
    void approve_intervention_flips_to_pending() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("operations", Arrays.asList("APPROVE", "INTERVENE_EXCEPTION"));
        ProcessInstance instance = newFixture(config);
        instance.getContext().put("_interventionRequired", Boolean.TRUE);
        instance.getContext().put("_routeBlocked_" + ACT_ID, "no_match");

        OperationResult r = engine.executeOperation(instance, ACT_ID,
            HumanOperationEngine.HumanOperation.APPROVE, new LinkedHashMap<>());

        assertTrue(r.isSuccess(), r.getMessage());
        assertNull(instance.getContext().get("_routeBlocked_" + ACT_ID), "阻断标记必须被清除");
        assertEquals(ActivityStatus.PENDING,
            instance.findActivityInstance(ACT_ID).getStatus(),
            "例外介入认可出口需 PENDING 化交由 RouteToEngine 重新路由");
    }
}
