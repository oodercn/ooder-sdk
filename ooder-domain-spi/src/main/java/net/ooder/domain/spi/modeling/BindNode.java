package net.ooder.domain.spi.modeling;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * ★ 2026-11-16（formAgent × DSM 重构 M6）：**流程绑定节点**。
 *
 * <p>一个流程活动上，表单各字段的访问模式。口径与平台 BPM 完全一致
 * （{@code config.fieldPerm} / {@code WORKFLOW.fieldPerm}）：</p>
 * <ul>
 *   <li>{@code rw} —— 可读可写；</li>
 *   <li>{@code r} —— 只读；</li>
 *   <li>{@code hidden} —— 不可见。</li>
 * </ul>
 *
 * <p>零依赖（仅 JDK），由 {@code ooder-domain-spi} 承载。</p>
 */
public class BindNode {

    public static final String MODE_RW = "rw";
    public static final String MODE_R = "r";
    public static final String MODE_HIDDEN = "hidden";

    /** 活动 ID（如 {@code apply}）。 */
    private String nodeKey;
    private String nodeName;
    /** START / HUMAN / END 等。 */
    private String nodeType;
    /** 该节点引用的表单（{@code view.Leave}）。 */
    private String formRef;
    /** 字段 → 访问模式（rw/r/hidden）。 */
    private Map<String, String> fieldPerm = new LinkedHashMap<>();

    /** 模式归一：非法值一律按 {@link #MODE_HIDDEN}（宁可不可见，不可越权写）。 */
    public static String normalizeMode(String mode) {
        String m = mode == null ? "" : mode.trim().toLowerCase();
        if (MODE_RW.equals(m) || MODE_R.equals(m) || MODE_HIDDEN.equals(m)) {
            return m;
        }
        return MODE_HIDDEN;
    }

    public String getNodeKey() {
        return nodeKey;
    }

    public void setNodeKey(String nodeKey) {
        this.nodeKey = nodeKey;
    }

    public String getNodeName() {
        return nodeName;
    }

    public void setNodeName(String nodeName) {
        this.nodeName = nodeName;
    }

    public String getNodeType() {
        return nodeType;
    }

    public void setNodeType(String nodeType) {
        this.nodeType = nodeType;
    }

    public String getFormRef() {
        return formRef;
    }

    public void setFormRef(String formRef) {
        this.formRef = formRef;
    }

    public Map<String, String> getFieldPerm() {
        return fieldPerm;
    }

    public void setFieldPerm(Map<String, String> fieldPerm) {
        this.fieldPerm = fieldPerm == null ? new LinkedHashMap<>() : fieldPerm;
    }
}
