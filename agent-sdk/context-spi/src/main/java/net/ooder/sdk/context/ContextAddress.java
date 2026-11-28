package net.ooder.sdk.context;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * 上下文逻辑地址（全局扁平、唯一）。
 *
 * <p>语法：{@code ctx://{segment}/{key1}[/{key2}...][/{name}]}</p>
 *
 * <p>唯一性由三条机制保证：</p>
 * <ol>
 *   <li><b>段封闭</b>：段只能来自 {@link VfsSegment}，枚举之外无法构造地址；</li>
 *   <li><b>键归一</b>：每个键经 {@link #normalizeToken(String, String)} 归一（trim → 去首尾斜杠 →
 *       拒绝 {@code .}/{@code ..}/嵌套斜杠 → 小写 → 非 ASCII 百分号编码），归一后唯一；</li>
 *   <li><b>映射单点</b>：物理路径只由 {@link #toPath(String)} 产出，全仓不得另拼路径。</li>
 * </ol>
 */
public final class ContextAddress {

    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    /** ASCII 安全字符（小写字母与数字之外的额外放行字符）。 */
    private static final String SAFE_EXTRA = "-_.:@=";

    private final VfsSegment segment;
    private final List<String> keys;
    private final String name;

    private ContextAddress(VfsSegment segment, List<String> keys, String name) {
        this.segment = segment;
        this.keys = Collections.unmodifiableList(keys);
        this.name = name;
    }

    public static ContextAddress of(VfsSegment segment, String... keys) {
        return of(segment, keys == null ? Collections.<String>emptyList() : Arrays.asList(keys), null);
    }

    public static ContextAddress of(VfsSegment segment, List<String> keys, String name) {
        Objects.requireNonNull(segment, "segment 不可为空");
        List<String> source = keys == null ? Collections.<String>emptyList() : keys;
        List<String> normalized = new ArrayList<>(source.size());
        for (String key : source) {
            normalized.add(normalizeToken(key, "key"));
        }
        if (normalized.isEmpty()) {
            throw new ContextContractException("address.keys_empty", "地址至少需要一个键: " + segment.code());
        }
        int minKeys = segment.minKeys();
        int maxKeys = segment.maxKeys();
        if (normalized.size() < minKeys || (maxKeys >= 0 && normalized.size() > maxKeys)) {
            throw new ContextContractException("address.key_count",
                    "段 " + segment.code() + " 需要 " + describeArity(minKeys, maxKeys)
                            + " 个键，实际 " + normalized.size());
        }
        String normalizedName = name == null ? null : normalizeToken(name, "name");
        return new ContextAddress(segment, normalized, normalizedName);
    }

    private static String describeArity(int minKeys, int maxKeys) {
        if (maxKeys < 0) {
            return "≥" + minKeys;
        }
        return minKeys == maxKeys ? String.valueOf(minKeys) : minKeys + "~" + maxKeys;
    }

    public VfsSegment segment() {
        return segment;
    }

    public List<String> keys() {
        return keys;
    }

    public String name() {
        return name;
    }

    public ContextAddress withName(String name) {
        return of(segment, keys, name);
    }

    /**
     * 追加一个键（用于**源分区 / 追加序号 / 内容寻址条目**三种合法扩展）。
     *
     * <p>键经同一套归一化规则处理，因此调用方无需关心大小写与转义。段上界由
     * {@link VfsSegment#maxKeys()} 约束，超出即抛 {@code address.key_count}。</p>
     */
    public ContextAddress appendKey(String extraKey) {
        List<String> extended = new ArrayList<>(keys);
        extended.add(normalizeToken(extraKey, "key"));
        return of(segment, extended, name);
    }

    /** 相对路径（不含根），形如 {@code convmsg/conv_x/msg_1.json}。 */
    public String toRelativePath() {
        StringBuilder sb = new StringBuilder(segment.code());
        for (String key : keys) {
            sb.append('/').append(key);
        }
        if (name != null) {
            sb.append('/').append(name);
        }
        return sb.toString();
    }

    /** 逻辑地址（可读形式），形如 {@code ctx://convmsg/conv_x/msg_1.json}。 */
    public String toUri() {
        return "ctx://" + toRelativePath();
    }

    /**
     * 逻辑地址 → 物理路径（**唯一映射**）。
     *
     * <p>所有 {@link ContextStorage} 实现必须经此方法解析路径，禁止自行拼接。</p>
     */
    public String toPath(String root) {
        StringBuilder sb = new StringBuilder();
        if (root != null) {
            String base = root.trim().replace('\\', '/');
            while (base.endsWith("/")) {
                base = base.substring(0, base.length() - 1);
            }
            if (!base.isEmpty()) {
                sb.append(base).append('/');
            }
        }
        sb.append(toRelativePath());
        return sb.toString();
    }

    /**
     * 键/名归一化。归一后满足：无首尾斜杠、无嵌套斜杠、无 {@code .}/{@code ..}、全小写、ASCII 安全。
     */
    public static String normalizeToken(String raw, String role) {
        if (raw == null) {
            throw new ContextContractException("address." + role + "_null", role + " 不可为空");
        }
        String value = raw.trim().replace('\\', '/');
        while (value.startsWith("/")) {
            value = value.substring(1);
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        if (value.isEmpty()) {
            throw new ContextContractException("address." + role + "_blank", role + " 归一后为空: " + raw);
        }
        if (".".equals(value) || "..".equals(value) || value.contains("..")) {
            throw new ContextContractException("address." + role + "_traversal",
                    role + " 含路径穿越片段: " + raw);
        }
        if (value.indexOf('/') >= 0) {
            throw new ContextContractException("address." + role + "_nested",
                    role + " 不允许嵌套路径（全局扁平寻址）: " + raw);
        }
        return percentEncode(value.toLowerCase(Locale.ROOT));
    }

    private static String percentEncode(String value) {
        StringBuilder sb = new StringBuilder(value.length() + 8);
        int i = 0;
        while (i < value.length()) {
            int codePoint = value.codePointAt(i);
            int charCount = Character.charCount(codePoint);
            if (charCount == 1 && isSafe((char) codePoint)) {
                sb.append((char) codePoint);
            } else {
                byte[] bytes = new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8);
                for (byte b : bytes) {
                    sb.append('%').append(HEX[(b >> 4) & 0xF]).append(HEX[b & 0xF]);
                }
            }
            i += charCount;
        }
        return sb.toString();
    }

    private static boolean isSafe(char c) {
        return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || SAFE_EXTRA.indexOf(c) >= 0;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ContextAddress)) {
            return false;
        }
        ContextAddress other = (ContextAddress) o;
        return segment == other.segment
                && keys.equals(other.keys)
                && Objects.equals(name, other.name);
    }

    @Override
    public int hashCode() {
        return Objects.hash(segment, keys, name);
    }

    @Override
    public String toString() {
        return toUri();
    }
}
