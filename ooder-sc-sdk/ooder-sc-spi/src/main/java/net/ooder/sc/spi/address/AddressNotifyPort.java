package net.ooder.sc.spi.address;

/**
 * ★ 地址通知端口（**订阅面**，契约层）。
 *
 * <p>四级通知通道（递降，实现方内部完成，调用方无感）：</p>
 * <pre>
 *   B1 推（SSE）   GET /api/sc/app/address/stream              &lt;1s    直连/内网
 *   B2 拉（游标）   GET /api/sc/app/address/changes?since=rev   ~5s    SSE 被代理阻断
 *   B3 捎带       PUT /api/sc/node/{id}/heartbeat → addressRev  ~10s   NAT/仅握手通
 *   B4 兜底       本地 TTL 到期懒加载                            ≤30s   全通道失败（不阻断）
 * </pre>
 *
 * <p>版本源：中心 {@code SC_ADDRESS_REV} 单调递增；所有地址写点同事务 {@code REV++} ⇒ 写库即广播。</p>
 */
public interface AddressNotifyPort {

    /** 当前已知的中心地址版本（来自 bootstrap / 心跳 / 事件；未知返回 0）。 */
    long currentRev();

    /**
     * 订阅变更。
     *
     * @param sinceRev 起始游标（一般取 {@code bootstrap.addressRev}）
     * @param listener 变更回调（约定见 {@link AddressChangeListener}）
     */
    void subscribe(long sinceRev, AddressChangeListener listener);

    /** 取消订阅（幂等）。 */
    void unsubscribe();

    /** 是否处于"真推送"（B1/B2/B3）模式；{@code false} ⇒ 当前为 TTL 兜底（B4）。 */
    boolean isPushEnabled();

    /** 实际生效的通道名（诊断用，如 {@code [sse,changes,heartbeat]}）。 */
    String activeChannels();
}
