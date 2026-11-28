package net.ooder.sdk.context;

/**
 * 上下文迭代审计出口（**全仓唯一定义**）。
 *
 * <p>T1-3 接口下沉 + 概念收敛：此前「审计出口」有两处互不相认的定义 ——
 * context-spi 内嵌于 {@link DefaultContextStore} 的 {@code ContextAuditSink}（无实现、无消费者），
 * 与 scene-engine 的 {@code net.ooder.scene.core.context.metrics.ContextAuditLog}（有实现、有消费者）。
 * 本批把前者提升为顶层契约，并让 **{@code ContextAuditLog} 实现它**，从而：</p>
 * <ol>
 *   <li>「审计出口」概念收敛为**一个**（G2）；</li>
 *   <li>原内嵌接口由「零实现」变为「有真实实现」；{@code ContextAuditLog} 也获得内核写入这一新生产者
 *       —— 两侧都从半环变为闭环（G7）；</li>
 *   <li><b>结构化审计条目即 {@link ContextDelta}</b>：它已携带 {@code at/owner/reason/scope/address/layer/op/deltaId}，
 *       故不再另造 AuditEntry 类型（避免又一份重复定义）。</li>
 * </ol>
 *
 * <p>实现方须自行决定落盘/上报方式（scene-engine 侧落 JSONL）；契约层不做 IO。</p>
 */
public interface ContextAuditSink {

    /**
     * 每次上下文增量**成功应用**后回调。
     *
     * @param delta 已应用的增量（即结构化审计条目）
     * @param next  应用后的视图（可读取 version / fingerprint）
     */
    void onApplied(ContextDelta delta, ContextView next);
}
