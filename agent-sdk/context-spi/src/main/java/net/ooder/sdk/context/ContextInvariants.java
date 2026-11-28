package net.ooder.sdk.context;

import java.util.Map;

/**
 * 上下文不变式（I1–I8）的校验器。
 *
 * <p>校验在合并**之后**、落盘**之前**执行；任一违规即 fail-closed（不写入任何内容），
 * 由 {@link DefaultContextStore} 转为 {@link ApplyStatus#REJECTED}。</p>
 *
 * <table>
 *   <caption>不变式</caption>
 *   <tr><th>#</th><th>含义</th><th>本类是否可校验</th></tr>
 *   <tr><td>I1</td><td>可回答「属哪层/谁写/何时写」</td><td>是（owner/at/reason/layer 非空）</td></tr>
 *   <tr><td>I2</td><td>任一写入声明算子；无算子即拒</td><td>是（层↔算子矩阵）</td></tr>
 *   <tr><td>I3</td><td>非 null 值不被 null 覆盖（REPLACE/DROP 除外）</td><td>是</td></tr>
 *   <tr><td>I4</td><td>同 deltaId 重复提交无二次副作用</td><td>否（由 {@link DefaultContextStore} 幂等台账保证）</td></tr>
 *   <tr><td>I5</td><td>跨轴传递必带 correlationId</td><td>是</td></tr>
 *   <tr><td>I6</td><td>L4 只追加，历史不可改写</td><td>是（层↔算子矩阵 + APPEND 冲突拒绝）</td></tr>
 *   <tr><td>I7</td><td>L5 只传引用，正文不内联</td><td>是（内联正文长度上限）</td></tr>
 *   <tr><td>I8</td><td>层归属与地址一致；段必须可写</td><td>是</td></tr>
 * </table>
 */
public final class ContextInvariants {

    /** L5 允许内联的最大字符数；超过必须改为引用。 */
    public static final int MAX_INLINE_CHARS = 2048;

    private ContextInvariants() {
    }

    /** 全量校验；违规抛出 {@link ContextContractException}（code 即不变式编号）。 */
    public static void check(ContextDelta delta, ContextView cur, ContextView next) {
        checkI1(delta);
        checkI2(delta);
        checkI3(delta, cur, next);
        checkI5(delta);
        checkI7(delta, next);
        checkI8(delta);
    }

    private static void checkI1(ContextDelta delta) {
        if (isBlank(delta.owner()) || isBlank(delta.reason()) || delta.at() <= 0L || delta.layer() == null) {
            throw new ContextContractException("I1",
                    "上下文写入必须可回答「属哪层/谁写/何时写」: " + delta.describe());
        }
    }

    private static void checkI2(ContextDelta delta) {
        if (delta.op() == null || !delta.layer().allows(delta.op())) {
            throw new ContextContractException("I2",
                    "算子 " + delta.op() + " 不允许用于层 " + delta.layer()
                            + "（允许: " + delta.layer().allowedOps() + "）");
        }
    }

    private static void checkI3(ContextDelta delta, ContextView cur, ContextView next) {
        if (!cur.exists() || delta.op() == MergeOp.REPLACE || delta.op() == MergeOp.DROP) {
            return;
        }
        for (Map.Entry<String, Object> e : cur.values().entrySet()) {
            Object previous = e.getValue();
            if (previous == null) {
                continue;
            }
            Object updated = next.get(e.getKey());
            if (updated == null || !MergeFunctions.deepEquals(previous, updated)) {
                throw new ContextContractException("I3",
                        "非 null 值被覆盖：键 " + e.getKey() + "（算子 " + delta.op() + "）");
            }
        }
    }

    private static void checkI5(ContextDelta delta) {
        if (delta.scope() == null || isBlank(delta.scope().correlationId())) {
            throw new ContextContractException("I5", "跨轴写入缺少 correlationId");
        }
    }

    private static void checkI7(ContextDelta delta, ContextView next) {
        if (delta.layer() != ContextLayer.KNOWLEDGE) {
            return;
        }
        for (Map.Entry<String, Object> e : next.values().entrySet()) {
            Object value = e.getValue();
            if (value instanceof CharSequence && ((CharSequence) value).length() > MAX_INLINE_CHARS) {
                throw new ContextContractException("I7",
                        "L5 层禁止内联正文（键 " + e.getKey() + " 长度 " + ((CharSequence) value).length()
                                + " > " + MAX_INLINE_CHARS + "），请改用 ContextRef");
            }
        }
    }

    private static void checkI8(ContextDelta delta) {
        VfsSegment segment = delta.address().segment();
        if (segment.writeSemantics() == WriteSemantics.READ_ONLY) {
            throw new ContextContractException("I8", "段 " + segment.code() + " 只读，不可写入");
        }
        if (segment == VfsSegment.INST_CTX) {
            String addressLayer = delta.address().keys().get(2);
            if (!delta.layer().key().equals(addressLayer)) {
                throw new ContextContractException("I8",
                        "层归属与地址不一致：delta.layer=" + delta.layer().key()
                                + " 而地址层=" + addressLayer);
            }
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
