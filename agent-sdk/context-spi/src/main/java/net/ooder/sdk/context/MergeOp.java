package net.ooder.sdk.context;

/**
 * 上下文迭代算子（唯一合并语义集合）。
 *
 * <p>任何上下文写入都必须显式声明算子；**不存在默认算子**。这消除了历史上并存的
 * 5 种隐式语义（无条件 putAll / 无条件 put / 仅补 null / 仅补缺失 key / 显式 remove）。</p>
 *
 * <p>算子与层的可组合性由 {@link ContextLayer#allowedOps()} 单一裁定，
 * 见 {@link ContextLayer#allows(MergeOp)}。</p>
 */
public enum MergeOp {

    /**
     * 整体替换（需 reason）。允许写入 null —— 这是「非空不覆盖」原则的**唯一例外**。
     * 仅允许用于 {@link ContextLayer#IDENTITY}、{@link ContextLayer#RULE} 与显式请求的 {@link ContextLayer#SCENE}。
     */
    REPLACE("replace", "整体替换，允许显式置 null"),

    /**
     * 仅当目标无该键或值为 null 时写入；入参为 null 时忽略。
     * 是 {@link ContextLayer#WORKING} 的唯一默认算子 —— 把「陈旧优先」从隐式规则升级为显式契约。
     */
    MERGE_FILL_NULL("mergeFillNull", "非空不覆盖，仅补缺失/null"),

    /**
     * 字段级增量：只更新 payload 中显式给出的**非 null** 键，其他键原样保留。
     * 入参 null 视为「未提供」而非「清除」；需要清除请用 {@link #DROP}。
     */
    PATCH("patch", "字段级增量，不删他字段"),

    /**
     * 追加（append-only）：键不存在则新增；键已存在且值相同则跳过；值不同则**拒绝**。
     * 用于 {@link ContextLayer#MEMORY} —— 历史不可被改写。
     */
    APPEND("append", "追加，冲突即拒（历史不可改写）"),

    /**
     * 值与引用按引合并：值走 {@link #MERGE_FILL_NULL} 语义，引用按内容哈希去重。
     * 用于 {@link ContextLayer#KNOWLEDGE} —— 知识与产出物只传引用，不内联正文。
     */
    UNION_BY_REF("unionByRef", "引用集合并（按 hash 去重）"),

    /**
     * 显式删除（需 reason）。payload 的 key 集合表示要删除的键；入参引用表示要移除的引用。
     */
    DROP("drop", "显式删除，需 reason 与白名单");

    private final String code;
    private final String description;

    MergeOp(String code, String description) {
        this.code = code;
        this.description = description;
    }

    public String code() {
        return code;
    }

    public String description() {
        return description;
    }

    public static MergeOp fromCode(String code) {
        if (code != null) {
            for (MergeOp op : values()) {
                if (op.code.equalsIgnoreCase(code.trim())) {
                    return op;
                }
            }
        }
        throw new ContextContractException("op.unknown", "未知上下文算子: " + code);
    }
}
