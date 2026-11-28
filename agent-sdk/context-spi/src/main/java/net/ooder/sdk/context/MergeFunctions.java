package net.ooder.sdk.context;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 六算子的**纯函数**实现（无状态、无 IO、可单测穷举）。
 *
 * <p>这是「统一迭代算法」的合并核心：{@code next = merge(cur, op, payload, refs)}。
 * 所有语义判定集中于此，任何宿主（engine / pro / aiserver）都不得自行实现合并逻辑。</p>
 */
public final class MergeFunctions {

    private MergeFunctions() {
    }

    /** 对视图执行一次增量合并，产出新视图（不落盘）。 */
    public static ContextView apply(ContextView cur, ContextDelta delta) {
        Map<String, Object> values = mergeValues(cur.values(), delta.op(), delta.payload());
        List<ContextRef> refs = mergeRefs(cur.refs(), delta.op(), delta.refs());
        String fingerprint = fingerprint(values, refs);
        boolean unchanged = cur.exists() && fingerprint.equals(cur.fingerprint());
        long version = unchanged ? cur.version() : cur.version() + 1L;
        return new ContextView(delta.address(), delta.layer(), values, refs, version, fingerprint, true);
    }

    /** 值合并。 */
    public static Map<String, Object> mergeValues(Map<String, Object> current,
                                                  MergeOp op,
                                                  Map<String, Object> payload) {
        Map<String, Object> cur = current == null ? Collections.<String, Object>emptyMap() : current;
        Map<String, Object> in = payload == null ? Collections.<String, Object>emptyMap() : payload;
        Map<String, Object> out = new LinkedHashMap<>(cur);
        switch (op) {
            case REPLACE:
                // 唯一允许写入 null 的算子（「非空不覆盖」原则的显式例外）
                out.clear();
                out.putAll(in);
                break;
            case MERGE_FILL_NULL:
                for (Map.Entry<String, Object> e : in.entrySet()) {
                    if (e.getValue() == null) {
                        continue;
                    }
                    if (out.get(e.getKey()) == null) {
                        out.put(e.getKey(), e.getValue());
                    }
                }
                break;
            case PATCH:
                for (Map.Entry<String, Object> e : in.entrySet()) {
                    if (e.getValue() != null) {
                        out.put(e.getKey(), e.getValue());
                    }
                }
                break;
            case APPEND:
                for (Map.Entry<String, Object> e : in.entrySet()) {
                    String key = e.getKey();
                    if (!out.containsKey(key)) {
                        out.put(key, e.getValue());
                        continue;
                    }
                    if (!deepEquals(out.get(key), e.getValue())) {
                        throw new ContextContractException("I6",
                                "APPEND 冲突：键 " + key + " 已存在且值不同，append-only 层不可改写历史");
                    }
                }
                break;
            case UNION_BY_REF:
                for (Map.Entry<String, Object> e : in.entrySet()) {
                    if (e.getValue() == null) {
                        continue;
                    }
                    if (out.get(e.getKey()) == null) {
                        out.put(e.getKey(), e.getValue());
                    }
                }
                break;
            case DROP:
                for (String key : in.keySet()) {
                    out.remove(key);
                }
                break;
            default:
                throw new ContextContractException("op.unknown", "未实现的算子: " + op);
        }
        return out;
    }

    /** 引用合并。 */
    public static List<ContextRef> mergeRefs(List<ContextRef> current,
                                             MergeOp op,
                                             List<ContextRef> incoming) {
        List<ContextRef> cur = current == null ? Collections.<ContextRef>emptyList() : current;
        List<ContextRef> in = incoming == null ? Collections.<ContextRef>emptyList() : incoming;
        List<ContextRef> out = new ArrayList<>();
        switch (op) {
            case REPLACE:
                addByHash(out, in);
                break;
            case APPEND:
                addByHash(out, cur);
                for (ContextRef ref : in) {
                    ContextRef existing = findByUri(out, ref.uri());
                    if (existing == null) {
                        out.add(ref);
                    } else if (!existing.hash().equals(ref.hash())) {
                        throw new ContextContractException("I6",
                                "APPEND 引用冲突：" + ref.uri() + " 已存在且指纹不同");
                    }
                }
                break;
            case DROP:
                Set<String> hashes = new HashSet<>();
                Set<String> uris = new HashSet<>();
                for (ContextRef ref : in) {
                    hashes.add(ref.hash());
                    uris.add(ref.uri());
                }
                for (ContextRef ref : cur) {
                    if (!hashes.contains(ref.hash()) && !uris.contains(ref.uri())) {
                        out.add(ref);
                    }
                }
                break;
            default:
                addByHash(out, cur);
                addByHash(out, in);
                break;
        }
        return out;
    }

    private static void addByHash(List<ContextRef> target, Collection<ContextRef> source) {
        Set<String> seen = new LinkedHashSet<>();
        for (ContextRef ref : target) {
            seen.add(ref.hash());
        }
        for (ContextRef ref : source) {
            if (seen.add(ref.hash())) {
                target.add(ref);
            }
        }
    }

    private static ContextRef findByUri(List<ContextRef> refs, String uri) {
        for (ContextRef ref : refs) {
            if (ref.uri().equals(uri)) {
                return ref;
            }
        }
        return null;
    }

    /** 内容指纹（键有序 + 引用有序），用于「内容未变免写」与幂等判定。 */
    public static String fingerprint(Map<String, Object> values, List<ContextRef> refs) {
        StringBuilder sb = new StringBuilder(128);
        Map<String, Object> sorted = new TreeMap<>(values == null ? Collections.<String, Object>emptyMap() : values);
        for (Map.Entry<String, Object> e : sorted.entrySet()) {
            sb.append(e.getKey()).append('=').append(canonicalize(e.getValue())).append(';');
        }
        sb.append("|refs:");
        List<String> refKeys = new ArrayList<>();
        if (refs != null) {
            for (ContextRef ref : refs) {
                refKeys.add(ref.uri() + "#" + ref.hash());
            }
        }
        Collections.sort(refKeys);
        for (String key : refKeys) {
            sb.append(key).append(';');
        }
        return sha256Hex(sb.toString());
    }

    /** 确定性序列化（Map 按键排序、集合按原序）。 */
    static String canonicalize(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) value;
            TreeMap<String, Object> sorted = new TreeMap<>();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                sorted.put(String.valueOf(e.getKey()), e.getValue());
            }
            StringBuilder sb = new StringBuilder("{");
            for (Map.Entry<String, Object> e : sorted.entrySet()) {
                sb.append(e.getKey()).append(':').append(canonicalize(e.getValue())).append(',');
            }
            return sb.append('}').toString();
        }
        if (value instanceof Collection) {
            StringBuilder sb = new StringBuilder("[");
            for (Object item : (Collection<?>) value) {
                sb.append(canonicalize(item)).append(',');
            }
            return sb.append(']').toString();
        }
        if (value instanceof Object[]) {
            StringBuilder sb = new StringBuilder("[");
            for (Object item : (Object[]) value) {
                sb.append(canonicalize(item)).append(',');
            }
            return sb.append(']').toString();
        }
        if (value instanceof Number) {
            // 数值按「值」比较：序列化往返可能把 Double 变成 BigDecimal，
            // 不能因此让内容指纹或语义比较误判为"内容变了"。
            return "num:" + normalizeNumber((Number) value);
        }
        return value.getClass().getSimpleName() + ':' + value;
    }

    /** 数值归一（去除表示差异：Double/BigDecimal/整型 → 数值等价字符串）。 */
    static String normalizeNumber(Number value) {
        try {
            return new java.math.BigDecimal(value.toString()).stripTrailingZeros().toPlainString();
        } catch (NumberFormatException e) {
            return value.toString();
        }
    }

    /** 递归相等（Map / Collection 按内容比较；数值按「值」比较，忽略 Double/BigDecimal 表示差异）。 */
    public static boolean deepEquals(Object a, Object b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        if (a instanceof Number && b instanceof Number) {
            return normalizeNumber((Number) a).equals(normalizeNumber((Number) b));
        }
        if (a instanceof Map && b instanceof Map) {
            Map<?, ?> ma = (Map<?, ?>) a;
            Map<?, ?> mb = (Map<?, ?>) b;
            if (ma.size() != mb.size()) {
                return false;
            }
            for (Map.Entry<?, ?> e : ma.entrySet()) {
                if (!mb.containsKey(e.getKey()) || !deepEquals(e.getValue(), mb.get(e.getKey()))) {
                    return false;
                }
            }
            return true;
        }
        if (a instanceof Collection && b instanceof Collection) {
            Collection<?> ca = (Collection<?>) a;
            Collection<?> cb = (Collection<?>) b;
            if (ca.size() != cb.size()) {
                return false;
            }
            java.util.Iterator<?> ia = ca.iterator();
            java.util.Iterator<?> ib = cb.iterator();
            while (ia.hasNext() && ib.hasNext()) {
                if (!deepEquals(ia.next(), ib.next())) {
                    return false;
                }
            }
            return true;
        }
        return a.equals(b);
    }

    public static String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new ContextContractException("hash.unavailable", "SHA-256 不可用", e);
        }
    }
}
