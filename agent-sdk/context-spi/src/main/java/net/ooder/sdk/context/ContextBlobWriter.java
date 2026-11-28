package net.ooder.sdk.context;

/**
 * 大内容落盘端口（L5 引用式语义的必备能力）。
 *
 * <p>L5 知识与产出物层禁止内联正文（不变式 I7，上限 {@link ContextInvariants#MAX_INLINE_CHARS}）。
 * 当上游给出的是内联大文本时，必须先用本端口把它落成实体，再以 {@link ContextRef}
 * 的形式进入上下文。</p>
 *
 * <p>实现须**内容寻址**（同一内容 → 同一 uri 与 hash），从而让重复写入天然幂等。</p>
 */
public interface ContextBlobWriter {

    /**
     * 落盘内容并返回引用。
     *
     * @param target  目标地址（实现可据此决定落点命名空间）
     * @param content 正文
     * @param mime    媒体类型（可为 null）
     */
    ContextRef write(ContextAddress target, String content, String mime);
}
