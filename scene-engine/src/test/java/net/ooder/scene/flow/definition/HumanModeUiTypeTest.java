package net.ooder.scene.flow.definition;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * HumanMode.getUiType() 单一权威映射测试 + HumanBehaviorKeys 字典契约测试。
 *
 * <p>背景：bug-1 —— resolveHumanModeUiType 三份 switch 复制漂移，ooder-pro 版缺
 * EXCEPTION_INTERVENTION 分支 → 例外介入活动错发 confirm_panel。
 * 修复方式：映射收敛到枚举自身，三处调用点全部委托。
 * 见 docs/HUMAN域方法审计与行为属性对齐方案-20260905.md §三A/§六D2。</p>
 */
@DisplayName("HumanMode uiType 单源映射 + 行为属性字典")
class HumanModeUiTypeTest {

    @Test
    @DisplayName("五种 humanMode 的 uiType 必须与前端面板分派契约一致")
    void uiType_contract() {
        assertEquals("confirm_panel", ActivityDefinition.HumanMode.CONFIRM.getUiType());
        assertEquals("form_panel", ActivityDefinition.HumanMode.FORM.getUiType());
        assertEquals("approval_panel", ActivityDefinition.HumanMode.APPROVAL.getUiType());
        assertEquals("delegate_panel", ActivityDefinition.HumanMode.DELEGATE.getUiType());
        // ★ bug-1 回归锚点：例外介入必须是 exception_panel（不得落入 confirm_panel）
        assertEquals("exception_panel", ActivityDefinition.HumanMode.EXCEPTION_INTERVENTION.getUiType());
    }

    @Test
    @DisplayName("uiType 值域两两互异（面板注册表分派键不得冲突）")
    void uiType_values_are_distinct() {
        ActivityDefinition.HumanMode[] modes = ActivityDefinition.HumanMode.values();
        for (int i = 0; i < modes.length; i++) {
            for (int j = i + 1; j < modes.length; j++) {
                assertNotEquals(modes[i].getUiType(), modes[j].getUiType(),
                    modes[i] + " 与 " + modes[j] + " 的 uiType 冲突");
            }
        }
    }

    @Test
    @DisplayName("fromCode 往返一致；未知/空码降级 CONFIRM")
    void fromCode_roundTrip() {
        for (ActivityDefinition.HumanMode mode : ActivityDefinition.HumanMode.values()) {
            assertSame(mode, ActivityDefinition.HumanMode.fromCode(mode.getCode()),
                "fromCode(" + mode.getCode() + ") 应返回原枚举");
        }
        assertEquals(ActivityDefinition.HumanMode.CONFIRM,
            ActivityDefinition.HumanMode.fromCode(null));
        assertEquals(ActivityDefinition.HumanMode.CONFIRM,
            ActivityDefinition.HumanMode.fromCode("NOT_A_MODE"));
        // 大小写不敏感
        assertEquals(ActivityDefinition.HumanMode.EXCEPTION_INTERVENTION,
            ActivityDefinition.HumanMode.fromCode("exception_intervention"));
    }

    @Test
    @DisplayName("★ P1/P2 键来源契约：getCode() 必须与 name() 一致（P1 事件用 getCode，P2 事件用 name()）")
    void code_equals_name_producer_contract() {
        // P1 (SseEventEmitter human_confirm) 用 humanMode.getCode()；
        // P2 (SseEventPushListener flow_step) 用 humanMode.name()。
        // 若二者分叉，前端按 humanMode 字符串分派（Flow.js:7178）将无法同时匹配两个事件源。
        for (ActivityDefinition.HumanMode mode : ActivityDefinition.HumanMode.values()) {
            assertEquals(mode.name(), mode.getCode(), mode + " 的 code 与 name 分叉");
        }
    }

    @Test
    @DisplayName("HumanBehaviorKeys：context 键 = '_' + 事件键；动态键模板含活动ID占位")
    void behaviorKeys_context_rule() {
        assertEquals("_", HumanBehaviorKeys.CTX_PREFIX);
        assertEquals("_formFields", HumanBehaviorKeys.CTX_PREFIX + "formFields");
        // 动态键模板：可拼接活动ID
        String actId = "ir_approval_1";
        assertEquals("_pendingOperation_" + actId, HumanBehaviorKeys.PENDING_OPERATION_CTX + actId);
        assertEquals("_exceptionContext_" + actId, HumanBehaviorKeys.EXCEPTION_CONTEXT_CTX + actId);
        assertEquals("_availableOperations_" + actId, HumanBehaviorKeys.AVAILABLE_OPERATIONS_CTX + actId);
        // P1/P2 交集定位键非空
        assertNotNull(HumanBehaviorKeys.ACTIVITY_INST_ID);
        assertNotNull(HumanBehaviorKeys.CONFIRM_ID);
        // 面板分派唯一键（历史双名 humanModeUiType 已移除，不做兼容）
        assertEquals("uiType", HumanBehaviorKeys.UI_TYPE);
    }
}
