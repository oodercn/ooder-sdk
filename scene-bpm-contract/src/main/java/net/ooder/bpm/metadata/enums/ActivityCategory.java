package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 活动分类枚举 — 用于前端分组着色和语义归类。
 */
public enum ActivityCategory implements TypedEnum {

    HUMAN("HUMAN", "人工", "需要人工参与的活动"),
    AGENT("AGENT", "智能体", "由AI Agent驱动的活动"),
    SYSTEM("SYSTEM", "系统", "系统自动执行的活动"),
    SUBPROCESS("SUBPROCESS", "子流程", "子流程引用类型");

    private final String code;
    private final String label;
    private final String description;

    ActivityCategory(String code, String label, String description) {
        this.code = code;
        this.label = label;
        this.description = description;
    }

    @JsonValue
    @Override
    public String getCode() {
        return code;
    }

    @Override
    public String getLabel() {
        return label;
    }

    @Override
    public String getDescription() {
        return description;
    }

    @JsonCreator
    public static ActivityCategory fromCode(String code) {
        if (code == null) return SYSTEM;
        for (ActivityCategory value : values()) {
            if (value.code.equalsIgnoreCase(code)) {
                return value;
            }
        }
        // 兼容已移除的分类编码映射
        switch (code.toUpperCase()) {
            case "BOUNDARY":
            case "DECISION_GATE":
            case "QUALITY_GATE":
                return SYSTEM;
            case "BUSINESS_TASK":
            case "AGENT_TASK":
            case "SCENE":
            case "TASK":
            case "SERVICE":
            case "SCRIPT":
                return AGENT;
            case "START":
            case "END":
            case "SCHEDULED_TRIGGER":
                return SYSTEM;
            case "SUBPROCESS":
            case "SUBFLOW":
                return SUBPROCESS;
            case "HUMAN_TASK":
                return HUMAN;
            default:
                return SYSTEM;
        }
    }
}
