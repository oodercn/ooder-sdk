package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 审批类型枚举 — 对齐 {@code HumanOperationConfig.ApprovalType}（scene-engine L3 运行时）。
 *
 * <p>用于人工审批面板 {@code HumanApprovalProperty} 的 approvalType 字段。
 * L3 执行层 {@code executeHumanActivity} 读取此字段决定审批流转模式。</p>
 *
 * <ul>
 *   <li>SINGLE - 单人审批：任一审批人通过即结束</li>
 *   <li>SEQUENTIAL - 顺序审批：按顺序依次审批，全部通过才结束</li>
 *   <li>PARALLEL - 并行审批：多人同时审批，按阈值/比例通过</li>
 * </ul>
 */
public enum ApprovalType implements TypedEnum {

    SINGLE("SINGLE", "单人审批", "任一审批人通过即结束"),
    SEQUENTIAL("SEQUENTIAL", "顺序审批", "按顺序依次审批,全部通过才结束"),
    PARALLEL("PARALLEL", "并行审批", "多人同时审批,按阈值/比例通过");

    private final String code;
    private final String label;
    private final String description;

    ApprovalType(String code, String label, String description) {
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
    public static ApprovalType fromCode(String code) {
        if (code == null) return SINGLE;
        for (ApprovalType value : values()) {
            if (value.code.equalsIgnoreCase(code)) {
                return value;
            }
        }
        return SINGLE;
    }
}
