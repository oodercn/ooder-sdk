package net.ooder.scene.flow.persistence;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ S2/G4: {@link ContextKeyContract} 契约与影子比对回归用例。
 */
class ContextKeyContractTest {

    @Test
    @DisplayName("G4-1 白名单键分类")
    void categoryOfKnown() {
        assertEquals(ContextKeyContract.Category.DISPATCH, ContextKeyContract.categoryOf("_executionTargetSource"));
        assertEquals(ContextKeyContract.Category.REMOTE_TASK, ContextKeyContract.categoryOf("_remoteAgentTaskId"));
        assertEquals(ContextKeyContract.Category.REMOTE_RESULT, ContextKeyContract.categoryOf("_remoteAgentResult"));
        assertEquals(ContextKeyContract.Category.EVENT, ContextKeyContract.categoryOf("_eventSelfLive"));
        assertEquals(ContextKeyContract.Category.EVENT, ContextKeyContract.categoryOf("_eventPauseMode"));
        assertEquals(ContextKeyContract.Category.STATUS, ContextKeyContract.categoryOf("executionStatus"));
        assertEquals(ContextKeyContract.Category.RUNTIME_HANDLE, ContextKeyContract.categoryOf("_llmDelegate"));
    }

    @Test
    @DisplayName("G4-2 保留前缀但未登记 ⇒ UNKNOWN_RESERVED；业务键 ⇒ BUSINESS")
    void categoryOfReservedAndBusiness() {
        assertEquals(ContextKeyContract.Category.UNKNOWN_RESERVED, ContextKeyContract.categoryOf("_executionTargetFoo"));
        assertEquals(ContextKeyContract.Category.UNKNOWN_RESERVED, ContextKeyContract.categoryOf("_remoteAgentWhatever"));
        assertEquals(ContextKeyContract.Category.BUSINESS, ContextKeyContract.categoryOf("orderNo"));
        assertEquals(ContextKeyContract.Category.BUSINESS, ContextKeyContract.categoryOf("_currentActivityId"));
    }

    @Test
    @DisplayName("G4-3 validate：仅登记漂移键")
    void validate() {
        List<ContextKeyContract.Violation> v = ContextKeyContract.validate(
                Arrays.asList("orderNo", "_remoteAgentTaskId", "_remoteAgentFoo", "_eventSelfLive"));
        assertEquals(1, v.size());
        assertEquals("_remoteAgentFoo", v.get(0).getKey());
        assertEquals("CTX-UNKNOWN-RESERVED", v.get(0).getCode());
    }

    @Test
    @DisplayName("G4-4 shadowCompare：新增保留键按分类归集，漂移键登记")
    void shadowCompare() {
        Map<String, Object> before = new HashMap<>();
        before.put("orderNo", "A");
        Map<String, Object> after = new HashMap<>();
        after.put("orderNo", "A");                       // 未变 → 不计
        after.put("_executionTargetSource", "center");   // 新增 DISPATCH
        after.put("_remoteAgentTaskId", "t1");           // 新增 REMOTE_TASK
        after.put("_remoteAgentFoo", "x");               // 漂移

        ContextKeyContract.ShadowReport r = ContextKeyContract.shadowCompare(before, after);

        assertTrue(r.getTouchedByCategory().containsKey(ContextKeyContract.Category.DISPATCH));
        assertTrue(r.getTouchedByCategory().containsKey(ContextKeyContract.Category.REMOTE_TASK));
        assertTrue(r.getTouchedByCategory().containsKey(ContextKeyContract.Category.UNKNOWN_RESERVED));
        assertFalse(r.getTouchedByCategory().containsKey(ContextKeyContract.Category.BUSINESS));
        assertTrue(r.hasViolations());
        assertEquals(1, r.getViolations().size());
    }

    @Test
    @DisplayName("G4-5 shadowCompare：仅业务键变化 ⇒ 无保留键、无漂移")
    void shadowCompareBusinessOnly() {
        Map<String, Object> before = new HashMap<>();
        Map<String, Object> after = new HashMap<>();
        after.put("orderNo", "B");

        ContextKeyContract.ShadowReport r = ContextKeyContract.shadowCompare(before, after);

        assertTrue(r.getTouchedByCategory().isEmpty());
        assertFalse(r.hasViolations());
        assertTrue(r.summary().contains("no reserved-key change"));
    }
}
