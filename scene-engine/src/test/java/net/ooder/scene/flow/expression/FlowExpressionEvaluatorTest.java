package net.ooder.scene.flow.expression;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 流程表达式求值器单测（2026-11-08 流程权限窗口）。
 * 覆盖：${} 占位符、嵌套变量、逻辑/比较、数组 in、函数、错误抛出与定位。
 */
class FlowExpressionEvaluatorTest {

    @Test
    void placeholderComparison() {
        assertTrue(FlowExpressionEvaluator.evaluateBoolean(
                "${amount} > 1000", Map.of("amount", 5000)));
        assertFalse(FlowExpressionEvaluator.evaluateBoolean(
                "${amount} > 1000", Map.of("amount", 500)));
    }

    @Test
    void nestedVariableAndCurrency() {
        Map<String, Object> form = Map.of("amount", "￥12,000.00");
        assertTrue(FlowExpressionEvaluator.evaluateBoolean(
                "${form.amount} >= 10000", Map.of("form", form)));
    }

    @Test
    void logicalAndRoleFunction() {
        Map<String, Object> ctx = Map.of(
                "form", Map.of("amount", 8000),
                "roles", List.of("manager"));
        assertTrue(FlowExpressionEvaluator.evaluateBoolean(
                "${form.amount} >= 5000 && hasAnyRole('manager','director')", ctx));
        assertFalse(FlowExpressionEvaluator.evaluateBoolean(
                "${form.amount} >= 5000 && hasAnyRole('clerk')", ctx));
    }

    @Test
    void arrayMembership() {
        assertTrue(FlowExpressionEvaluator.evaluateBoolean(
                "status in ['APPROVED','CONFIRMED']", Map.of("status", "APPROVED")));
        assertFalse(FlowExpressionEvaluator.evaluateBoolean(
                "status in ['APPROVED','CONFIRMED']", Map.of("status", "DRAFT")));
    }

    @Test
    void stringFunctions() {
        Map<String, Object> ctx = Map.of("form", Map.of("tags", List.of("vip", "new")));
        assertTrue(FlowExpressionEvaluator.evaluateBoolean("contains(form.tags,'vip')", ctx));
        assertTrue(FlowExpressionEvaluator.evaluateBoolean("startsWith('abcdef','abc')", Map.of()));
        assertTrue(FlowExpressionEvaluator.evaluateBoolean(
                "isNotEmpty(coalesce(form.owner,'fallback'))", Map.of("form", Map.of("owner", ""))));
    }

    @Test
    void unknownFunctionThrows() {
        FlowExpressionEvaluator.ExpressionException ex = assertThrows(
                FlowExpressionEvaluator.ExpressionException.class,
                () -> FlowExpressionEvaluator.evaluateBoolean("nosuch('x')", Map.of()));
        assertTrue(ex.getMessage().contains("未知函数"));
        assertEquals("nosuch", ex.getExpression().trim());
    }

    @Test
    void syntaxErrorReportsPosition() {
        FlowExpressionEvaluator.ExpressionException ex = assertThrows(
                FlowExpressionEvaluator.ExpressionException.class,
                () -> FlowExpressionEvaluator.evaluateBoolean("amount > ", Map.of("amount", 1)));
        assertTrue(ex.getMessage().contains("意外的记号") || ex.getMessage().contains("意外的字符"));
        assertTrue(ex.getPosition() >= 0);
    }

    @Test
    void numericComparisonWithNullThrows() {
        assertThrows(FlowExpressionEvaluator.ExpressionException.class,
                () -> FlowExpressionEvaluator.evaluateBoolean("${missing} > 1", Map.of()));
    }

    @Test
    void validateCollectsVariablesAndAccepts() {
        FlowExpressionEvaluator.ValidationResult result =
                FlowExpressionEvaluator.validate("${form.amount} > 5000 && hasRole('manager')");
        assertTrue(result.isValid(), result.getMessage());
        assertTrue(result.getVariables().contains("form.amount"));
    }

    @Test
    void emptyConditionIsTrue() {
        assertTrue(FlowExpressionEvaluator.evaluateBoolean("", Map.of()));
        assertFalse(FlowExpressionEvaluator.looksLikeExpression("APPROVED"));
        assertTrue(FlowExpressionEvaluator.looksLikeExpression("amount > 1"));
        assertTrue(FlowExpressionEvaluator.looksLikeExpression("hasRole('a')"));
    }

    // ===== 2026-11-10「动态主体」：当前人组织关系函数 =====

    @Test
    void isDeptManagerMatchesCurrentUser() {
        Map<String, Object> ctx = Map.of("userId", "u-001", "deptManagerId", "u-001", "myDeptId", "d-01");
        assertTrue(FlowExpressionEvaluator.evaluateBoolean("isDeptManager()", ctx));
        // 别名与"当前人不是部门经理"两种口径
        assertTrue(FlowExpressionEvaluator.evaluateBoolean("isMyDeptManager()", ctx));
        assertFalse(FlowExpressionEvaluator.evaluateBoolean("isDeptManager()",
                Map.of("userId", "u-002", "deptManagerId", "u-001")));
        // 无部门负责人时不放行（fail-closed）
        assertFalse(FlowExpressionEvaluator.evaluateBoolean("isDeptManager()", Map.of("userId", "u-001")));
    }

    @Test
    void isLeaderFallsBackToDeptManager() {
        Map<String, Object> ctx = Map.of("userId", "u-009", "leaderId", "u-009");
        assertTrue(FlowExpressionEvaluator.evaluateBoolean("isLeader()", ctx));
        // leaderId 缺失时回落到部门负责人
        assertTrue(FlowExpressionEvaluator.evaluateBoolean("isLeader()",
                Map.of("userId", "u-009", "deptManagerId", "u-009")));
        assertFalse(FlowExpressionEvaluator.evaluateBoolean("isLeader()",
                Map.of("userId", "u-010", "deptManagerId", "u-009")));
    }

    @Test
    void hasDeptChecksDeptAndChain() {
        Map<String, Object> ctx = Map.of(
                "userId", "u-001",
                "myDeptId", "d-03",
                "deptChain", List.of("d-03", "d-02", "d-01"),
                "myTopDeptId", "d-01");
        assertTrue(FlowExpressionEvaluator.evaluateBoolean("hasDept('d-03')", ctx));
        assertTrue(FlowExpressionEvaluator.evaluateBoolean("hasDept('d-01')", ctx));
        assertFalse(FlowExpressionEvaluator.evaluateBoolean("hasDept('d-99')", ctx));
        // myDept() / myTopDept() 返回值可与 hasDept 组合
        assertTrue(FlowExpressionEvaluator.evaluateBoolean("hasDept(myTopDept())", ctx));
        assertEquals("d-03", FlowExpressionEvaluator.evaluate("myDept()", ctx));
        assertEquals("d-01", FlowExpressionEvaluator.evaluate("myTopDept()", ctx));
    }

    @Test
    void hasAnyUserAndMultiDept() {
        Map<String, Object> ctx = Map.of("userId", "u-007",
                "myDeptId", "d-03", "deptChain", List.of("d-03", "d-02"));
        assertTrue(FlowExpressionEvaluator.evaluateBoolean("hasAnyUser('u-001','u-007')", ctx));
        assertFalse(FlowExpressionEvaluator.evaluateBoolean("hasAnyUser('u-001','u-002')", ctx));
        // 多部门（任一命中）
        assertTrue(FlowExpressionEvaluator.evaluateBoolean("hasDept('d-01','d-02')", ctx));
        assertFalse(FlowExpressionEvaluator.evaluateBoolean("hasDept('d-01','d-09')", ctx));
    }

    @Test
    void subjectFunctionsValidateWithoutData() {
        for (String expr : new String[]{"isDeptManager()", "isLeader()",
                "hasDept(myDept())", "hasDept(myTopDept())"}) {
            FlowExpressionEvaluator.ValidationResult result = FlowExpressionEvaluator.validate(expr);
            assertTrue(result.isValid(), expr + " -> " + result.getMessage());
        }
        assertTrue(FlowExpressionEvaluator.FUNCTIONS.containsKey("isDeptManager()"));
    }
}
