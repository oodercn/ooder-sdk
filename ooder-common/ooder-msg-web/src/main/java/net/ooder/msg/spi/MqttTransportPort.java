package net.ooder.msg.spi;

import java.util.function.BiConsumer;

/**
 * ★ L1 传输层 SPI（2026-09-11 A2A 跨层重构）—— MQTT 传输端口。
 *
 * <p><b>为什么需要</b>：协议层（L2 `net.ooder.a2a.*`）此前**编译期硬依赖**
 * {@code net.ooder.msg.mqtt.event.MqttEventTransport} 这一实现类，导致
 * ① 传输实现与协议实现强耦合、② 传输类被跨 4 个模块以"反射 + 精确签名"方式调用，
 * 一旦签名漂移就**静默退出集群事件域**（脑裂且无 WARN）。</p>
 *
 * <p><b>契约</b>：实现方负责"连接/发布/订阅/断线重连"，**所有方法不得抛异常**——失败一律
 * 返回 {@code false} 或只记日志，由上层决定降级（Gossip / 本地事件）。这是本端口的核心语义，
 * 保证传输不可用时不会雪崩。</p>
 *
 * <p><b>实现方</b>：{@code net.ooder.msg.mqtt.event.MqttEventTransport}（ooder-msg-web）。
 * 反射调用方（ClusterEventBusImpl / VfsClusterEventBus / ActivityMsgListener）应逐步迁移到本端口。</p>
 */
public interface MqttTransportPort {

    /** 连接 broker；brokerUrl 为空或失败返回 false（不抛异常）。 */
    boolean connect(String brokerUrl, String clientId, String user, String pwd);

    /** 主动断开（含停止看门狗重连）。 */
    void disconnect();

    /** 是否已连接。 */
    boolean isConnected();

    /** 发布（QoS1，不等 PUBACK）。返回 true 仅表示已入发送队列。 */
    boolean publish(String topic, String payload);

    /** 发布并可选等待 broker 确认（{@code ackTimeoutMs > 0} 时同步等 PUBACK）。 */
    boolean publish(String topic, String payload, long ackTimeoutMs);

    /** 订阅 topic 过滤器；未连接时也会登记，连通后自动补订。 */
    boolean subscribe(String topicFilter);

    /** 注册消息处理器（topic, payload）。 */
    void addHandler(BiConsumer<String, String> handler);

    /** 注销消息处理器。 */
    void removeHandler(BiConsumer<String, String> handler);
}
