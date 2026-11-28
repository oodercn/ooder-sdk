package net.ooder.scene.flow.internal;

import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.operation.HumanContextHelper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * HUMAN 行为委托与上下文注入测试（独立测试环境，不依赖服务器/LLM）。
 *
 * <p>验证三件事：</p>
 * <ol>
 *   <li>resolveHumanModeUiType 各实现（SseEventEmitter / HumanEscalationService）与
 *       {@code HumanMode.getUiType()} 单源一致 —— bug-1 回归（重点：EXCEPTION_INTERVENTION）。</li>
 *   <li>{@code HumanContextHelper.writeHumanModeContext} 按 humanMode 将 config 专属字段
 *       注入流程 context（P3 产出点契约）。</li>
 *   <li>null 安全（不抛异常、不改状态）。</li>
 * </ol>
 */
@DisplayName("HUMAN 行为委托与上下文注入")
class HumanBehaviorDelegationTest {

    // ===== 1. uiType 单源（bug-1 回归收口：枚举级测试见 HumanModeUiTypeTest） =====

    // ===== 2. writeHumanModeContext：P3 产出点契约 =====

    private ActivityDefinition newActDef(ActivityDefinition.HumanMode mode, Map<String, Object> config) {
        ActivityDefinition actDef = new ActivityDefinition();
        actDef.setActivityId("act_h1");
        actDef.setDisplayName("人工节点");
        actDef.setType(ActivityType.HUMAN);
        actDef.setHumanMode(mode);
        actDef.setConfig(config);
        return actDef;
    }

    @Test
    @DisplayName("FORM：formSchema/fields→_formFields、requiredFields 注入 context（formSubmitEndpoint 已删除）")
    void form_mode_context_injection() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("formSchema", Arrays.asList(
            java.util.Collections.singletonMap("field", "amount")));
        config.put("requiredFields", Arrays.asList("amount"));

        ProcessInstance instance = new ProcessInstance();
        instance.setContext(new LinkedHashMap<>());
        HumanContextHelper.writeHumanModeContext(instance, newActDef(
            ActivityDefinition.HumanMode.FORM, config), ActivityDefinition.HumanMode.FORM);

        Map<String, Object> ctx = instance.getContext();
        assertEquals(config.get("formSchema"), ctx.get("_formFields"));
        assertEquals(config.get("requiredFields"), ctx.get("_requiredFormFields"));
        assertFalse(ctx.containsKey("_formSubmitEndpoint"), "伪配置 formSubmitEndpoint 已全链删除");
    }

    @Test
    @DisplayName("FORM：config 仅有 fields（无 formSchema）时 fields 降级为 _formFields")
    void form_mode_fields_fallback() {
        Map<String, Object> config = new LinkedHashMap<>();
        List<Object> fields = new ArrayList<>();
        fields.add(java.util.Collections.singletonMap("field", "remark"));
        config.put("fields", fields);

        ProcessInstance instance = new ProcessInstance();
        instance.setContext(new LinkedHashMap<>());
        HumanContextHelper.writeHumanModeContext(instance, newActDef(
            ActivityDefinition.HumanMode.FORM, config), ActivityDefinition.HumanMode.FORM);

        assertEquals(fields, instance.getContext().get("_formFields"));
    }

    @Test
    @DisplayName("APPROVAL：approvers/approvalLevel/approvalActions/approvalTimeout 注入")
    void approval_mode_context_injection() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("approvers", Arrays.asList(
            java.util.Collections.singletonMap("userId", "u1")));
        config.put("approvalLevel", 2);
        config.put("approvalActions", Arrays.asList("AGREE", "REJECT"));
        config.put("approvalTimeout", 86400);

        ProcessInstance instance = new ProcessInstance();
        instance.setContext(new LinkedHashMap<>());
        HumanContextHelper.writeHumanModeContext(instance, newActDef(
            ActivityDefinition.HumanMode.APPROVAL, config), ActivityDefinition.HumanMode.APPROVAL);

        Map<String, Object> ctx = instance.getContext();
        assertEquals(config.get("approvers"), ctx.get("_approvers"));
        assertEquals(2, ctx.get("_approvalLevel"));
        assertEquals(config.get("approvalActions"), ctx.get("_approvalActions"));
        assertEquals(86400, ctx.get("_approvalTimeout"));
    }

    @Test
    @DisplayName("DELEGATE：delegateTargets/delegateMode/delegateOptions/h2aConfig/withdrawEnabled 注入")
    void delegate_mode_context_injection() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("delegateTargets", Arrays.asList(
            java.util.Collections.singletonMap("id", "agent-1")));
        config.put("delegateMode", "H2A");
        config.put("delegateOptions", Arrays.asList("H2A", "H2H"));
        config.put("h2aConfig", java.util.Collections.singletonMap("skillId", "s1"));
        config.put("withdrawEnabled", true);

        ProcessInstance instance = new ProcessInstance();
        instance.setContext(new LinkedHashMap<>());
        HumanContextHelper.writeHumanModeContext(instance, newActDef(
            ActivityDefinition.HumanMode.DELEGATE, config), ActivityDefinition.HumanMode.DELEGATE);

        Map<String, Object> ctx = instance.getContext();
        assertEquals(config.get("delegateTargets"), ctx.get("_delegateTargets"));
        assertEquals("H2A", ctx.get("_delegateMode"));
        assertEquals(config.get("delegateOptions"), ctx.get("_delegateOptions"));
        assertEquals(config.get("h2aConfig"), ctx.get("_h2aConfig"));
        assertEquals(true, ctx.get("_withdrawEnabled"));
    }

    @Test
    @DisplayName("★ 优先级回归：formSchema 与 fields 同现时 schema 胜出（对齐前端 P1 formSchema||fields）")
    void form_mode_schema_wins_over_fields() {
        Map<String, Object> config = new LinkedHashMap<>();
        List<Object> schema = new ArrayList<>();
        schema.add(java.util.Collections.singletonMap("field", "amount"));
        config.put("fields", java.util.Arrays.asList(java.util.Collections.singletonMap("field", "legacy")));
        config.put("formSchema", schema);

        ProcessInstance instance = new ProcessInstance();
        instance.setContext(new LinkedHashMap<>());
        HumanContextHelper.writeHumanModeContext(instance, newActDef(
            ActivityDefinition.HumanMode.FORM, config), ActivityDefinition.HumanMode.FORM);

        assertEquals(schema, instance.getContext().get("_formFields"),
            "context 侧优先级必须与前端事件侧(formSchema||fields)一致");
    }

    @Test
    @DisplayName("CONFIRM/EXCEPTION_INTERVENTION：不注入模式专属键（context 保持干净）")
    void confirm_mode_no_extra_keys() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("message", "请确认");
        config.put("approvers", Arrays.asList("u1")); // 非本模式属性，不得注入

        for (ActivityDefinition.HumanMode mode : Arrays.asList(
                ActivityDefinition.HumanMode.CONFIRM,
                ActivityDefinition.HumanMode.EXCEPTION_INTERVENTION)) {
            ProcessInstance instance = new ProcessInstance();
            instance.setContext(new LinkedHashMap<>());
            HumanContextHelper.writeHumanModeContext(instance, newActDef(mode, config), mode);
            assertTrue(instance.getContext().isEmpty(),
                mode + " 不应注入任何模式专属键，实际=" + instance.getContext().keySet());
        }
    }

    @Test
    @DisplayName("null 安全：instance/actDef/config/context 任一为 null → 不抛异常、context 不变")
    void null_safety() {
        ActivityDefinition actDef = newActDef(ActivityDefinition.HumanMode.FORM,
            java.util.Collections.singletonMap("formSchema", new ArrayList<>()));

        // instance 为 null
        assertDoesNotThrow(() -> HumanContextHelper.writeHumanModeContext(null, actDef,
            ActivityDefinition.HumanMode.FORM));
        // actDef 为 null
        ProcessInstance instance = new ProcessInstance();
        instance.setContext(new LinkedHashMap<>());
        assertDoesNotThrow(() -> HumanContextHelper.writeHumanModeContext(instance, null,
            ActivityDefinition.HumanMode.FORM));
        // config 为 null
        ActivityDefinition noConfig = newActDef(ActivityDefinition.HumanMode.FORM, null);
        assertDoesNotThrow(() -> HumanContextHelper.writeHumanModeContext(instance, noConfig,
            ActivityDefinition.HumanMode.FORM));
        // humanMode 为 null → 视为 CONFIRM（不注入）
        HumanContextHelper.writeHumanModeContext(instance, actDef, null);
        assertTrue(instance.getContext().isEmpty());

        // copyIfPresent：仅复制非 null 值
        Map<String, Object> src = new LinkedHashMap<>();
        Map<String, Object> dst = new LinkedHashMap<>();
        src.put("a", "1");
        src.put("b", null);
        HumanContextHelper.copyIfPresent(src, dst, "a", "x");
        HumanContextHelper.copyIfPresent(src, dst, "b", "y");
        HumanContextHelper.copyIfPresent(null, dst, "a", "z");
        assertEquals("1", dst.get("x"));
        assertFalse(dst.containsKey("y"));
        assertFalse(dst.containsKey("z"));
    }
}
