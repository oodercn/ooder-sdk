package net.ooder.scene.flow.internal;

import net.ooder.scene.flow.definition.Transition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ E 批（2026-11-06）：人类决策值统一比对 —— fail-closed 用例。
 *
 * <p>用户要求：空值 / null / 未知动作码一律不匹配，不许因为比对字段变多就把条件改松；
 * 大小写混写必须一致命中。本类只测这些边界，不测正路径以外的放宽行为。</p>
 */
class ConditionEvaluatorDecisionTest {

    private final ConditionEvaluator evaluator = new ConditionEvaluator();

    private Transition edge(String condition) {
        return Transition.builder()
                .transitionId("t_" + condition)
                .sourceId("approve")
                .targetId("archive")
                .condition(condition)
                .build();
    }

    @Test
    @DisplayName("approvalResult=REJECTED 不得命中 APPROVED 条件")
    void rejectedMustNotMatchApproved() {
        Map<String, Object> ctx = new HashMap<>();
        ctx.put("approvalResult", "REJECTED");

        assertFalse(evaluator.evaluate(edge("APPROVED"), ctx));
    }

    @Test
    @DisplayName("approvalResult 缺失 / null / 空串 / 空白 均不得命中任何条件出边")
    void missingNullOrBlankNeverMatches() {
        Map<String, Object> missing = new HashMap<>();
        Map<String, Object> nullValue = new HashMap<>();
        nullValue.put("approvalResult", null);
        Map<String, Object> empty = new HashMap<>();
        empty.put("approvalResult", "");
        Map<String, Object> blank = new HashMap<>();
        blank.put("approvalResult", "   ");

        for (Map<String, Object> ctx : java.util.List.of(missing, nullValue, empty, blank)) {
            assertFalse(evaluator.evaluate(edge("APPROVED"), ctx), "APPROVED 不应命中: " + ctx);
            assertFalse(evaluator.evaluate(edge("REJECTED"), ctx), "REJECTED 不应命中: " + ctx);
        }
    }

    @Test
    @DisplayName("大小写混写必须一致命中：Approved / APPROVED / approved")
    void caseInsensitiveDecisionValues() {
        for (String actual : java.util.List.of("Approved", "APPROVED", "approved")) {
            Map<String, Object> ctx = new HashMap<>();
            ctx.put("approvalResult", actual);
            assertTrue(evaluator.evaluate(edge("APPROVED"), ctx), "actual=" + actual);
        }
    }

    @Test
    @DisplayName("未知动作码不匹配（DECISION_TOKENS 白名单 fail-closed）")
    void unknownActionCodeNeverMatches() {
        Map<String, Object> ctx = new HashMap<>();
        ctx.put("approvalResult", "CANCELLED");

        assertFalse(evaluator.evaluate(edge("CANCELLED"), ctx));
        assertFalse(evaluator.evaluate(edge("SOMETHING_ELSE"), ctx));
    }

    @Test
    @DisplayName("决策字段统一桥接：user_confirm / approvalAction / userAction / confirmResult")
    void decisionFieldsBridged() {
        String[] fields = {"user_confirm", "approvalResult", "approvalAction", "userAction", "confirmResult"};
        for (String field : fields) {
            Map<String, Object> ctx = new HashMap<>();
            ctx.put(field, "APPROVED");
            assertTrue(evaluator.evaluate(edge("APPROVED"), ctx), "field=" + field);
        }
    }

    @Test
    @DisplayName("evaluateDetailed 返回命中字段与命中值（供多边命中 WARN 取证）")
    void detailedReportsHitFieldAndValue() {
        Map<String, Object> ctx = new HashMap<>();
        ctx.put("approvalResult", "approved");

        ConditionEvaluator.MatchResult result = evaluator.evaluateDetailed(edge("APPROVED"), ctx);
        assertTrue(result.isMatched());
        assertEquals("approvalResult", result.getField());
        assertEquals("approved", result.getValue());

        ConditionEvaluator.MatchResult miss = evaluator.evaluateDetailed(edge("REJECTED"), ctx);
        assertFalse(miss.isMatched());
    }

    @Test
    @DisplayName("fin_archive 两条出边互斥：CONFIRM 命中 END，REJECT 命中回退")
    void archiveOutEdgesAreMutuallyExclusive() {
        String toEnd = "userAction == 'confirmed' || approvalAction == 'approved'";
        String back = "userAction == 'rejected' || approvalAction == 'rejected'";

        Map<String, Object> confirmed = new HashMap<>();
        confirmed.put("userAction", "confirmed");
        assertTrue(evaluator.evaluate(edge(toEnd), confirmed));
        assertFalse(evaluator.evaluate(edge(back), confirmed));

        Map<String, Object> approved = new HashMap<>();
        approved.put("approvalAction", "approved");
        assertTrue(evaluator.evaluate(edge(toEnd), approved));
        assertFalse(evaluator.evaluate(edge(back), approved));

        Map<String, Object> rejected = new HashMap<>();
        rejected.put("userAction", "rejected");
        assertFalse(evaluator.evaluate(edge(toEnd), rejected));
        assertTrue(evaluator.evaluate(edge(back), rejected));

        Map<String, Object> approvalRejected = new HashMap<>();
        approvalRejected.put("approvalAction", "rejected");
        assertFalse(evaluator.evaluate(edge(toEnd), approvalRejected));
        assertTrue(evaluator.evaluate(edge(back), approvalRejected));
    }

    @Test
    @DisplayName("归档出边决策缺失 → 两条都不命中（交给 noMatchPolicy，不误归档）")
    void archiveOutEdgesNeverMatchWithoutDecision() {
        String toEnd = "userAction == 'confirmed' || approvalAction == 'approved'";
        String back = "userAction == 'rejected' || approvalAction == 'rejected'";

        Map<String, Object> ctx = new HashMap<>();
        assertFalse(evaluator.evaluate(edge(toEnd), ctx));
        assertFalse(evaluator.evaluate(edge(back), ctx));
    }
}
