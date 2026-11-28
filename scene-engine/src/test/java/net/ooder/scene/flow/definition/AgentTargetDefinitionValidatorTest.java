package net.ooder.scene.flow.definition;

import net.ooder.bpm.metadata.enums.ActivityType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ 2026-10-11（S1/G1）：{@link AgentTargetDefinitionValidator} 定义期校验回归用例。
 */
class AgentTargetDefinitionValidatorTest {

    private static ActivityDefinition llm(String id, Map<String, Object> cfg) {
        return ActivityDefinition.builder()
                .activityId(id)
                .type(ActivityType.LLM_AGENT)
                .config(cfg)
                .build();
    }

    private static boolean has(AgentTargetDefinitionValidator.Issue[] issues, String code) {
        for (AgentTargetDefinitionValidator.Issue i : issues) {
            if (code.equals(i.getCode())) {
                return true;
            }
        }
        return false;
    }

    private static AgentTargetDefinitionValidator.Issue[] toArr(List<AgentTargetDefinitionValidator.Issue> l) {
        return l.toArray(new AgentTargetDefinitionValidator.Issue[0]);
    }

    @Test
    @DisplayName("AT-1 合法 domain+role：无问题")
    void valid() {
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("domain", "fin");
        cfg.put("role", "bank-statement");

        List<AgentTargetDefinitionValidator.Issue> issues =
                AgentTargetDefinitionValidator.validate(llm("a1", cfg));

        assertTrue(issues.isEmpty(), "合法声明不应产生问题: " + issues);
        assertFalse(AgentTargetDefinitionValidator.hasErrors(issues));
    }

    @Test
    @DisplayName("AT-2 role 非法 token：ERROR")
    void illegalToken() {
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("role", "Bank Statement");   // 含空格 + 大写

        List<AgentTargetDefinitionValidator.Issue> issues =
                AgentTargetDefinitionValidator.validate(llm("a2", cfg));

        assertTrue(has(toArr(issues), "AT-TOKEN"));
        assertTrue(AgentTargetDefinitionValidator.hasErrors(issues));
    }

    @Test
    @DisplayName("AT-3 仅 domain：WARN 弱寻址（无 ERROR）")
    void domainOnly() {
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("domain", "fin");

        List<AgentTargetDefinitionValidator.Issue> issues =
                AgentTargetDefinitionValidator.validate(llm("a3", cfg));

        assertTrue(has(toArr(issues), "AT-DOMAIN-ONLY"));
        assertFalse(AgentTargetDefinitionValidator.hasErrors(issues));
    }

    @Test
    @DisplayName("AT-4 显式 capability + role/domain 并存：WARN 冗余")
    void redundant() {
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("capabilityId", "legacy-cap");
        cfg.put("domain", "fin");
        cfg.put("role", "tax");

        List<AgentTargetDefinitionValidator.Issue> issues =
                AgentTargetDefinitionValidator.validate(llm("a4", cfg));

        assertTrue(has(toArr(issues), "AT-REDUNDANT"));
    }

    @Test
    @DisplayName("AT-5 role/domain 出现在 HUMAN 活动：WARN 类型不匹配")
    void wrongType() {
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("domain", "fin");
        cfg.put("role", "tax");
        ActivityDefinition human = ActivityDefinition.builder()
                .activityId("a5").type(ActivityType.HUMAN).config(cfg).build();

        List<AgentTargetDefinitionValidator.Issue> issues =
                AgentTargetDefinitionValidator.validate(human);

        assertTrue(has(toArr(issues), "AT-TYPE"));
    }

    @Test
    @DisplayName("AT-6 未声明 role/domain：不校验、零问题")
    void undeclared() {
        List<AgentTargetDefinitionValidator.Issue> issues =
                AgentTargetDefinitionValidator.validate(llm("a6", new HashMap<>()));

        assertTrue(issues.isEmpty());
    }

    @Test
    @DisplayName("AT-7 null 定义：安全返回空")
    void nullSafe() {
        assertTrue(AgentTargetDefinitionValidator.validate((ActivityDefinition) null).isEmpty());
        assertTrue(AgentTargetDefinitionValidator.validate((ProcessDefinition) null).isEmpty());
    }

    @Test
    @DisplayName("AT-8 合法 agentId 形态 role=bank-statement 通过（与 G1 命中口径一致）")
    void agentIdShapePasses() {
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("domain", "fin");
        cfg.put("role", "bank-statement");

        List<AgentTargetDefinitionValidator.Issue> issues =
                AgentTargetDefinitionValidator.validate(llm("a8", cfg));

        assertEquals(0, issues.size());
    }
}
