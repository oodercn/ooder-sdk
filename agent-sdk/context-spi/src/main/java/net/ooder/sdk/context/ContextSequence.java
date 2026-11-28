package net.ooder.sdk.context;

/**
 * 追加序号分配器（L4 追加语义的基础原语）。
 *
 * <p>追加型层的写入必须落在**新地址**上（永不改写既有条目），因此需要一个在目标目录内
 * 单调递增的序号。实现须基于目标目录的既有条目推导（见 {@link ContextTimeline}），
 * 不得使用进程内计数器（重启后重复会导致条目被覆盖或被 APPEND 语义拒绝）。</p>
 */
public interface ContextSequence {

    /**
     * 分配下一个可用序号（从 1 开始）。
     *
     * @param folder 目标目录地址
     */
    long next(ContextAddress folder);
}
