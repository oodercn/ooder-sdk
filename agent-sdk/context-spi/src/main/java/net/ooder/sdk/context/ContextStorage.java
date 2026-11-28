package net.ooder.sdk.context;

import java.util.List;

/**
 * 上下文存储后端端口（由宿主实现：VFS / 内存 / 测试替身）。
 *
 * <p>实现方**只负责字节存取与段级写语义的原子执行**，不得实现任何合并逻辑
 * ——合并归 {@link MergeFunctions}，流程归 {@link DefaultContextStore}。</p>
 *
 * <p>实现方必须经 {@link PathBasedContextStorage} 统一解析路径，不得自行拼接。</p>
 */
public interface ContextStorage {

    /**
     * 载入视图。
     *
     * @return 地址不存在时返回 {@code null}
     */
    ContextView load(ContextAddress address);

    /**
     * 落盘视图，并按 {@code semantics} 强制段级写语义。
     *
     * @throws ContextContractException 违反段级写语义（如 CREATE_ONLY 已存在、APPEND_ONLY 重复）
     */
    void save(ContextAddress address, ContextView view, WriteSemantics semantics);

    boolean exists(ContextAddress address);

    /**
     * 列举目录下的直接子项名（不含路径分隔）。
     *
     * <p>追加型层（如 L4 记忆时间线）必须靠它发现既有条目，因此是存储的必备能力，
     * 而非可选优化。不存在的目录返回空列表，不抛异常。</p>
     *
     * @param folder 目录地址（无 name 的地址）
     */
    List<String> children(ContextAddress folder);

    /** 幂等台账：该 deltaId 是否已处理过。 */
    boolean seen(String deltaId);

    /** 登记已处理的 deltaId。 */
    void markSeen(String deltaId);
}
