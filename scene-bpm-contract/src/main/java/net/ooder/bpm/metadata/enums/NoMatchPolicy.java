package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 无匹配策略枚举 — 路由条件无匹配时的处理方式。
 */
public enum NoMatchPolicy implements TypedEnum {

    FAIL("FAIL", "失败", "抛出异常, 流程失败"),
    SKIP("SKIP", "跳过", "跳过当前路由继续"),
    DEFAULT("DEFAULT", "走默认分支", "走默认分支路由"),
    /** 重试上一节点 — 替代LOOP, 由反向Transition maxRetry控制 */
    RETRY_LAST("RETRY_LAST", "重试上一节点", "重试上一节点, 由反向Transition maxRetry控制"),
    /** 等待新输入 — 替代RECOVERABLE */
    WAIT("WAIT", "等待新输入", "等待新输入, 挂起当前活动"),
    /** ★ Phase B-2: 升级到HUMAN介入 — loop>3 或 BACKWARD重试耗尽时挂起流程, 推送给用户决策 */
    ESCALATE_HUMAN("ESCALATE_HUMAN", "升级人工介入", "BACKWARD重试耗尽或loop超限时挂起流程, 由用户决策继续/终止/修改上下文");

    private final String code;
    private final String label;
    private final String description;

    NoMatchPolicy(String code, String label, String description) {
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
    public static NoMatchPolicy fromCode(String code) {
        if (code == null) return DEFAULT;
        for (NoMatchPolicy value : values()) {
            if (value.code.equalsIgnoreCase(code)) {
                return value;
            }
        }
        return DEFAULT;
    }
}
