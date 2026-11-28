package net.ooder.scene.flow.operation;

import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.instance.ProcessInstance;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 权限面板 right.* 消费单测（2026-11-08 流程权限窗口）。
 */
class ActivityAuthorizationTest {

    private static ActivityDefinition activity(Map<String, Object> config) {
        ActivityDefinition def = new ActivityDefinition();
        def.setActivityId("managerApprove");
        def.setConfig(config);
        return def;
    }

    @Test
    void staticPerformerOnlySeesOwnTodo() {
        Map<String, Object> config = Map.of("right", Map.of("performer", "u_manager"));
        ActivityAuthorization.Snapshot allowed = ActivityAuthorization.resolve(activity(config), "u_manager", Map.of());
        ActivityAuthorization.Snapshot denied = ActivityAuthorization.resolve(activity(config), "u_clerk", Map.of());
        assertTrue(allowed.isPerformerAllowed());
        assertFalse(denied.isPerformerAllowed());
        assertFalse(ActivityAuthorization.isOperationAllowed(denied, "APPROVE"));
        assertTrue(ActivityAuthorization.isOperationAllowed(denied, "TERMINATE"));
    }

    @Test
    void performerExpressionList() {
        Map<String, Object> config = Map.of("right",
                Map.of("performerExpression", "['u_manager','u_director']"));
        ActivityAuthorization.Snapshot s1 = ActivityAuthorization.resolve(activity(config), "u_manager", Map.of());
        ActivityAuthorization.Snapshot s2 = ActivityAuthorization.resolve(activity(config), "u_other", Map.of());
        assertTrue(s1.isPerformerAllowed());
        assertFalse(s2.isPerformerAllowed());
    }

    @Test
    void performerRole() {
        Map<String, Object> config = Map.of("right", Map.of("performer", "role:manager"));
        ActivityAuthorization.Snapshot allowed = ActivityAuthorization.resolve(activity(config), "u_x",
                Map.of("roles", List.of("manager")));
        ActivityAuthorization.Snapshot denied = ActivityAuthorization.resolve(activity(config), "u_x",
                Map.of("roles", List.of("clerk")));
        assertTrue(allowed.isPerformerAllowed());
        assertFalse(denied.isPerformerAllowed());
    }

    @Test
    void operationExpressionGatesApprovalButKeepsTerminate() {
        Map<String, Object> config = Map.of("right", Map.of(
                "performer", "u_manager",
                "operationExpression", "${form.amount >= 5000}"));
        Map<String, Object> form = Map.of("form", Map.of("amount", 3000));
        ActivityAuthorization.Snapshot low = ActivityAuthorization.resolve(activity(config), "u_manager", form);
        assertFalse(low.isConditionAllowed());
        assertFalse(ActivityAuthorization.isOperationAllowed(low, "APPROVE"));
        assertTrue(ActivityAuthorization.isOperationAllowed(low, "TERMINATE"));

        Map<String, Object> formHigh = Map.of("form", Map.of("amount", 6000));
        ActivityAuthorization.Snapshot high = ActivityAuthorization.resolve(activity(config), "u_manager", formHigh);
        assertTrue(high.isConditionAllowed());
        assertTrue(ActivityAuthorization.isOperationAllowed(high, "APPROVE"));
    }

    @Test
    void takeBackAndDelegateFlags() {
        Map<String, Object> config = Map.of("right", Map.of(
                "performer", "u_manager",
                "canTakeBack", false,
                "delegatable", false));
        ActivityAuthorization.Snapshot snapshot = ActivityAuthorization.resolve(activity(config), "u_manager", Map.of());
        assertFalse(ActivityAuthorization.isOperationAllowed(snapshot, "WITHDRAW"));
        assertFalse(ActivityAuthorization.isOperationAllowed(snapshot, "DELEGATE_H2H"));
    }

    @Test
    void fieldPermissionPassThrough() {
        Map<String, Object> fieldPerm = new LinkedHashMap<>();
        fieldPerm.put("amount", "readOnly");
        fieldPerm.put("approvalRemark", "hidden");
        Map<String, Object> config = Map.of("right", Map.of(
                "performer", "u_manager",
                "fieldPerm", fieldPerm));
        ActivityAuthorization.Snapshot snapshot = ActivityAuthorization.resolve(activity(config), "u_manager", Map.of());
        assertEquals("readOnly", snapshot.getFieldPerm().get("amount"));
        assertEquals("hidden", snapshot.getFieldPerm().get("approvalRemark"));
    }

    @Test
    void noPerformerDeclaredIsBackwardCompatible() {
        ActivityAuthorization.Snapshot snapshot = ActivityAuthorization.resolve(activity(Map.of()), "anyone", Map.of());
        assertTrue(snapshot.isPerformerAllowed());
        assertTrue(ActivityAuthorization.isOperationAllowed(snapshot, "APPROVE"));
    }

    @Test
    void instanceOverloadUsesCurrentUser() {
        ProcessInstance instance = new ProcessInstance();
        instance.setUserId("u_manager");
        Map<String, Object> config = Map.of("right", Map.of("performer", "u_manager"));
        assertTrue(ActivityAuthorization.resolve(activity(config), instance).isPerformerAllowed());
    }

    @Test
    void fieldPermissionJsonStringIsParsed() {
        Map<String, Object> config = Map.of("right", Map.of(
                "performer", "u_manager",
                "fieldPerm", "{\"amount\":\"readOnly\",\"remark\":\"hidden\"}"));
        ActivityAuthorization.Snapshot snapshot = ActivityAuthorization.resolve(activity(config), "u_manager", Map.of());
        assertEquals("readOnly", snapshot.getFieldPerm().get("amount"));
        assertEquals("hidden", snapshot.getFieldPerm().get("remark"));
    }

    @Test
    void invalidFieldPermissionJsonThrows() {
        Map<String, Object> config = Map.of("right", Map.of(
                "performer", "u_manager",
                "fieldPerm", "{\"amount\":\"readOnly\""));
        assertThrows(IllegalArgumentException.class,
                () -> ActivityAuthorization.resolve(activity(config), "u_manager", Map.of()));
    }

    // ===== 2026-11-09 闭环接线回归 =====

    @Test
    void performerListMapEntriesAreResolvedAndNonUserTypesExcluded() {
        Map<String, Object> config = Map.of("performerList", List.of(
                Map.of("performerType", "USER", "assigneeId", "u_manager"),
                Map.of("performerType", "AGENT", "assigneeId", "u_clerk")));
        ActivityAuthorization.Snapshot manager =
                ActivityAuthorization.resolve(activity(config), "u_manager", Map.of());
        assertTrue(manager.isDeclared());
        assertTrue(manager.isPerformerAllowed());
        assertFalse(ActivityAuthorization.resolve(activity(config), "u_clerk", Map.of()).isPerformerAllowed());
    }

    @Test
    void oneCodeFilterRulesAndCandidateRolesAreConsumed() {
        Map<String, Object> config = Map.of("right", Map.of(
                "filterRules", "${form.amount >= 5000}",
                "candidateRoles", "finance_manager"));
        ActivityAuthorization.Snapshot allowed = ActivityAuthorization.resolve(activity(config), "u_finance",
                Map.of("form", Map.of("amount", 6000)), List.of("finance_manager"));
        assertTrue(allowed.isConditionAllowed());
        assertTrue(allowed.isPerformerAllowed());

        ActivityAuthorization.Snapshot denied = ActivityAuthorization.resolve(activity(config), "u_other",
                Map.of("form", Map.of("amount", 1000)), List.of("clerk"));
        assertFalse(denied.isConditionAllowed());
        assertFalse(denied.isPerformerAllowed());
    }

    @Test
    void staticPerformerAndExpressionAreUnion() {
        Map<String, Object> config = Map.of("right", Map.of(
                "performer", "u_static",
                "performerExpression", "['u_expr']"));
        assertTrue(ActivityAuthorization.resolve(activity(config), "u_static", Map.of()).isPerformerAllowed());
        assertTrue(ActivityAuthorization.resolve(activity(config), "u_expr", Map.of()).isPerformerAllowed());
        assertFalse(ActivityAuthorization.resolve(activity(config), "u_other", Map.of()).isPerformerAllowed());
    }

    @Test
    void personnelAuthorizationModelIsFullyConsumed() {
        Map<String, Object> categories = new LinkedHashMap<>();
        categories.put("performer", Map.of("tokens", List.of("role:hft-role-manager"),
                "personIds", List.of("hft-mgr-01")));
        categories.put("reader", Map.of("tokens", List.of("role:hft-role-accountant"),
                "personIds", List.of("hft-acc-01")));
        categories.put("insteadSign", Map.of("tokens", List.of("role:hft-role-cfo"),
                "personIds", List.of("hft-cfo-01")));
        Map<String, Object> model = Map.of("templateId", "PerformerSelectedID",
                "params", Map.of("dynamic", true), "categories", categories);
        ActivityDefinition def = activity(Map.of("right", Map.of("authorization", model)));

        ActivityAuthorization.Snapshot s = ActivityAuthorization.resolve(def, "hft-mgr-01", Map.of());
        assertTrue(s.isDeclared());
        assertTrue(s.isPerformerAllowed());
        assertFalse(s.isReaderAllowed("hft-mgr-01", List.of()));
        assertTrue(s.isReaderAllowed("hft-acc-01", List.of()));
        assertTrue(s.isInsteadSignAllowed("hft-cfo-01", List.of()));
        assertTrue(s.isCanInsteadSign(), "声明代签人应自动开启代签入口");
        assertEquals("PerformerSelectedID", s.getAuthorization().get("templateId"));
        assertTrue(ActivityAuthorization.resolve(def, "u_any", Map.of())
                .isReaderAllowed("u_any", List.of("hft-role-accountant")),
                "角色 token 也必须能按登录态角色解析");
    }

    @Test
    void undeclaredIsNotDeclaredAndActingUserWins() {
        ActivityAuthorization.Snapshot undeclared =
                ActivityAuthorization.resolve(activity(Map.of()), "anyone", Map.of());
        assertTrue(undeclared.isPerformerAllowed());
        assertFalse(undeclared.isDeclared(), "未声明办理人不应被当成已显式放行");

        ProcessInstance instance = new ProcessInstance();
        instance.setUserId("u_initiator");
        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("_actingUserId", "u_operator");
        instance.setContext(ctx);
        Map<String, Object> config = Map.of("right", Map.of("performer", "u_operator"));
        assertEquals("u_operator", ActivityAuthorization.actingUserId(instance, ctx));
        assertTrue(ActivityAuthorization.resolve(activity(config), instance).isPerformerAllowed());
    }
}
