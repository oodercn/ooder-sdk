package net.ooder.scene.skill;

import net.ooder.scene.skill.unit.nlp.NlpSkill;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * ★ S3(2026-10-02)：**统一技能定义模型（SkillDefinition）**。
 *
 * <h3>背景</h3>
 * <p>技能平台现有五套载体：{@code ToolUnit}（宿主工具）/ {@code CapabilityUnit}（能力）/
 * {@code NlpSkill}（流程活动执行器）/ {@code UnifiedAction}（REST 与 ToolCall 同源动作）/
 * {@code ChatScene}（对话场景）。它们各自的接口、注册机制、生命周期都不同，
 * "全平台有哪些技能"没有统一表达（S1 只做了临时索引行）。</p>
 *
 * <h3>S3 一期口径（本类 = 模型落地 + 单向映射，<b>不迁移载体</b>）</h3>
 * <p>定义统一的、**只读的**技能描述，供各载体投影进来，
 * 从而获得"一张表"的权威表达与稳定的对外契约。各载体的接口/注册/调用链**保持不变**；
 * 载体真正的归一（实现 {code SkillExecutor}、淘汰旧接口）属 **S3 二期**，另行推进
 *（依据 {@code docs/skillsflow-spec.md} Phase 4）。</p>
 *
 * <p><b>★ S3-二期(2026-10-07) 口径更新</b>：全平台技能的**注册真源**已改为
 * {@code net.ooder.scene.skill.registry.SkillRegistrationTable}，其条目统一模型为
 * {@link net.ooder.skills.api.SkillDefinition}（SDK 契约，载体专属信息进其 {@code metadata}）。
 * 本类保留为**只读视图模型**（executor 适配器与 {@code /skills/index} 的行形状仍以它为准）。
 * 原 {@code SkillDefinitionMapper}（各载体 → 本类）已由
 * {@code SkillDefinitions.of(...)} + 注册器取代并删除。</p>
 *
 * <h3>字段口径</h3>
 * <ul>
 *   <li>{@code id} — 技能标识（载体各自的自然键：工具名 / 能力 id / skillId / 场景 id）；</li>
 *   <li>{@code kind} — 载体类型（见 {@link Kind}）；</li>
 *   <li>{@code source} — 注册来源（spring_scan / annotation_scan / constructor_injection / spi / memory_registry）；</li>
 *   <li>{@code name}/{@code description} — 展示名与描述（可空）；</li>
 *   <li>{@code ownerClass} — 实现类全名（排障用）；</li>
 *   <li>{@code bindings} — 载体自述的绑定信息（如 {@code flowDefId}/{@code activityId}/{@code skillId}/{@code category}，可空）。</li>
 * </ul>
 *
 * <p>依据：差距分析报告 §3.8（A1/A2）与 §7.3 的 S3 步骤。</p>
 */
public final class SkillDefinition {

    /** 载体类型（与现有五套载体一一对应；{@code UNIFIED_ACTION} 待其注册表补只读枚举后启用）。 */
    public enum Kind {
        CHAT_TOOL("chat_tool"),
        CAPABILITY("capability"),
        NLP_SKILL("nlp_skill"),
        CHAT_SCENE("chat_scene"),
        UNIFIED_ACTION("unified_action");

        private final String code;

        Kind(String code) {
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    private final String id;
    private final Kind kind;
    private final String source;
    private final String name;
    private final String description;
    private final String ownerClass;
    private final Map<String, String> bindings;

    public SkillDefinition(String id, Kind kind, String source,
                           String name, String description, String ownerClass,
                           Map<String, String> bindings) {
        this.id = id;
        this.kind = kind;
        this.source = source;
        this.name = name;
        this.description = description;
        this.ownerClass = ownerClass;
        this.bindings = bindings == null
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(bindings));
    }

    public String id() {
        return id;
    }

    public Kind kind() {
        return kind;
    }

    public String source() {
        return source;
    }

    public String name() {
        return name;
    }

    public String description() {
        return description;
    }

    public String ownerClass() {
        return ownerClass;
    }

    public Map<String, String> bindings() {
        return bindings;
    }

    /** 投影为对外报文（HTTP/日志/契约用），字段名稳定。 */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("kind", kind != null ? kind.code() : null);
        m.put("source", source);
        m.put("name", name);
        m.put("description", description);
        m.put("impl", ownerClass);
        m.put("bindings", bindings);
        return m;
    }

    @Override
    public String toString() {
        return "SkillDefinition{" + kind + ", id=" + id + ", source=" + source + "}";
    }
}
