package net.ooder.sc.spi.address;

import java.util.Collections;
import java.util.List;

/**
 * 地址变更事件（通知面）。
 *
 * <p><b>设计要点</b>：只携带**变更的地址键**（{@code nodeId|accountId|capability}），
 * **不携带**解析结果 —— 消费端据此**精准失效**本地缓存，需要时再按需回源。
 * 这避免"通知即全量下发"造成的带宽与内存抖动。</p>
 *
 * <p>一致性：{@link #getRev()} 单调递增（中心侧所有地址写点同事务 {@code REV++}）；
 * 消费端以 {@code rev} 为游标，丢消息/乱序/断连后经
 * {@code GET /api/sc/app/address/changes?since=<rev>} 幂等追平。</p>
 */
public final class AddressChangeEvent {

    /** 事件来源（四级通知通道）。 */
    public enum Source {
        /** B1：SSE 推送 {@code GET /api/sc/app/address/stream} */
        STREAM,
        /** B2：游标拉取 {@code GET /api/sc/app/address/changes?since=} */
        CHANGES,
        /** B3：心跳捎带 {@code PUT /api/sc/node/{id}/heartbeat} 响应中的 {@code addressRev} */
        HEARTBEAT,
        /** B4：本地 TTL 到期触发（兜底，非中心推送） */
        TTL
    }

    private final long rev;
    private final List<String> changedKeys;
    private final Source source;
    private final long at;

    public AddressChangeEvent(long rev, List<String> changedKeys, Source source) {
        this.rev = rev;
        this.changedKeys = changedKeys == null
                ? Collections.<String>emptyList()
                : Collections.unmodifiableList(changedKeys);
        this.source = source == null ? Source.TTL : source;
        this.at = System.currentTimeMillis();
    }

    public long getRev() {
        return rev;
    }

    /** 变更的地址键集合（可能为空 ⇒ 视为"版本推进但无键明细"，按全量失效兜底）。 */
    public List<String> getChangedKeys() {
        return changedKeys;
    }

    public Source getSource() {
        return source;
    }

    public long getAt() {
        return at;
    }

    /** 是否含键明细；为空时消费端应回落到"全量失效"。 */
    public boolean hasKeys() {
        return !changedKeys.isEmpty();
    }

    @Override
    public String toString() {
        return "AddressChangeEvent{rev=" + rev + ", keys=" + changedKeys.size()
                + ", source=" + source + '}';
    }
}
