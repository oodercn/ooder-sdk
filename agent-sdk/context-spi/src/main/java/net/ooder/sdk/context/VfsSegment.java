package net.ooder.sdk.context;

import java.util.Locale;

/**
 * VFS 地址段（封闭枚举，全仓唯一命名空间根分类）。
 *
 * <p>全局扁平寻址的核心约定：**一级段即语义分类**，不再出现「人 → 会话 → 消息」这类
 * 按主体嵌套的多级树。每个段声明自己的写入语义（{@link WriteSemantics}）与
 * 键个数区间（{@link #minKeys()} / {@link #maxKeys()}，{@code -1} 表示无上界）。</p>
 *
 * <p>键个数区间而非固定值，是为了支持**源分区 / 追加序号**这两种合法扩展：
 * 例如 {@code instctx} 允许 3~4 键 —— 3 键为层文档（{@code pid/scope/layer}），
 * 4 键为分区条目（{@code pid/scope/layer/source} 或 {@code pid/scope/layer/seq}）。</p>
 *
 * <p>段的物理落点由 {@link ContextAddress#toPath(String)} 单点决定；本枚举不拼路径。</p>
 */
public enum VfsSegment {

    /** 流程定义（版本化只读）。 keys: flowDefId / version */
    DEF("def", WriteSemantics.CREATE_ONLY, 2, 2, "流程定义"),

    /** 活动定义（版本化只读）。 keys: flowDefId / version / activityId */
    DEF_ACT("defact", WriteSemantics.CREATE_ONLY, 3, 3, "活动定义"),

    /** 流程实例元数据。 keys: processInstId */
    INST("inst", WriteSemantics.CAS, 1, 1, "流程实例元数据"),

    /** 六层上下文落点。 keys: processInstId / activityInstId 或 _ / layer [/ source 或 seq] */
    INST_CTX("instctx", WriteSemantics.MERGE, 3, 4, "流程分层上下文"),

    /** 检查点 / 恢复锚点。 keys: processInstId / snapshotId */
    INST_SNAP("instsnap", WriteSemantics.APPEND_ONLY, 2, 2, "检查点"),

    /** 实例知识（RAG / 动态知识）。 keys: processInstId / scope(/scopeId) */
    INST_KNOW("instknow", WriteSemantics.MERGE, 1, -1, "实例知识"),

    /** 产出物（引用式）。 keys: processInstId / artifactId */
    INST_ART("instart", WriteSemantics.APPEND_ONLY, 1, -1, "产出物"),

    /** 对话元数据（含 owner / participants / ACL）。 keys: conversationId */
    CONV("conv", WriteSemantics.CAS, 1, 1, "对话元数据"),

    /** 对话消息（append-only journal，唯一权威）。 keys: conversationId / messageId */
    CONV_MSG("convmsg", WriteSemantics.APPEND_ONLY, 2, 2, "对话消息"),

    /** 轮次上下文快照。 keys: conversationId / roundId */
    CONV_ROUND("convround", WriteSemantics.APPEND_ONLY, 2, 2, "轮次快照"),

    /** 对话附件（引用式，正文不内联）。 keys: conversationId / artifactId */
    CONV_ATT("convatt", WriteSemantics.APPEND_ONLY, 1, -1, "对话附件"),

    /** 会话注册表（唯一权威，废除本地副本与 VFS 镜像双写）。 keys: conversationId */
    REG("reg", WriteSemantics.CAS, 1, 1, "会话注册表"),

    /** A2A 委托与回执。 keys: correlationId(/reply/messageId) */
    A2A("a2a", WriteSemantics.APPEND_ONLY, 1, -1, "A2A 委托记录"),

    /** 系统类：审计、索引、属性、幂等台账。 keys: kind(/id) */
    SYS("sys", WriteSemantics.APPEND_ONLY, 1, -1, "系统/审计/索引"),

    /** 临时（显式 TTL）。 keys: scope(/id) */
    TMP("tmp", WriteSemantics.TTL, 1, -1, "临时"),

    /** 技能发现。 keys: 可变 */
    DISCOVERY("discovery", WriteSemantics.MERGE, 1, -1, "技能发现"),

    /** 工作流执行实例。 keys: 可变 */
    WORKFLOW_INST("wf-inst", WriteSemantics.APPEND_ONLY, 1, -1, "工作流执行实例"),

    // ===== T2-2 / B1（2026-09-12）：为覆盖流程 VFS 而扩展的段 =====
    // 原 17 段是为「上下文内核」设计的；以下 4 段用于覆盖流程 VFS 中无对应段的目录
    // （活动实例工作区 / 场景组生命周期 / 归档 / 共享区）。
    // 语义边界：内核不写入这些段；.nlp-cache 复用 TMP、process-inst/history 复用 INST_SNAP。

    /** 活动实例工作区（working/history/output）。 keys: processInstId / activityInstId [/ fileName] */
    ACT("act", WriteSemantics.MERGE, 2, -1, "活动实例工作区"),

    /** 场景组生命周期（definition/status/audit-log/snapshots）。 keys: processInstId / activityInstId / sceneGroupId */
    SG("sg", WriteSemantics.MERGE, 2, -1, "场景组生命周期"),

    /** 归档。 keys: processInstId [/ ...] */
    ARCH("arch", WriteSemantics.APPEND_ONLY, 1, -1, "归档"),

    /** 共享区域。 keys: scope [/ ...] */
    SHARED("shared", WriteSemantics.MERGE, 1, -1, "共享区域");

    private final String code;
    private final WriteSemantics writeSemantics;
    private final int minKeys;
    private final int maxKeys;
    private final String description;

    VfsSegment(String code, WriteSemantics writeSemantics, int minKeys, int maxKeys, String description) {
        this.code = code;
        this.writeSemantics = writeSemantics;
        this.minKeys = minKeys;
        this.maxKeys = maxKeys;
        this.description = description;
    }

    public String code() {
        return code;
    }

    public WriteSemantics writeSemantics() {
        return writeSemantics;
    }

    /** 最少键个数。 */
    public int minKeys() {
        return minKeys;
    }

    /** 最多键个数；{@code -1} 表示无上界。 */
    public int maxKeys() {
        return maxKeys;
    }

    public String description() {
        return description;
    }

    public static VfsSegment fromCode(String code) {
        if (code != null) {
            String normalized = code.trim().toLowerCase(Locale.ROOT);
            for (VfsSegment segment : values()) {
                if (segment.code.equals(normalized)) {
                    return segment;
                }
            }
        }
        throw new ContextContractException("segment.unknown", "未登记的地址段: " + code);
    }
}
