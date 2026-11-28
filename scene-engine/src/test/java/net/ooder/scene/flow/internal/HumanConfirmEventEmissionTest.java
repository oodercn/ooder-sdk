package net.ooder.scene.flow.internal;

import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.sdk.context.ContextEvent;
import net.ooder.scene.core.context.event.ContextEventBus;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.instance.ProcessInstance;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ★ P1 产出点（human_confirm 事件）真实消费测试 —— 审计要求"每个测试用例覆盖真实消费"。
 *
 * <p>方式：{@code SseEventEmitter.emitHumanConfirmRequiredEvent} 经
 * {@link ContextEventBus#publish} 发布后，用 {@link ContextEventBus#getEventHistory(contextId)}
 * 同步读取（与 StudioChatRouter / ChatContextManager 等 SSE 桥消费端同源通道），
 * 逐字段验证事件载荷契约 —— 而非仅测私有方法。</p>
 *
 * <p>覆盖：定位键（processInstanceId/activityId/activityInstId/confirmId）、
 * humanMode+uiType 双字段、模式专属白名单透传、**白名单外配置键不得泄漏**、
 * 默认 message 注入、事件类型 HUMAN_CONFIRM_REQUIRED。</p>
 */
@DisplayName("P1 human_confirm 事件真实消费契约")
class HumanConfirmEventEmissionTest {

    private final SseEventEmitter emitter = new SseEventEmitter();
    private static final String INST_ID = "inst-test-001";
    private static final String ACT_ID = "act_h_test";

    @AfterEach
    void cleanup() {
        ContextEventBus.getInstance().clearHistory(INST_ID);
    }

    private ActivityDefinition newDef(ActivityDefinition.HumanMode mode, Map<String, Object> config) {
        ActivityDefinition actDef = new ActivityDefinition();
        actDef.setActivityId(ACT_ID);
        actDef.setDisplayName("测试审批节点");
        actDef.setType(ActivityType.HUMAN);
        actDef.setHumanMode(mode);
        actDef.setConfig(config);
        return actDef;
    }

    private ContextEvent emit(ActivityDefinition actDef) {
        ProcessInstance instance = new ProcessInstance();
        instance.setInstanceId(INST_ID);
        instance.setContext(new LinkedHashMap<>());
        // actInstance=null → 走合成 activityInstId 分支（前端渲染锚点兜底）
        emitter.emitHumanConfirmRequiredEvent(instance, null, actDef,
            actDef.getHumanMode() != null ? actDef.getHumanMode() : ActivityDefinition.HumanMode.CONFIRM);
        List<ContextEvent> history = ContextEventBus.getInstance().getEventHistory(INST_ID);
        assertFalse(history.isEmpty(), "事件应已发布到 ContextEventBus");
        ContextEvent last = history.get(history.size() - 1);
        assertEquals(ContextEvent.Type.HUMAN_CONFIRM_REQUIRED, last.getType(),
            "事件类型必须是 HUMAN_CONFIRM_REQUIRED");
        return last;
    }

    @Test
    @DisplayName("APPROVAL：定位键+模式键+白名单透传+默认message；白名单外键（secretKey）不泄漏")
    void approval_event_payload_contract() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("approvers", Arrays.asList(
            Collections.singletonMap("userId", "u1")));
        config.put("approvalLevel", 2);
        config.put("secretKey", "LEAK-MUST-NOT-APPEAR"); // 白名单外

        ContextEvent event = emit(newDef(ActivityDefinition.HumanMode.APPROVAL, config));
        Map<String, Object> data = event.getData();

        // 定位键（前端渲染锚点 + 去重 + 回传）
        assertEquals(INST_ID, data.get("processInstanceId"));
        assertEquals(ACT_ID, data.get("activityId"));
        assertNotNull(data.get("activityInstId"), "activityInstId 必填（合成兜底）");
        assertEquals(INST_ID, data.get("confirmId"), "confirmId=processInstanceId（/confirm 按实例 resume 契约）");
        // 模式键双字段（P1=uiType）
        assertEquals("APPROVAL", data.get("humanMode"));
        assertEquals("approval_panel", data.get("uiType"));
        // 白名单透传
        assertEquals(config.get("approvers"), data.get("approvers"));
        assertEquals(2, data.get("approvalLevel"));
        // ★ 白名单外键不得泄漏
        assertFalse(data.containsKey("secretKey"), "白名单外配置键泄漏到 SSE 事件");
        // 默认 message 注入（config 无 message）
        String msg = String.valueOf(data.get("message"));
        assertTrue(msg.contains("请审批"), "默认 message 应按模式生成，实际=" + msg);
    }

    @Test
    @DisplayName("FORM：formSchema+fields 双键透传（前端按 formSchema||fields 优先级取用）")
    void form_event_payload_contract() {
        Map<String, Object> config = new LinkedHashMap<>();
        List<Object> schema = new ArrayList<>();
        schema.add(Collections.singletonMap("field", "amount"));
        config.put("formSchema", schema);
        config.put("fields", Arrays.asList(Collections.singletonMap("field", "legacy")));

        ContextEvent event = emit(newDef(ActivityDefinition.HumanMode.FORM, config));
        Map<String, Object> data = event.getData();

        assertEquals("form_panel", data.get("uiType"));
        assertEquals("FORM", data.get("humanMode"));
        assertEquals(schema, data.get("formSchema"));
        assertEquals(config.get("fields"), data.get("fields"));
        assertFalse(data.containsKey("formSubmitEndpoint"), "伪配置 formSubmitEndpoint 已删除");
        String msg = String.valueOf(data.get("message"));
        assertTrue(msg.contains("请填写表单"), "实际=" + msg);
    }

    @Test
    @DisplayName("CONFIRM：不携带模式专属键；message 默认=『displayName — 请确认是否继续』")
    void confirm_event_payload_contract() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("approvers", Arrays.asList("u1")); // 非本模式属性不得透传
        config.put("message", "自定义确认文案");       // 显式 message 优先

        ContextEvent event = emit(newDef(ActivityDefinition.HumanMode.CONFIRM, config));
        Map<String, Object> data = event.getData();

        assertEquals("confirm_panel", data.get("uiType"));
        assertFalse(data.containsKey("approvers"), "CONFIRM 模式不应透传 approvers");
        assertEquals("自定义确认文案", data.get("message"), "显式 message 优先于默认注入");
    }

    @Test
    @DisplayName("EXCEPTION_INTERVENTION：uiType=exception_panel（bug-1 事件级回归）")
    void exception_event_uiType() {
        ContextEvent event = emit(newDef(ActivityDefinition.HumanMode.EXCEPTION_INTERVENTION,
            Collections.emptyMap()));
        Map<String, Object> data = event.getData();
        assertEquals("exception_panel", data.get("uiType"));
        assertEquals("EXCEPTION_INTERVENTION", data.get("humanMode"));
        String msg = String.valueOf(data.get("message"));
        assertTrue(msg.contains("请干预"), "实际=" + msg);
    }
}
