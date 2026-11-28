package net.ooder.scene.skill.executor;

import net.ooder.skills.executor.SkillExecutor;
import net.ooder.skills.executor.SkillInvocation;
import net.ooder.skills.executor.SkillOrchestrator;
import net.ooder.skills.executor.SkillResult;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;

/**
 * ★ S3 二期 二-1(2026-10-02)：**技能执行器登记表**（统一门面的装配点）。
 *
 * <p>两条来源合并，按 {@code id} 去重（**Spring 优先，SPI 仅补缺失**）：</p>
 * <ol>
 *   <li>Spring Bean（{@code List<SkillExecutor>}）—— 本批次适配器的正常来源；</li>
 *   <li>Java SPI（{@code META-INF/services/net.ooder.scene.skill.SkillExecutor}）—— 供后续
 *       业务模块在不引入 Spring 依赖的前提下补适配器。</li>
 * </ol>
 *
 * <p>**为何 {@code @Lazy(false)}**：宿主 {@code spring.main.lazy-initialization=true}，
 * 若本类无任何注入点则不会被实例化，适配器也不会被"拉起来"（同 {@code NlpSkillRegistry} 的既有教训，
 * 见其类注释 Loop修复#11）。此处显式提前初始化。</p>
 */
@Component
@Lazy(false)
public class SkillExecutorRegistry {

    private static final Logger log = LoggerFactory.getLogger(SkillExecutorRegistry.class);

    private final Map<String, SkillExecutor> byId = new LinkedHashMap<>();

    /** 具体技能 id → 适配器（由各适配器 {@code skillIds()} 自述建立，用于跨载体派发） */
    private final Map<String, SkillExecutor> bySkillId = new LinkedHashMap<>();

    /**
     * ★ S3 二期 二-4 批次二(2026-10-02)：**技能集索引是否已"完整"建立**。
     *
     * <p>为什么需要：构造期建索引是一份**快照**，而适配器的 {@code skillIds()} 依赖各自的载体内注册表
     * （如 {@code ActionExecutor}/{@code CapabilityRegistry}/{@code ToolEngine}），它们可能在本门面**之后**
     * 才填充。实测：给 {@code SceneToolHelper} 注入本门面后，本 Bean 被更早创建 ⇒ 沙箱侧构造期
     * 仅索引到 56 个（应为 405）。功能不受影响（{@link #execute}/{@link #find} 有 {@link #reindex} 兜底），
     * 但**诊断数字失真**且属潜在脆弱点。故索引改为**首次读取时补全一次**（幂等）。</p>
     */
    private volatile boolean indexComplete = false;

    /**
     * ★ 批 2b-3(2026-10-07)：**编排族入口**（{@code ChatScene} 等）—— 与能力族**并列**索引于同一门面。
     *
     * <p>两族不合并（语义不同，见 {@link SkillOrchestrator} 类注释），但**统一由本门面暴露**，
     * 从而"全平台入口"也只有一处可查。</p>
     */
    private final Map<String, SkillOrchestrator> orchestrators = new LinkedHashMap<>();

    @Autowired
    public SkillExecutorRegistry(List<SkillExecutor> springExecutors,
                                 List<SkillOrchestrator> springOrchestrators) {
        if (springExecutors != null) {
            for (SkillExecutor e : springExecutors) {
                register(e, "spring_bean");
            }
        }
        // ★ SPI 补充（仅补缺失，不覆盖 Spring 实例）
        try {
            for (SkillExecutor e : ServiceLoader.load(SkillExecutor.class)) {
                register(e, "spi");
            }
        } catch (Throwable t) {
            log.warn("[S3] SkillExecutor SPI 解析失败（忽略）: {}", t.toString());
        }
        // ★ 批 2b-3：编排族（能力族/编排族各一族，并列注册）
        if (springOrchestrators != null) {
            for (SkillOrchestrator o : springOrchestrators) {
                if (o == null || o.id() == null || o.id().trim().isEmpty()) {
                    continue;
                }
                SkillOrchestrator prev = orchestrators.putIfAbsent(o.id().trim(), o);
                if (prev != null) {
                    log.warn("[S3] SkillOrchestrator id 冲突，保留先注册者: id={}", o.id());
                }
            }
            log.info("[S3] SkillOrchestrator 注册: {} 个", orchestrators.size());
        }
    }

    /** 编排族入口查询（★ 批 2b-3）。 */
    public SkillOrchestrator findOrchestrator(String id) {
        return id == null ? null : orchestrators.get(id.trim());
    }

    /** 全部编排族入口（只读）。 */
    public java.util.Collection<SkillOrchestrator> orchestrators() {
        return java.util.Collections.unmodifiableCollection(orchestrators.values());
    }

    /** 编排族入口数（诊断用）。 */
    public int orchestratorCount() {
        return orchestrators.size();
    }

    private void register(SkillExecutor e, String source) {
        if (e == null) return;
        String id = e.id();
        if (id == null || id.trim().isEmpty()) {
            log.warn("[S3] 忽略无 id 的 SkillExecutor: {}", e.getClass().getName());
            return;
        }
        if (byId.containsKey(id)) {
            log.debug("[S3] SkillExecutor 已存在，跳过（{}）: {}", source, id);
            return;
        }
        byId.put(id, e);
        // 技能集索引（首见优先；跨载体不重名假设由各自载体保证）
        Set<String> owned = e.skillIds();
        if (owned != null) {
            for (String sid : owned) {
                if (sid == null || sid.trim().isEmpty()) continue;
                SkillExecutor prev = bySkillId.putIfAbsent(sid, e);
                if (prev != null && prev != e) {
                    log.warn("[S3] 技能 id 冲突，保留先注册者: skillId={} 已属 {}，忽略 {}", sid, prev.id(), id);
                }
            }
        }
        log.info("[S3] SkillExecutor 注册[{}]: id={}, kind={}, requiresNativeContext={}, skillIds={}",
                source, id, e.definition() != null ? e.definition().getSkillType() : null, e.requiresNativeContext(), owned != null ? owned.size() : 0);
    }

    public SkillExecutor get(String id) {
        return byId.get(id);
    }

    /**
     * ★ 二-4 批次二：首次读取时**补全**技能集索引（幂等）。
     *
     * <p>解决"构造期快照"在 Bean 初始化顺序变化下的失真（见 {@link #indexComplete} 注释）。
     * 与 {@link #reindex} 的区别：本方法是**一次性全量补全**（读取路径入口调用），
     * {@code reindex} 是**单键按需**兜底（写入/派发未命中时调用）；两者都幂等且结果一致。</p>
     */
    private synchronized void ensureIndex() {
        if (indexComplete) return;
        int before = bySkillId.size();
        for (SkillExecutor e : byId.values()) {
            Set<String> owned;
            try {
                owned = e.skillIds();
            } catch (Throwable t) {
                log.warn("[S3] 适配器 skillIds() 异常（忽略）: id={}, error={}", e.id(), t.toString());
                owned = null;
            }
            if (owned == null) continue;
            for (String sid : owned) {
                if (sid == null || sid.trim().isEmpty()) continue;
                SkillExecutor prev = bySkillId.putIfAbsent(sid, e);
                if (prev != null && prev != e) {
                    log.warn("[S3] 技能 id 冲突，保留先注册者: skillId={} 已属 {}，忽略 {}", sid, prev.id(), e.id());
                }
            }
        }
        indexComplete = true;
        if (bySkillId.size() != before) {
            log.info("[S3] SkillExecutor 技能集索引已补全: {} → {} 个技能 id", before, bySkillId.size());
        }
    }

    /**
     * ★ S3 二期 二-1：按"适配器 id 或具体技能 id"定位执行器（与 {@link #execute} 同口径）。
     *
     * @return 未命中返回 null
     */
    public SkillExecutor find(String skillId) {
        if (skillId == null) return null;
        ensureIndex();
        SkillExecutor e = byId.get(skillId);
        if (e != null) return e;
        e = bySkillId.get(skillId);
        return e != null ? e : reindex(skillId);
    }

    public Collection<SkillExecutor> all() {
        return Collections.unmodifiableCollection(byId.values());
    }

    public Set<String> ids() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(byId.keySet()));
    }

    public int size() {
        return byId.size();
    }

    /** 已索引的具体技能数（由各适配器 {@code skillIds()} 汇总；首次读取时补全索引）。 */
    public int skillCount() {
        ensureIndex();
        return bySkillId.size();
    }

    /**
     * 统一执行入口：按 {@link SkillInvocation#skillId()} 派发 —— 先按适配器 id 精确匹配，
     * 再按各适配器自述的 {@code skillIds()} 跨载体派发。
     *
     * @return 未注册 → {@link SkillResult#fail(String)}
     */
    public SkillResult execute(SkillInvocation invocation) {
        if (invocation == null || invocation.skillId() == null) {
            return SkillResult.fail("skillId 为空");
        }
        ensureIndex();
        SkillExecutor e = byId.get(invocation.skillId());
        if (e == null) {
            e = bySkillId.get(invocation.skillId());
        }
        if (e == null) {
            // ★ S3 二期 二-2 修正：**未命中时惰性重建技能集索引**。
            //   根因实测：carrier 的 skillIds() 在门面构造时是一份**快照**，而某些载体的注册表
            //   （如 ActionExecutorImpl 的动作）是在其它 Bean 初始化过程中才填充的 ——
            //   若在构造期索引，会永久漏掉这批技能（实测 carrier-unified-action 的 skillCount=0）。
            e = reindex(invocation.skillId());
        }
        if (e == null) {
            return SkillResult.fail("未注册的技能: " + invocation.skillId()
                    + "（适配器: " + ids() + "；技能数: " + bySkillId.size() + "）");
        }
        return e.execute(invocation);
    }

    /** 逐个询问适配器"是否拥有该 skillId"，命中则补入索引并返回。 */
    private synchronized SkillExecutor reindex(String skillId) {
        if (bySkillId.containsKey(skillId)) {
            return bySkillId.get(skillId);
        }
        for (SkillExecutor e : byId.values()) {
            Set<String> owned = e.skillIds();
            if (owned == null || !owned.contains(skillId)) continue;
            SkillExecutor prev = bySkillId.putIfAbsent(skillId, e);
            SkillExecutor hit = prev != null ? prev : e;
            log.info("[S3] SkillExecutor 惰性补索引: skillId={} → {}", skillId, hit.id());
            return hit;
        }
        return null;
    }

    /** 供诊断/端点使用的一览（id → kind）。 */
    public List<Map<String, Object>> describe() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (SkillExecutor e : byId.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", e.id());
            net.ooder.skills.api.SkillDefinition d = e.definition();
            m.put("kind", d != null ? d.getSkillType() : null);
            m.put("impl", e.getClass().getName());
            m.put("requiresNativeContext", e.requiresNativeContext());
            // ★ 二-2：live 技能数（不读构造期快照 —— 部分载体的注册表在别的 Bean 初始化时才填充）
            try {
                Set<String> owned = e.skillIds();
                m.put("skillCount", owned.size());
                if (owned.isEmpty()) {
                    m.put("sampleSkillIds", Collections.emptyList());
                } else {
                    List<String> sample = new ArrayList<>();
                    for (String s : owned) {
                        if (sample.size() >= 8) break;
                        sample.add(s);
                    }
                    m.put("sampleSkillIds", sample);
                }
            } catch (Throwable t) {
                m.put("skillCount", null);
            }
            out.add(m);
        }
        return out;
    }
}
