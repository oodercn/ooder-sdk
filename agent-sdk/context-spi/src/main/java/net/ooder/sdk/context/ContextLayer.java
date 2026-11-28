package net.ooder.sdk.context;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/**
 * 上下文六层模型（全仓唯一层定义）。
 *
 * <pre>
 * L0 IDENTITY  身份层：会话/实例标识与参与者，写入后冻结
 * L1 RULE      规则层：系统指令、流程定义、路由与红线规则，部署级不可变
 * L2 SCENE     场景层：workMode/buildLevel/projectName 等会话级配置，可切换
 * L3 WORKING   工作层：当前活动的输入/输出/状态，活动级私有
 * L4 MEMORY    记忆层：历史摘要、轮次、检查点，append-only
 * L5 KNOWLEDGE 知识与产出物层：RAG 结果、文件、附件，引用式
 * </pre>
 *
 * <p>每层声明「谁写、活多久、什么算子」：{@code persistent} 表示是否落盘，
 * {@code activityScoped} 表示是否活动级私有，{@link #allowedOps()} 是**唯一**的
 * 层↔算子可组合矩阵；{@link #defaultOp()} 是该层的默认算子（allowedOps 的首项）。</p>
 */
public enum ContextLayer {

    IDENTITY("identity", 0, false, false, MergeOp.REPLACE),
    RULE("rule", 1, true, false, MergeOp.REPLACE),
    SCENE("scene", 2, true, false, MergeOp.PATCH, MergeOp.REPLACE),
    WORKING("working", 3, true, true, MergeOp.MERGE_FILL_NULL, MergeOp.REPLACE, MergeOp.DROP),
    MEMORY("memory", 4, true, true, MergeOp.APPEND, MergeOp.DROP),
    /**
     * 知识与产出物层：默认按引用合并；同时允许 {@link MergeOp#APPEND} ——
     * 内容寻址的条目（每次写入落在新地址）本质是追加，且 APPEND 在已存在地址上会拒绝异值改写，
     * 与"引用/产出物不可被悄悄改写"一致。
     */
    KNOWLEDGE("knowledge", 5, true, true, MergeOp.UNION_BY_REF, MergeOp.MERGE_FILL_NULL,
            MergeOp.APPEND, MergeOp.DROP);

    private final String key;
    private final int level;
    private final boolean persistent;
    private final boolean activityScoped;
    private final MergeOp defaultOp;
    private final Set<MergeOp> allowedOps;

    ContextLayer(String key, int level, boolean persistent, boolean activityScoped, MergeOp defaultOp, MergeOp... extraOps) {
        this.key = key;
        this.level = level;
        this.persistent = persistent;
        this.activityScoped = activityScoped;
        this.defaultOp = defaultOp;
        EnumSet<MergeOp> ops = EnumSet.of(defaultOp, extraOps);
        this.allowedOps = Collections.unmodifiableSet(ops);
    }

    /** 层键（用于地址与序列化）。 */
    public String key() {
        return key;
    }

    /** 层级序号 L0–L5。 */
    public int level() {
        return level;
    }

    /** 是否持久化。 */
    public boolean isPersistent() {
        return persistent;
    }

    /** 是否活动级私有（活动结束即沉降）。 */
    public boolean isActivityScoped() {
        return activityScoped;
    }

    /** 该层的默认算子。 */
    public MergeOp defaultOp() {
        return defaultOp;
    }

    /** 该层允许的算子集合（不可变）。 */
    public Set<MergeOp> allowedOps() {
        return allowedOps;
    }

    /** 层↔算子可组合性判定的唯一入口。 */
    public boolean allows(MergeOp op) {
        return op != null && allowedOps.contains(op);
    }

    public static ContextLayer fromKey(String key) {
        if (key != null) {
            String normalized = key.trim().toLowerCase(Locale.ROOT);
            for (ContextLayer layer : values()) {
                if (layer.key.equals(normalized)) {
                    return layer;
                }
            }
        }
        throw new ContextContractException("layer.unknown", "未知上下文层: " + key);
    }
}
