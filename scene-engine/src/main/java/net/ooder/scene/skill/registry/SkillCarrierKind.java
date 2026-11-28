package net.ooder.scene.skill.registry;

/**
 * ★ S3-二期(2026-10-07)：**技能载体类型 + 显式注册优先级**。
 *
 * <h3>为什么需要"显式优先级"</h3>
 * <p>统一入表（{@link SkillRegistrationTable}）之后，同一 {@code skillId} 可能被不同载体的注册项同时命中
 * —— 此前四套注册机制各写各的表，"谁覆盖谁"是**隐式**的（取决于 {@code @PostConstruct} 先后）。
 * 本枚举把该关系**写成常量**：数字大者胜，同级先到者胜，每次冲突落 WARN 并记录被覆盖方。</p>
 *
 * <h3>排序口径 = 契约强度</h3>
 * <ol>
 *   <li>{@link #CAPABILITY} —— 注解声明（{@code @CapabilityDeclaration}），是显式契约，最强；</li>
 *   <li>{@link #CHAT_TOOL} —— 接口实现，带 LLM 工具声明与执行体；</li>
 *   <li>{@link #CHAT_SCENE} —— 对话场景入口；</li>
 *   <li>{@link #NLP_SKILL} —— 流程活动执行器；</li>
 *   <li>{@link #DECLARATIVE} —— BPM 持久化的声明式技能定义（{@code BPM_SKILL_DEF} 下行装载）；</li>
 *   <li>{@link #UNIFIED_ACTION} —— 动作层（REST 与 ToolCall 同源），声明最弱。</li>
 * </ol>
 */
public enum SkillCarrierKind {

    CAPABILITY("capability", 60, "annotation_scan"),
    CHAT_TOOL("chat_tool", 50, "spring_scan"),
    CHAT_SCENE("chat_scene", 45, "spring_scan"),
    NLP_SKILL("nlp_skill", 40, "constructor_injection"),
    UNIFIED_ACTION("unified_action", 30, "post_construct_register"),
    /**
     * ★ P0/Phase 2(2026-10-08)：**中心下发的声明式技能定义**（C2）。
     *
     * <p>优先级**低于全部代码载体**（含最弱的 {@link #UNIFIED_ACTION}=30）：
     * 技能的执行入口永远是**代码实现**，声明只作目录与元数据补充。
     * 故取 20 —— 任一代码载体同 id 时，代码载体胜。</p>
     */
    DECLARATIVE("declarative", 20, "center_sync");

    private final String code;
    private final int priority;
    private final String defaultSource;

    SkillCarrierKind(String code, int priority, String defaultSource) {
        this.code = code;
        this.priority = priority;
        this.defaultSource = defaultSource;
    }

    /** 对外稳定编码（进 {@code metadata} 与 HTTP 报文）。 */
    public String code() {
        return code;
    }

    /** 冲突裁决权重：**大者胜**。 */
    public int priority() {
        return priority;
    }

    /** 该载体默认的注册来源标识（{@code SkillDefinition.metadata.registerSource}）。 */
    public String defaultSource() {
        return defaultSource;
    }

    public static SkillCarrierKind fromCode(String code) {
        if (code != null) {
            for (SkillCarrierKind k : values()) {
                if (k.code.equalsIgnoreCase(code.trim())) {
                    return k;
                }
            }
        }
        return null;
    }
}
