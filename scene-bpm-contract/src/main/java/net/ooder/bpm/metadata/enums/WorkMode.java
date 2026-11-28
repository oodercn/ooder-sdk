package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 工作模式枚举 — 替代 ActivityExtensionConfig.workMode 的字符串硬编码。
 *
 * <p>对应 ActivityExtensionConfig 中 workMode 字段的合法值。</p>
 * <p>aiserver/scene-engine 共享的权威定义。</p>
 *
 * <h3>★ T36-④(2026-09-29) 词汇表统一为 architect / business / chat</h3>
 * <p>此前本枚举有 5 个常量、code 为 {@code designer/work/build/chat/business}，而系统真正的
 * 权威词汇表（{@code net.ooder.scene.WorkMode}、前端 profile、持久化会话与流程定义）是
 * <b>architect / business / chat</b> —— 面板下拉按本枚举反射生成，于是<b>面板写出的值（designer/work/build）
 * 与引擎判定的值（architect…）不是同一套词汇</b>，属静默错配。现统一为 3 个常量 + 权威 code，
 * 并在 {@link #fromConfigValue(String)} 里保留旧值兼容映射（designer/build→ARCHITECT、work→BUSINESS），
 * 使历史 definition.json / 会话数据仍能解析（实测 {@code data/conversations/**} 里确有 designer 值）。</p>
 *
 * <p>本枚举<b>不删</b>的原因：本模块（ooder-common/ooder-workflow）不依赖 scene-engine，
 * 无法复用 {@code net.ooder.scene.WorkMode}；保留一个本地三元枚举是有意的依赖方向选择，
 * 不是重复造轮子 —— 关键约束是<b>code 必须与权威词汇表逐字一致</b>。</p>
 *
 * @author ooder Team
 * @since 2.5.0
 */
public enum WorkMode implements TypedEnum {

    /** 设计/构建模式（合并原 designer + build；code 与 scene.WorkMode 一致） */
    ARCHITECT("architect", "设计/构建模式", "设计·构建·代码生成全链路（含原 designer/build）"),
    /** 业务模式 — 业务流程模式 */
    BUSINESS("business", "业务模式", "业务流程模式"),
    /** 对话模式 — 对话交互模式（降级默认值） */
    CHAT("chat", "对话模式", "对话交互模式");

    private final String code;
    private final String label;
    private final String description;

    WorkMode(String code, String label, String description) {
        this.code = code;
        this.label = label;
        this.description = description;
    }

    /** 获取序列化到 config Map 中的字符串值（兼容旧接口） */
    public String getConfigValue() {
        return code;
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

    /**
     * 从 config Map 的字符串值解析枚举，无法匹配时返回 null。
     *
     * <p>★ T36-④：先按权威 code/name 匹配，再回落**旧值兼容映射**（designer/build→ARCHITECT、work→BUSINESS）——
     * 与 {@code net.ooder.scene.WorkMode.from} 的口径一致，保证历史 definition.json 与会话数据可解析。</p>
     */
    public static WorkMode fromConfigValue(String value) {
        if (value == null) return null;
        String v = value.trim();
        for (WorkMode wm : values()) {
            if (wm.code.equalsIgnoreCase(v) || wm.name().equalsIgnoreCase(v)) {
                return wm;
            }
        }
        switch (v.toLowerCase()) {
            case "designer":
            case "build":
                return ARCHITECT;
            case "work":
                return BUSINESS;
            default:
                return null;
        }
    }

    /** 从 config Map 的字符串值解析枚举，无法匹配时返回默认值 */
    public static WorkMode fromConfigValue(String value, WorkMode defaultValue) {
        WorkMode result = fromConfigValue(value);
        return result != null ? result : defaultValue;
    }

    /**
     * 根据 code 反序列化为枚举实例（委托 fromConfigValue）。
     *
     * @param code 枚举编码
     * @return 匹配的枚举实例；找不到时返回 null
     */
    @JsonCreator
    public static WorkMode fromCode(String code) {
        return fromConfigValue(code);
    }

    /**
     * 根据 code 反序列化为枚举实例，带默认值。
     *
     * @param code 枚举编码
     * @param defaultValue 默认值
     * @return 匹配的枚举实例；找不到时返回默认值
     */
    public static WorkMode fromCode(String code, WorkMode defaultValue) {
        return fromConfigValue(code, defaultValue);
    }

    /**
     * 便捷判断方法 — 兼容 NlpPipeline 中的 WorkMode.is(workMode, WorkMode.BUSINESS) 模式。
     * 支持字符串和枚举两种比较方式。
     */
    public static boolean is(String workModeStr, WorkMode target) {
        if (workModeStr == null || target == null) return false;
        if (target.name().equalsIgnoreCase(workModeStr)) return true;
        return target.code.equalsIgnoreCase(workModeStr);
    }
}
