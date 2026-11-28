package net.ooder.sdk.context;

import java.util.List;

/**
 * 上下文存储门面（**全仓唯一写入口**）。
 *
 * <p>所有上下文读写都必须经此接口；禁止任何形式的 {@code getContext().put(...)} 裸写
 * （由门禁 G2 静态校验）。</p>
 */
public interface ContextStore {

    /**
     * 读取视图。
     *
     * @return 地址不存在时返回 {@link ContextView#empty(ContextAddress)}
     */
    ContextView read(ContextAddress address);

    /** 应用一次增量（唯一写路径，九步算法见 {@link DefaultContextStore}）。 */
    ApplyResult apply(ContextDelta delta);

    /** 批量应用，单个失败不中断其余（返回顺序与入参一致）。 */
    List<ApplyResult> applyAll(List<ContextDelta> deltas);

    /** 应用一个信封（跨轴一次传递的全部增量）。 */
    ApplyResult apply(ContextEnvelope envelope);

    boolean exists(ContextAddress address);

    /**
     * 列举目录下的直接子项名（追加型层的时间线读取依赖它）。
     *
     * @param folder 目录地址（无 name 的地址）；不存在时返回空列表
     */
    List<String> children(ContextAddress folder);

    /** 幂等台账查询。 */
    boolean seen(String deltaId);
}
