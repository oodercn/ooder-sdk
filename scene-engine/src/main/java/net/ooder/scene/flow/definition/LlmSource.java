package net.ooder.scene.flow.definition;

/**
 * LLM 来源枚举 — 决定 SceneGroup 上下文合并优先级与 cache 规则。
 *
 * <h3>两种来源与 cache 规则：</h3>
 * <ul>
 *   <li>{@link #SG_OWN} — SG 自身 LLM (config.sgLlmConfig 非空 且 llmConfigInherit=SCENE_GROUP)：
 *       <b>SG-Context 优先 + 追加流程 Context</b>（流程键不覆盖 SG 已有键）</li>
 *   <li>{@link #PROCESS_FALLBACK} — 降级 LLM (llmConfigInherit=PROCESS 或 sgLlmConfig 为空，流程 llmMode 注入)：
 *       <b>流程 Context 优先 + 最佳 SG Context</b>（SG 键不覆盖流程已有键），同时注入流程 llmMode 作为降级</li>
 * </ul>
 *
 * <p>该枚举同时用于 {@code ActivityDefinition.activitysSetLlmSource} 字段，
 * 标识 SUBPROCESS+embeddedActivities (activitysSet) 模式下的 LLM 来源。</p>
 *
 * @author Ooder Team
 * @version 1.0
 * @since 2026-07-23
 */
public enum LlmSource {

    /** SG 自身 LLM — sgLlmConfig 非空 + llmConfigInherit=SCENE_GROUP，SG-Context 优先 */
    SG_OWN("SG_OWN", "SG自身LLM，SG-Context优先"),

    /** 降级 LLM — 流程传入 llmMode，流程 Context 优先 + 最佳 SG Context */
    PROCESS_FALLBACK("PROCESS_FALLBACK", "降级LLM(流程传入)，流程Context优先");

    private final String code;
    private final String label;

    LlmSource(String code, String label) {
        this.code = code;
        this.label = label;
    }

    public String getCode() {
        return code;
    }

    public String getLabel() {
        return label;
    }

    /**
     * 从字符串解析 LlmSource，未知值默认返回 {@link #PROCESS_FALLBACK}（降级安全）
     */
    public static LlmSource fromCode(String code) {
        if (code == null) return PROCESS_FALLBACK;
        for (LlmSource source : values()) {
            if (source.code.equalsIgnoreCase(code)) {
                return source;
            }
        }
        return PROCESS_FALLBACK;
    }
}
