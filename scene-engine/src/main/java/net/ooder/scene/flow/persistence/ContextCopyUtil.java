package net.ooder.scene.flow.persistence;

import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 上下文容器深拷贝 —— 子流程/父子上下文隔离（B3）。
 *
 * <h3>问题</h3>
 * <p>子流程启动时以 {@code new HashMap<>(instance.getContext())} 构造子上下文：这是<b>浅拷贝</b>，
 * 嵌套的 {@code Map}/{@code List} 仍与父流程<b>共享同一实例</b>。子流程技能若对嵌套结构做就地
 * {@code put}/{@code add}（而非替换顶层键），父流程的原有嵌套结构会被静默污染；父→子回写
 * （ARCHIVED/COMPLETED 合并）同理会把子流程的可变容器直接挂到父上下文上。</p>
 *
 * <h3>策略（只复制容器，不复制对象）</h3>
 * <ul>
 *   <li><b>递归复制容器</b>：{@link Map} / {@link List} / {@link Set} / 数组 → 新实例，
 *       逐层到下，保证任意深度的就地修改都不外泄。</li>
 *   <li><b>其余对象保持引用</b>：运行时句柄（流程实例引用、VFS 文件夹、LLM 委托、不可变值等）
 *       不参与复制 —— 它们本就应当共享身份，序列化式拷贝会破坏语义（这也是本类不采用
 *       JSON 往返实现的原因：{@code _llmDelegate} 一类有损往返会改变类型与行为）。</li>
 *   <li><b>深度上限</b>（{@value #MAX_DEPTH} 层）：超深结构停止递归、保持引用，避免病态深链造成开销爆炸。</li>
 *   <li><b>环检测</b>：用身份表记录"已复制的容器"，遇到环时复用已复制实例，避免无限递归。</li>
 *   <li><b>Map 的键不复刻</b>：键按引用保留（键通常是字符串/枚举），避免复制后哈希语义漂移导致查不到。</li>
 * </ul>
 *
 * <p>本类为纯函数、无状态，可安全用于并发路径。</p>
 */
public final class ContextCopyUtil {

    private ContextCopyUtil() {
    }

    /** 递归深度上限：超过则不继续下探（保持引用）。 */
    public static final int MAX_DEPTH = 24;

    /**
     * 深拷贝一个上下文字典（键保留，值为容器的递归复制）。
     *
     * @param source 源上下文，可为 null
     * @return 与源结构等价但容器实例完全独立的新字典；source 为 null 时返回 null
     */
    public static Map<String, Object> deepCopy(Map<String, Object> source) {
        if (source == null) {
            return null;
        }
        if (source.isEmpty()) {
            return new LinkedHashMap<>();
        }
        IdentityHashMap<Object, Object> visited = new IdentityHashMap<>();
        // 顶层字典自身登记入 identity 表，使「值回指容器根」的自引用环也能被收敛
        Map<String, Object> copy = new LinkedHashMap<>(capacityFor(source.size()));
        visited.put(source, copy);
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            copy.put(entry.getKey(), copyValue(entry.getValue(), 1, visited));
        }
        return copy;
    }

    /**
     * 深拷贝单个值：容器递归复制，非容器保持引用。
     *
     * @param value 任意值，可为 null
     * @return 隔离后的值（非容器时与入参同一引用）
     */
    public static Object deepCopyValue(Object value) {
        if (value == null) {
            return null;
        }
        return copyValue(value, 0, new IdentityHashMap<Object, Object>());
    }

    // ===== 内部实现 =====

    private static Object copyValue(Object value, int depth, IdentityHashMap<Object, Object> visited) {
        if (value == null || depth >= MAX_DEPTH || !isContainer(value)) {
            return value;
        }
        Object already = visited.get(value);
        if (already != null) {
            return already;
        }

        if (value instanceof Map) {
            Map<?, ?> src = (Map<?, ?>) value;
            Map<Object, Object> dst = new LinkedHashMap<>(capacityFor(src.size()));
            visited.put(value, dst);
            for (Map.Entry<?, ?> entry : src.entrySet()) {
                // 键保持引用：避免复制后哈希/身份语义漂移导致按原键查不到
                dst.put(entry.getKey(), copyValue(entry.getValue(), depth + 1, visited));
            }
            return dst;
        }

        if (value instanceof Set) {
            Collection<?> src = (Collection<?>) value;
            Set<Object> dst = new LinkedHashSet<>(capacityFor(src.size()));
            visited.put(value, dst);
            for (Object item : src) {
                dst.add(copyValue(item, depth + 1, visited));
            }
            return dst;
        }

        if (value instanceof Collection) {
            Collection<?> src = (Collection<?>) value;
            List<Object> dst = new ArrayList<>(src.size());
            visited.put(value, dst);
            for (Object item : src) {
                dst.add(copyValue(item, depth + 1, visited));
            }
            return dst;
        }

        if (value instanceof Object[]) {
            Object[] src = (Object[]) value;
            Object[] dst = new Object[src.length];
            visited.put(value, dst);
            for (int i = 0; i < src.length; i++) {
                dst[i] = copyValue(src[i], depth + 1, visited);
            }
            return dst;
        }

        // 基本类型数组（int[]/long[] 等）与其余对象：保持引用
        return value;
    }

    private static boolean isContainer(Object value) {
        return value instanceof Map
            || value instanceof Collection
            || value instanceof Object[];
    }

    private static int capacityFor(int size) {
        // 预留 1/4 余量，避免大字典多次扩容
        return size + (size >> 2) + 1;
    }
}
