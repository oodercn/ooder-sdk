package net.ooder.sdk.context;

import java.util.Objects;

/**
 * 引用式上下文（L5 知识与产出物的唯一传递形态）。
 *
 * <p>大对象一律传引用而不内联正文，从根上解决「整段字符串透传 + 截断丢弃」问题。
 * {@code hash} 是内容指纹，既是去重键也是完整性校验值。</p>
 */
public final class ContextRef {

    private final String uri;
    private final String hash;
    private final long size;
    private final String mime;

    public ContextRef(String uri, String hash, long size, String mime) {
        if (uri == null || uri.trim().isEmpty()) {
            throw new ContextContractException("ref.uri_blank", "引用缺少 uri");
        }
        if (hash == null || hash.trim().isEmpty()) {
            throw new ContextContractException("ref.hash_blank", "引用缺少内容指纹 hash: " + uri);
        }
        this.uri = uri.trim();
        this.hash = hash.trim();
        this.size = size;
        this.mime = mime;
    }

    public static ContextRef of(String uri, String hash) {
        return new ContextRef(uri, hash, -1L, null);
    }

    public String uri() {
        return uri;
    }

    public String hash() {
        return hash;
    }

    public long size() {
        return size;
    }

    public String mime() {
        return mime;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ContextRef)) {
            return false;
        }
        ContextRef other = (ContextRef) o;
        return uri.equals(other.uri) && hash.equals(other.hash);
    }

    @Override
    public int hashCode() {
        return Objects.hash(uri, hash);
    }

    @Override
    public String toString() {
        return "ContextRef{" + uri + "#" + hash + '}';
    }
}
