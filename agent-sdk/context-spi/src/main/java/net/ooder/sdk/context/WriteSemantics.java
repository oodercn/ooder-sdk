package net.ooder.sdk.context;

/**
 * 地址段的写入语义。
 *
 * <p>由 {@link VfsSegment} 声明，由 {@link ContextStorage} 实现方在落盘时强制执行，
 * 用于从根上杜绝「同一逻辑实体多份落点」与「历史被覆盖」。</p>
 */
public enum WriteSemantics {

    /** 只创建：已存在则拒绝写入（流程定义、活动定义）。 */
    CREATE_ONLY("create-only"),

    /** 乐观锁写入：调用方须给出 baseVersion，版本不匹配即冲突（实例元数据、会话元数据、注册表）。 */
    CAS("cas"),

    /** 只追加：已存在即拒绝（消息 journal、检查点、A2A 记录）。 */
    APPEND_ONLY("append-only"),

    /** 可合并写入：读-并-写，允许版本递增（分层上下文、知识、发现）。 */
    MERGE("merge"),

    /** 带 TTL 的临时写入。 */
    TTL("ttl"),

    /** 只读（迁移期别名等）。 */
    READ_ONLY("read-only");

    private final String code;

    WriteSemantics(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }
}
