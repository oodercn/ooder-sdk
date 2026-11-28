package net.ooder.scene.skill.llm;

/**
 * LLM 消息角色枚举 — 替换 "system"/"user"/"assistant"/"tool"/"function" 等硬编码字符串。
 *
 * <p>★ T2-4（2026-09-12）：原 ooder-pro 副本 {@code net.ooder.bpm.designer.llm.LlmRole} 已删除，
 * 本枚举为**全仓唯一权威**。原「两个模块独立维护副本、避免跨模块依赖」的理由已不成立
 * （ooder-pro 本身已依赖 scene-engine）。</p>
 *
 * @author Ooder Team
 * @since Phase3B-3.10
 */
public enum LlmRole {
    SYSTEM("system"), USER("user"), ASSISTANT("assistant"), TOOL("tool"), FUNCTION("function");

    private final String code;

    LlmRole(String code) { this.code = code; }

    public String code() { return code; }

    public static LlmRole fromCode(String code) {
        if (code == null) return USER;
        for (LlmRole r : values()) if (r.code.equals(code)) return r;
        return USER;
    }
}
