package net.ooder.scene.flow.definition;

import net.ooder.scene.flow.definition.ContextLoadPolicy.LoadLevelConfig;
import net.ooder.scene.flow.persistence.ContextLayer;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * {@link ContextLoadPolicy} 的运行时解析器 —— 把"流程定义里的装载策略"翻译成"引擎可直接用的参数"。
 *
 * <p><b>接线背景（2026-09-11）</b>：该策略此前<b>全仓零消费</b>（{@code getLoadLevel/getLoadLevels/
 * getStaticLayers/getDynamicLayers} 无调用方），文档
 * {@code docs/流程核心设计-知识图谱.md §1.2.2} 却已声明其消费方为 ContextLayerManager。
 * 本类作为<b>唯一解析入口</b>，供以下真实落点读取：
 * <ul>
 *   <li>token 预算 → {@code BaseChatScene#getDefaultTokenBudget(ChatContext)}（知识渐进加载预算）</li>
 *   <li>历史轮次 → {@code RadSceneContextHelper#buildHistoryMessages}（喂 LLM 的历史条数）</li>
 *   <li>装载层范围 → {@code LlmAgentDelegateImpl#resolveConfiguredReadLayers}（活动未显式配置时的层组合）</li>
 *   <li>实例数据粒度 → {@code LlmAgentDelegateImpl#appendLayerMessage}（summary/detail/on-demand）</li>
 *   <li>选层 → {@code DesignIntensityHelper#getContextLoadLevel}（设计强度 → 级别名，此前零调用）</li>
 * </ul>
 *
 * <p><b>安全约定</b>：
 * <ol>
 *   <li><b>零配置零影响</b>：策略缺失/级别缺失/字段为 0 时一律返回调用方传入的 {@code fallback}；</li>
 *   <li><b>可一键关闭</b>：系统属性 {@code ooder.context.loadpolicy.enabled=false} 时 {@link #enabled()} 为 false，
 *       所有落点退回存量硬编码行为（灰度/回滚用）；</li>
 *   <li>本类<b>不抛异常</b>，解析失败按 fallback 处理。</li>
 * </ol>
 */
public final class ContextLoadPolicyResolver {

    /** 内置级别名（与 {@link ContextLoadPolicy} 构造器种子的键一致） */
    public static final String LEVEL_STANDARD = "standard";
    public static final String LEVEL_DEEP_DESIGN = "deepDesign";

    /** 实例数据粒度：摘要（值截断）/ 明细（全量）/ 按需（仅键名） */
    public static final String MODE_SUMMARY = "summary";
    public static final String MODE_DETAIL = "detail";
    public static final String MODE_ON_DEMAND = "on-demand";

    /**
     * ★ 2026-10-16 面板投影：装载级别名的**枚举形态**（供 {@code @BpmField.enumClass} 反射生成下拉）。
     *
     * <p><b>为什么不新建独立枚举类</b>：级别名的唯一真相是上方的 {@link #LEVEL_STANDARD}/
     * {@link #LEVEL_DEEP_DESIGN} 常量（{@code ContextLoadPolicy} 构造器按同名字键种子、解析器按同名查找）。
     * 再造一个枚举类就会出现"两套字面量漂移"——本枚举的 code <b>直接引用常量</b>（编译期绑定），
     * 改常量此处必然跟着编译失败，从结构上消除漂移。</p>
     *
     * <p>此前 {@code ContextLoadPolicy.defaultLoadLevel} 是 {@code type="select"} 却无 {@code enumClass}
     * ⇒ 前端下拉恒空、该属性实际不可配（属性面板审计测试抓出）。</p>
     */
    public enum LoadLevelName implements net.ooder.bpm.metadata.enums.TypedEnum {
        STANDARD(LEVEL_STANDARD, "标准级别"),
        DEEP_DESIGN(LEVEL_DEEP_DESIGN, "深度设计级别");

        private final String code;
        private final String label;

        LoadLevelName(String code, String label) { this.code = code; this.label = label; }

        @Override public String getCode() { return code; }
        @Override public String getLabel() { return label; }
        @Override public String getDescription() { return label; }
    }

    /**
     * ★ 2026-10-16 面板投影：实例数据粒度的枚举形态（同上，code 直接引用 MODE_* 常量）。
     */
    public enum InstanceDataMode implements net.ooder.bpm.metadata.enums.TypedEnum {
        SUMMARY(MODE_SUMMARY, "摘要（截断）"),
        DETAIL(MODE_DETAIL, "明细（全量）"),
        ON_DEMAND(MODE_ON_DEMAND, "按需（仅键名）");

        private final String code;
        private final String label;

        InstanceDataMode(String code, String label) { this.code = code; this.label = label; }

        @Override public String getCode() { return code; }
        @Override public String getLabel() { return label; }
        @Override public String getDescription() { return label; }
    }

    /** 摘要模式单值最大字符数 / 最多键数 */
    private static final int SUMMARY_VALUE_MAX = 120;
    private static final int SUMMARY_KEY_MAX = 30;
    /** 历史轮次上限（防止 definition.json 写入异常大值） */
    private static final int HISTORY_LIMIT_CAP = 200;

    private ContextLoadPolicyResolver() {
    }

    /** 总开关：默认开启，{@code -Dooder.context.loadpolicy.enabled=false} 可关闭（立即可回滚） */
    public static boolean enabled() {
        try {
            String v = System.getProperty("ooder.context.loadpolicy.enabled");
            if (v == null) {
                v = System.getenv("OODER_CONTEXT_LOADPOLICY_ENABLED");
            }
            return v == null || !"false".equalsIgnoreCase(v.trim());
        } catch (Exception e) {
            return true;
        }
    }

    /**
     * 选定装载级别名（优先级：强制深度设计 &gt; 强度推导 &gt; 流程默认级别）。
     *
     * @param intensityLevel 由设计强度推导出的级别名（可为 null，如 {@code DesignIntensityHelper#getContextLoadLevel}）
     */
    public static String pickLevelName(ContextLoadPolicy policy, String intensityLevel, boolean deepDesignRequired) {
        if (deepDesignRequired) return LEVEL_DEEP_DESIGN;
        if (intensityLevel != null && !intensityLevel.trim().isEmpty()) return intensityLevel.trim();
        String def = policy != null ? policy.getDefaultLoadLevelName() : null;
        return (def == null || def.trim().isEmpty()) ? LEVEL_STANDARD : def.trim();
    }

    /** 解析出级别的参数对象；策略/级别缺失时回落到内置 standard（永不返回 null） */
    public static LoadLevelConfig resolve(ContextLoadPolicy policy, String levelName) {
        try {
            if (policy != null) {
                LoadLevelConfig cfg = policy.getLoadLevel(levelName);
                if (cfg != null) return cfg;
            }
        } catch (Exception ignore) {
            // 回落
        }
        return LoadLevelConfig.standard();
    }

    /** 便捷重载：按（强度级别, 强制深度设计）直接解析 */
    public static LoadLevelConfig resolve(ContextLoadPolicy policy, String intensityLevel, boolean deepDesignRequired) {
        return resolve(policy, pickLevelName(policy, intensityLevel, deepDesignRequired));
    }

    /**
     * 历史轮次上限：<b>仅当该级别显式声明 maxHistoryRounds</b> 时生效（并做上限保护），否则返回 fallback。
     *
     * <p>显式门控的必要性：{@code loadLevelFromMap} 的工厂默认值是 3，若不门控会把存量"喂 10 条历史"
     * 悄悄降为 3 条 —— 违背零配置零影响。</p>
     */
    public static int historyLimit(ContextLoadPolicy policy, String intensityLevel, boolean deepDesignRequired,
                                   int fallback) {
        try {
            // ★ 门控级别必须与"实际取值级别"一致：若按强度级别判显式而按 pickLevelName 取值，
            //   强制 deepDesign 时会读到 deepDesign 的工厂默认值(3) → 违背零配置零影响。
            String level = pickLevelName(policy, intensityLevel, deepDesignRequired);
            if (!isExplicit(policy, level, "maxHistoryRounds", null)) return fallback;
            int rounds = resolve(policy, level).getMaxHistoryRounds();
            if (rounds > 0) return Math.min(rounds, HISTORY_LIMIT_CAP);
        } catch (Exception ignore) {
            // 回落
        }
        return fallback;
    }

    /**
     * token 预算：<b>仅当该级别显式声明 tokenBudget</b> 时生效，否则返回 fallback。
     */
    public static int tokenBudget(ContextLoadPolicy policy, String intensityLevel, boolean deepDesignRequired,
                                  int fallback) {
        try {
            // ★ 同 historyLimit：门控与取值用同一级别
            String level = pickLevelName(policy, intensityLevel, deepDesignRequired);
            if (!isExplicit(policy, level, "tokenBudget", null)) return fallback;
            int budget = resolve(policy, level).getTokenBudget();
            if (budget > 0) return budget;
        } catch (Exception ignore) {
            // 回落
        }
        return fallback;
    }

    /** 该字段是否被<b>显式声明</b>（级别字段 {@code <level>.<field>} 或顶层 {@code <policyField>}） */
    public static boolean isExplicit(ContextLoadPolicy policy, String levelName, String levelField, String policyField) {
        try {
            if (policy == null) return false;
            if (policyField != null && policy.hasExplicitPolicyKey(policyField)) return true;
            if (levelField == null) return false;
            return policy.hasExplicitLevelKey(effectiveLevelName(policy, levelName), levelField);
        } catch (Exception ignore) {
            return false;
        }
    }

    /** 级别名归一：空则取流程默认级别 */
    private static String effectiveLevelName(ContextLoadPolicy policy, String levelName) {
        return (levelName == null || levelName.trim().isEmpty())
            ? pickLevelName(policy, null, false) : levelName.trim();
    }

    /** 实例数据粒度：级别未配置时返回 detail（存量全量行为） */
    public static String instanceDataMode(ContextLoadPolicy policy, String intensityLevel, boolean deepDesignRequired) {
        try {
            LoadLevelConfig cfg = resolve(policy, intensityLevel, deepDesignRequired);
            String mode = cfg.getInstanceDataMode();
            if (mode != null && !mode.trim().isEmpty()) return mode.trim();
        } catch (Exception ignore) {
            // 回落
        }
        return MODE_DETAIL;
    }

    /**
     * 装载层范围 = {@code staticLayers ∪ loadLevel(layers)}，按 {@link ContextLayer} 声明顺序排序去重。
     *
     * @return 空列表表示"策略未声明层"，调用方应退回存量行为（不要当作"什么都不加载"）
     */
    public static List<ContextLayer> layerScope(ContextLoadPolicy policy, String intensityLevel,
                                                boolean deepDesignRequired) {
        // ★ 门控与取值用同一级别（同 historyLimit）
        String level = pickLevelName(policy, intensityLevel, deepDesignRequired);
        // 仅当显式声明了 staticLayers 或该级别的 layers 时才生效，否则返回空（调用方回落存量层组合）
        if (!isExplicit(policy, level, "layers", "staticLayers")) {
            return new ArrayList<>();
        }
        List<ContextLayer> merged = mergeLayers(policy != null ? policy.getStaticLayers() : null,
                resolve(policy, level).getLayers());
        return merged;
    }

    /** 合并且按枚举声明顺序排序去重；入参可为 null */
    public static List<ContextLayer> mergeLayers(List<ContextLayer> a, List<ContextLayer> b) {
        LinkedHashSet<ContextLayer> set = new LinkedHashSet<>();
        if (a != null) set.addAll(a);
        if (b != null) set.addAll(b);
        List<ContextLayer> out = new ArrayList<>();
        for (ContextLayer layer : ContextLayer.values()) {
            if (set.contains(layer)) out.add(layer);
        }
        return out;
    }

    /** 层列表 → 逗号分隔的键名（观测/日志用） */
    public static String layersToKeys(List<ContextLayer> layers) {
        if (layers == null || layers.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (ContextLayer layer : layers) {
            if (sb.length() > 0) sb.append(',');
            sb.append(layer.getKey());
        }
        return sb.toString();
    }

    /**
     * 仅当该级别在 definition.json 中<b>显式声明</b>了 {@code instanceDataMode} 时返回其取值，否则返回 null。
     *
     * <p>必要性：{@link ContextLoadPolicy} 的工厂默认值就是 {@code summary}，若不加区分地按默认值渲染，
     * 存量流程会从"全量注入"被悄悄改成"截断注入" → 违背零配置零影响。调用方拿到 null 时应保持存量全量渲染。</p>
     */
    public static String explicitInstanceDataMode(ContextLoadPolicy policy, String levelName) {
        try {
            if (!isExplicit(policy, levelName, "instanceDataMode", null)) return null;
            return resolve(policy, effectiveLevelName(policy, levelName)).getInstanceDataMode();
        } catch (Exception ignore) {
            // 视为未显式配置
        }
        return null;
    }

    /**
     * 按 {@code instanceDataMode} 渲染实例数据文本。
     *
     * <ul>
     *   <li>{@code detail}（默认/未知值）→ 全量（存量行为）</li>
     *   <li>{@code summary} → 最多 {@value #SUMMARY_KEY_MAX} 个键，单值截断到 {@value #SUMMARY_VALUE_MAX} 字符</li>
     *   <li>{@code on-demand} → 仅键名清单（值不注入）</li>
     * </ul>
     */
    public static String renderInstanceData(Map<String, Object> data, String mode) {
        if (data == null || data.isEmpty()) return "";
        String m = mode == null ? MODE_DETAIL : mode.trim().toLowerCase();
        if (MODE_SUMMARY.equals(m)) {
            StringBuilder sb = new StringBuilder("{");
            int n = 0;
            for (Map.Entry<String, Object> e : data.entrySet()) {
                if (n >= SUMMARY_KEY_MAX) {
                    sb.append(", ...(截断)");
                    break;
                }
                if (n > 0) sb.append(", ");
                String v = String.valueOf(e.getValue());
                if (v != null && v.length() > SUMMARY_VALUE_MAX) {
                    v = v.substring(0, SUMMARY_VALUE_MAX) + "…";
                }
                sb.append(e.getKey()).append('=').append(v);
                n++;
            }
            return sb.append('}').toString();
        }
        if (MODE_ON_DEMAND.equals(m)) {
            return "(按需模式，仅键名) " + data.keySet();
        }
        return String.valueOf(data);
    }
}
