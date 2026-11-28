package net.ooder.sc.spi.address;

/**
 * 地址变更监听器。
 *
 * <p><b>实现约定</b>：</p>
 * <ol>
 *   <li>回调在**IO 线程**执行 —— 只做"失效 + 记录"，禁止阻塞（重活交业务线程）；</li>
 *   <li>幂等：同一 {@code rev} 可能重复到达（重连追平），实现须自去重；</li>
 *   <li>不得抛异常穿透订阅通道（应内部 {@code catch} + WARN）。</li>
 * </ol>
 */
@FunctionalInterface
public interface AddressChangeListener {

    /**
     * @param event 变更事件（键集可能为空 ⇒ 按全量失效兜底）
     */
    void onAddressChanged(AddressChangeEvent event);
}
