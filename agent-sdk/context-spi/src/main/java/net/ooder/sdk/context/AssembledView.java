package net.ooder.sdk.context;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 多源合成结果（{@link ContextLayerAssembler} 的输出）。
 *
 * <p>除了合成后的值与引用，还显式给出**每个键的来源**与**冲突清单** ——
 * 多源合并最容易出的问题是"谁覆盖了谁说不清"，这里把它变成可解释的数据。</p>
 */
public final class AssembledView {

    private final ContextLayer layer;
    private final Map<String, Object> values;
    private final List<ContextRef> refs;
    private final Map<String, String> ownerByKey;
    private final Map<String, List<String>> conflicts;
    private final List<String> sources;
    private final List<String> presentSources;

    AssembledView(ContextLayer layer,
                  Map<String, Object> values,
                  List<ContextRef> refs,
                  Map<String, String> ownerByKey,
                  Map<String, List<String>> conflicts,
                  List<String> sources,
                  List<String> presentSources) {
        this.layer = layer;
        this.values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
        this.refs = Collections.unmodifiableList(new java.util.ArrayList<>(refs));
        this.ownerByKey = Collections.unmodifiableMap(new LinkedHashMap<>(ownerByKey));
        Map<String, List<String>> conflictCopy = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : conflicts.entrySet()) {
            conflictCopy.put(entry.getKey(), Collections.unmodifiableList(new java.util.ArrayList<>(entry.getValue())));
        }
        this.conflicts = Collections.unmodifiableMap(conflictCopy);
        this.sources = Collections.unmodifiableList(new java.util.ArrayList<>(sources));
        this.presentSources = Collections.unmodifiableList(new java.util.ArrayList<>(presentSources));
    }

    public ContextLayer layer() {
        return layer;
    }

    public Map<String, Object> values() {
        return values;
    }

    public List<ContextRef> refs() {
        return refs;
    }

    public Object get(String key) {
        return values.get(key);
    }

    /** 键 → 胜出来源名。 */
    public Map<String, String> ownerByKey() {
        return ownerByKey;
    }

    /** 键 → 与之冲突（值不同）的低优先级来源名列表。 */
    public Map<String, List<String>> conflicts() {
        return conflicts;
    }

    public boolean hasConflicts() {
        return !conflicts.isEmpty();
    }

    /** 参与合成的源（按优先级顺序，优先者在前）。 */
    public List<String> sources() {
        return sources;
    }

    /** 实际存在的源（用于判断"某源尚未写入"）。 */
    public List<String> presentSources() {
        return presentSources;
    }

    @Override
    public String toString() {
        return "AssembledView{layer=" + layer + ", sources=" + presentSources + '/' + sources.size()
                + ", keys=" + values.keySet() + ", conflicts=" + conflicts.keySet() + '}';
    }
}
