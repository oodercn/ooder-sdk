package net.ooder.scene.skill.registry;

import net.ooder.skills.api.SkillDefinition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * ★ S3-二期(2026-10-07)：**技能注册真源（唯一入表通道）**。
 *
 * <h3>要解决什么</h3>
 * <p>此前五套载体各有各的注册表（ToolEngine.toolRegistry / CapabilityRegistry.capabilities /
 * UnifiedSkillRegistry.unifiedRegistry+delegateRegistry / NlpSkillRegistry.skills / ActionExecutorImpl.actions），
 * 且存在多处"**写了但读不到**"：</p>
 * <ul>
 *   <li>{@code UnifiedSkillRegistryImpl.skillCapabilities}/{@code sceneGroupSkills} 只读不写
 *       ⇒ {@code findByCapability}/{@code findBySceneGroup} 恒空；</li>
 *   <li>运行期注册（MANIFEST/DYNAMIC/REMOTE）不更新分类索引 ⇒ 按 category/toolMode 查不到；</li>
 *   <li>同一 id 的覆盖关系取决于 {@code @PostConstruct} 先后 ⇒ **隐式**。</li>
 * </ul>
 * <p>本表是**单一真源**：所有载体经 {@link #register} 入表，反查索引**同一次写入即建立**，
 * 冲突按 {@link SkillCarrierKind#priority()} **显式裁决**并留痕。</p>
 *
 * <h3>模型口径</h3>
 * <p>统一模型 = {@link net.ooder.skills.api.SkillDefinition}（SDK 契约，skill-center 与
 * {@code /api/v1/skills} 已按它通信）；载体专属信息（kind / ownerClass / registerSource /
 * bindings）放入其自带 {@code metadata} 扩展位，**不改 SDK 契约**。</p>
 *
 * <h3>与各载体注册表的关系</h3>
 * <p>各载体注册表**保留**（它们仍是执行入口，承担各自的生命周期与调用链），
 * 但**写入统一经本表**，从而"全平台有哪些技能"只有一个答案。</p>
 */
@Component
public class SkillRegistrationTable {

    private static final Logger log = LoggerFactory.getLogger(SkillRegistrationTable.class);

    // ---- metadata 约定键（对外稳定） ----
    /** 载体类型（{@link SkillCarrierKind#code()}）。 */
    public static final String MD_KIND = "carrierKind";
    /** 实现类全名（排障用）。 */
    public static final String MD_OWNER_CLASS = "ownerClass";
    /** 注册来源（spring_scan / annotation_scan / constructor_injection / spi / business_resource）。 */
    public static final String MD_REGISTER_SOURCE = "registerSource";
    /** 载体自述绑定（{@code Map<String,String>}：capabilityId / businessScenarioGroup / flowDefId / activityId / category …）。 */
    public static final String MD_BINDINGS = "bindings";
    /** 若本项覆盖了既有注册，记录被覆盖方（{@code kind:ownerClass}）。 */
    public static final String MD_OVERRIDDEN = "overriddenFrom";

    /** 单条注册项（不可变）。 */
    public static final class Entry {
        private final SkillDefinition definition;
        private final SkillCarrierKind kind;
        private final String ownerClass;
        private final long seq;

        Entry(SkillDefinition definition, SkillCarrierKind kind, String ownerClass, long seq) {
            this.definition = definition;
            this.kind = kind;
            this.ownerClass = ownerClass;
            this.seq = seq;
        }

        public SkillDefinition definition() {
            return definition;
        }

        public SkillCarrierKind kind() {
            return kind;
        }

        public String ownerClass() {
            return ownerClass;
        }

        @Override
        public String toString() {
            return (kind != null ? kind.code() : "?") + ":" + ownerClass;
        }
    }

    private final Map<String, Entry> table = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> byKind = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> byCapability = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> bySceneGroup = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> byOwnerClass = new ConcurrentHashMap<>();
    private final List<String> conflicts = Collections.synchronizedList(new ArrayList<>());
    private final AtomicLong seq = new AtomicLong();

    /**
     * 唯一入表通道。
     *
     * @param def        统一技能定义（{@code skillId} 必填，为仲裁唯一键）
     * @param kind       载体类型（决定冲突优先级；{@code null} → 视为最低优先级）
     * @param ownerClass 实现类全名（可空）
     * @return 是否**采纳**本次注册（被更高优先级拒绝 → {@code false}；非异常路径）
     */
    public synchronized boolean register(SkillDefinition def, SkillCarrierKind kind, String ownerClass) {
        if (def == null) {
            return false;
        }
        String skillId = def.getSkillId();
        if (skillId == null || skillId.trim().isEmpty()) {
            log.warn("[SkillRegistry] 拒绝注册：skillId 为空（kind={}, owner={}）", kind, ownerClass);
            return false;
        }
        skillId = skillId.trim();

        Entry incoming = new Entry(def, kind, ownerClass, seq.incrementAndGet());
        Entry existing = table.get(skillId);
        if (existing != null) {
            int inc = kind == null ? Integer.MIN_VALUE : kind.priority();
            int cur = existing.kind() == null ? Integer.MIN_VALUE : existing.kind().priority();
            if (inc > cur) {
                String note = "覆盖: " + skillId + " 由 " + incoming + " 取代 " + existing
                    + "（priority " + inc + " > " + cur + "）";
                conflicts.add(note);
                log.warn("[SkillRegistry] {}", note);
                putMetadata(def, MD_OVERRIDDEN, existing.toString());
                index(incoming);
                table.put(skillId, incoming);
                return true;
            }
            String note = "忽略: " + skillId + " 已由 " + existing + " 注册，"
                + incoming + " 优先级不高于既有（" + inc + " <= " + cur + "）";
            conflicts.add(note);
            log.warn("[SkillRegistry] {}", note);
            return false;
        }
        index(incoming);
        table.put(skillId, incoming);
        return true;
    }

    /** 便捷入口：从 {@code metadata} 自描述读取 kind/ownerClass（缺失时按最低优先级处理）。 */
    public boolean register(SkillDefinition def) {
        if (def == null) {
            return false;
        }
        Map<String, Object> md = def.getMetadata();
        SkillCarrierKind kind = md == null ? null : SkillCarrierKind.fromCode(str(md.get(MD_KIND)));
        String owner = md == null ? null : str(md.get(MD_OWNER_CLASS));
        return register(def, kind, owner);
    }

    /**
     * ★ P0 存储总线(2026-10-08)：**条件移除** —— 仅当既有注册项确属 {@code expectedKind} 时才移除。
     *
     * <p>为什么必须带条件：下行装载器（如 BPM 声明式技能）只应对"自己注册进来的项"负责；
     * 若同一 {@code skillId} 现由更高优先级的代码载体持有，按 id 无条件删除会**误删代码注册**。
     * 故校验载体类型后再删，并从全部反查索引中摘除。</p>
     *
     * @return 是否实际移除
     */
    public synchronized boolean removeIfOwned(String skillId, SkillCarrierKind expectedKind) {
        if (skillId == null || skillId.trim().isEmpty()) {
            return false;
        }
        String id = skillId.trim();
        Entry existing = table.get(id);
        if (existing == null) {
            return false;
        }
        if (expectedKind != null && existing.kind() != expectedKind) {
            log.debug("[SkillRegistry] 跳过移除: {} 现由 {} 持有，非 {}",
                id, existing.kind(), expectedKind);
            return false;
        }
        table.remove(id);
        unindex(existing);
        log.info("[SkillRegistry] 已移除注册项: {}", existing);
        return true;
    }

    // ==================== 查询出口 ====================

    public SkillDefinition get(String skillId) {
        Entry e = skillId == null ? null : table.get(skillId.trim());
        return e == null ? null : e.definition();
    }

    public Entry entry(String skillId) {
        return skillId == null ? null : table.get(skillId.trim());
    }

    public Collection<Entry> entries() {
        return Collections.unmodifiableCollection(new ArrayList<>(table.values()));
    }

    public List<SkillDefinition> snapshot() {
        List<SkillDefinition> out = new ArrayList<>();
        for (Entry e : table.values()) {
            out.add(e.definition());
        }
        return out;
    }

    public int size() {
        return table.size();
    }

    /** 按载体类型反查（**真实写入**，非空壳）。 */
    public List<SkillDefinition> byKind(SkillCarrierKind kind) {
        return lookup(byKind, kind == null ? null : kind.code());
    }

    /**
     * 按能力反查（对接 {@code metadata.bindings.capabilityId} 与 {@code def.getCapabilities().keySet()}）。
     *
     * <p>★ 本索引在 {@link #index} 中**同一次写入即建立** —— 修复"声明了索引却从不写入 ⇒ 恒空"的既有缺陷。</p>
     */
    public List<SkillDefinition> byCapability(String capabilityId) {
        return lookup(byCapability, capabilityId);
    }

    /** 按业务场景组反查（对接 {@code metadata.bindings.businessScenarioGroup}）。 */
    public List<SkillDefinition> bySceneGroup(String sceneGroupId) {
        return lookup(bySceneGroup, sceneGroupId);
    }

    /** 按实现类反查。 */
    public List<SkillDefinition> byOwnerClass(String ownerClass) {
        return lookup(byOwnerClass, ownerClass);
    }

    /** 冲突/覆盖留痕（按发生顺序）。 */
    public List<String> conflicts() {
        synchronized (conflicts) {
            return new ArrayList<>(conflicts);
        }
    }

    /** 诊断摘要（启动自检/探针用）。 */
    public Map<String, Object> describe() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", table.size());
        Map<String, Integer> kinds = new LinkedHashMap<>();
        for (SkillCarrierKind k : SkillCarrierKind.values()) {
            int n = byKind.getOrDefault(k.code(), Collections.emptySet()).size();
            if (n > 0) {
                kinds.put(k.code(), n);
            }
        }
        m.put("byKind", kinds);
        m.put("capabilityIndex", byCapability.size());
        m.put("sceneGroupIndex", bySceneGroup.size());
        m.put("conflicts", conflicts());
        return m;
    }

    /** 仅测试/重载用。 */
    public synchronized void clear() {
        table.clear();
        byKind.clear();
        byCapability.clear();
        bySceneGroup.clear();
        byOwnerClass.clear();
        conflicts.clear();
        seq.set(0);
    }

    // ==================== 内部 ====================

    private void index(Entry e) {
        String id = e.definition().getSkillId();
        if (e.kind() != null) {
            byKind.computeIfAbsent(e.kind().code(), k -> ConcurrentHashMap.newKeySet()).add(id);
        }
        if (e.ownerClass() != null && !e.ownerClass().isEmpty()) {
            byOwnerClass.computeIfAbsent(e.ownerClass(), k -> ConcurrentHashMap.newKeySet()).add(id);
        }
        for (String cap : capabilitiesOf(e.definition())) {
            byCapability.computeIfAbsent(cap, k -> ConcurrentHashMap.newKeySet()).add(id);
        }
        String sg = bindingOf(e.definition(), "businessScenarioGroup");
        if (sg != null) {
            bySceneGroup.computeIfAbsent(sg, k -> ConcurrentHashMap.newKeySet()).add(id);
        }
    }

    /** 与 {@link #index(Entry)} 对称：从全部反查索引中摘除（供 {@link #removeIfOwned} 使用）。 */
    private void unindex(Entry e) {
        String id = e.definition().getSkillId();
        if (e.kind() != null) {
            removeFromIndex(byKind, e.kind().code(), id);
        }
        if (e.ownerClass() != null && !e.ownerClass().isEmpty()) {
            removeFromIndex(byOwnerClass, e.ownerClass(), id);
        }
        for (String cap : capabilitiesOf(e.definition())) {
            removeFromIndex(byCapability, cap, id);
        }
        String sg = bindingOf(e.definition(), "businessScenarioGroup");
        if (sg != null) {
            removeFromIndex(bySceneGroup, sg, id);
        }
    }

    private void removeFromIndex(Map<String, Set<String>> index, String key, String id) {
        Set<String> ids = index.get(key);
        if (ids != null) {
            ids.remove(id);
            if (ids.isEmpty()) {
                index.remove(key);
            }
        }
    }

    /** 能力键来源：{@code metadata.bindings.capabilityId} ∪ {@code def.getCapabilities().keySet()}。 */
    private Set<String> capabilitiesOf(SkillDefinition def) {
        Set<String> caps = new LinkedHashSet<>();
        String direct = bindingOf(def, "capabilityId");
        if (direct != null) {
            caps.add(direct);
        }
        Map<String, Object> declared = def.getCapabilities();
        if (declared != null) {
            for (String k : declared.keySet()) {
                if (k != null && !k.trim().isEmpty()) {
                    caps.add(k.trim());
                }
            }
        }
        return caps;
    }

    @SuppressWarnings("unchecked")
    private String bindingOf(SkillDefinition def, String key) {
        Map<String, Object> md = def.getMetadata();
        if (md == null) {
            return null;
        }
        Object bindings = md.get(MD_BINDINGS);
        if (!(bindings instanceof Map)) {
            return null;
        }
        Object v = ((Map<String, Object>) bindings).get(key);
        return v == null || String.valueOf(v).trim().isEmpty() ? null : String.valueOf(v).trim();
    }

    private List<SkillDefinition> lookup(Map<String, Set<String>> index, String key) {
        if (key == null || key.trim().isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> ids = index.get(key.trim());
        if (ids == null || ids.isEmpty()) {
            return Collections.emptyList();
        }
        List<SkillDefinition> out = new ArrayList<>();
        for (String id : ids) {
            Entry e = table.get(id);
            if (e != null) {
                out.add(e.definition());
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private void putMetadata(SkillDefinition def, String key, Object value) {
        Map<String, Object> md = def.getMetadata();
        if (md == null) {
            try {
                def.setMetadata(new LinkedHashMap<>());
                md = def.getMetadata();
            } catch (Throwable ignore) {
                return;
            }
        }
        if (md != null) {
            md.put(key, value);
        }
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
