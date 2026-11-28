package net.ooder.scene.flow.constant;

/**
 * 工具分类枚举 — 替代硬编码的category字符串。
 * 用于tools.json中的category字段和ToolUnit.getCategory()返回值。
 */
public enum ToolCategory {
    // 意图分发类
    FLOW_DISPATCH("flow-dispatch", "流程分发工具"),
    // RAD场景类
    RAD_BUILD("rad-build", "RAD构建工具"),
    RAD_INSPECT("rad-inspect", "RAD检查工具"),
    RAD_NAVIGATION("rad-navigation", "RAD导航工具"),
    RAD_KNOWLEDGE("rad-knowledge", "RAD知识工具"),
    // BPM场景类
    BPM_INTERACTION("bpm-interaction", "BPM交互工具"),
    BPM_KNOWLEDGE("bpm-knowledge", "BPM知识工具"),
    // 深度设计类
    DD_INTERACTION("dd-interaction", "深度设计交互工具"),
    DD_KNOWLEDGE("dd-knowledge", "深度设计知识工具"),
    // 持久层类
    PL_KNOWLEDGE("pl-knowledge", "持久层知识工具"),
    // 配置管理类
    CFG_INTERACTION("cfg-interaction", "配置交互工具"),
    CFG_KNOWLEDGE("cfg-knowledge", "配置知识工具"),
    // Page调试类
    PD_INSPECT("pd-inspect", "Page调试检查工具"),
    PD_NAVIGATION("pd-navigation", "Page调试导航工具"),
    PD_KNOWLEDGE("pd-knowledge", "Page调试知识工具"),
    // 跨域协作类
    HB_DISPATCH("hb-dispatch", "跨域分发工具"),
    HB_KNOWLEDGE("hb-knowledge", "跨域知识工具");

    private final String code;
    private final String description;

    ToolCategory(String code, String description) {
        this.code = code;
        this.description = description;
    }

    public String code() { return code; }
    public String description() { return description; }

    public static ToolCategory fromCode(String code) {
        if (code == null) return null;
        for (ToolCategory c : values()) {
            if (c.code.equals(code)) return c;
        }
        return null;
    }
}
