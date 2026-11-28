package net.ooder.scene.skill.registry;

import net.ooder.skills.api.SkillDefinition;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * ★ S3-二期(2026-10-07)：**统一技能定义的构造器** —— 把"载体专属信息放 metadata"这一约定收敛到一处。
 *
 * <p>统一模型 = {@link SkillDefinition}（SDK 契约）。载体差异（kind / ownerClass / registerSource /
 * bindings）统一写入其 {@code metadata} 扩展位，键名见 {@link SkillRegistrationTable} 的
 * {@code MD_*} 常量。**各层构造统一走本类**，避免键名/写法在 7 处注册点漂移。</p>
 */
public final class SkillDefinitions {

    private SkillDefinitions() {
    }

    /**
     * 构造一条统一技能定义。
     *
     * @param skillId     技能标识（各载体的自然键）
     * @param kind        载体类型（可空 → 最低优先级）
     * @param name        展示名（可空）
     * @param description 描述（可空）
     * @param ownerClass  实现类全名（可空）
     * @param bindings    载体自述绑定（可空；如 capabilityId / businessScenarioGroup / flowDefId / activityId / category）
     */
    public static SkillDefinition of(String skillId, SkillCarrierKind kind, String name, String description,
                                     String ownerClass, Map<String, String> bindings) {
        SkillDefinition def = SkillDefinition.create(skillId, kind == null ? null : kind.code());
        if (name != null && !name.trim().isEmpty()) {
            def.setName(name.trim());
        }
        if (description != null && !description.trim().isEmpty()) {
            def.setDescription(description.trim());
        }
        Map<String, Object> md = new LinkedHashMap<>();
        if (kind != null) {
            md.put(SkillRegistrationTable.MD_KIND, kind.code());
            md.put(SkillRegistrationTable.MD_REGISTER_SOURCE, kind.defaultSource());
        }
        if (ownerClass != null && !ownerClass.trim().isEmpty()) {
            md.put(SkillRegistrationTable.MD_OWNER_CLASS, ownerClass.trim());
        }
        if (bindings != null && !bindings.isEmpty()) {
            Map<String, String> b = new LinkedHashMap<>();
            for (Map.Entry<String, String> e : bindings.entrySet()) {
                if (e.getKey() != null && e.getValue() != null && !e.getValue().trim().isEmpty()) {
                    b.put(e.getKey(), e.getValue().trim());
                }
            }
            if (!b.isEmpty()) {
                md.put(SkillRegistrationTable.MD_BINDINGS, b);
            }
        }
        def.setMetadata(md);
        return def;
    }

    /** 便捷入口：单一绑定键（{@code k}/{@code v} 为空 → 无绑定）。 */
    public static SkillDefinition of(String skillId, SkillCarrierKind kind, String name, String description,
                                     String ownerClass, String k, String v) {
        Map<String, String> b = new LinkedHashMap<>();
        if (k != null) {
            b.put(k, v);
        }
        return of(skillId, kind, name, description, ownerClass, b);
    }
}
