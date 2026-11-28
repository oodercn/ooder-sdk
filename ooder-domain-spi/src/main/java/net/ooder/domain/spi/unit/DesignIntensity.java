package net.ooder.domain.spi.unit;

/**
 * 设计强度级别（SPI）—— 原 {@code net.ooder.studio.flow.stage.DesignIntensity}。
 *
 * <p><b>★ P2-b Option A（2026-10-29）上移到 SPI</b>：{@link ToolRef#designIntensity()} 是注解属性，
 * 若其类型留在内核，业务包书写 {@code @ToolRef} 就仍然编译依赖 Studio 内核。本枚举只含常量与纯函数，
 * 无任何内核/Spring 依赖，可安全放进 SPI（契约层）。</p>
 *
 * <p>内核侧（流程编排、FC-Loop、设计器）与业务包共用**同一个枚举**，无需字符串往返转换。</p>
 *
 * <h3>三级定义</h3>
 * <ul>
 *   <li><b>FLASH</b> — 快速模式：跳过所有增强环节，使用 MVP 模板，FC-Loop 关闭 thinking</li>
 *   <li><b>NORMAL</b> — 标准模式：启用部分增强环节（DDD 深度分析、关系分析），FC-Loop 开启轻量 thinking</li>
 *   <li><b>HEIGHT</b> — 深度模式：启用全部增强环节，FC-Loop 开启完整 thinking</li>
 * </ul>
 *
 * <p>默认值：FLASH（与 FC-Loop disableThinking=true 行为一致）</p>
 *
 * @author OODER Team
 * @since 2026-10-29（finance 内核解耦 P2-b）
 */
public enum DesignIntensity {

    FLASH("flash", "快速模式", "跳过增强环节，MVP 模板快速生成"),
    NORMAL("normal", "标准模式", "启用部分增强环节，中等推理深度"),
    HEIGHT("height", "深度模式", "启用全部增强环节，完整推理与校验");

    private final String code;
    private final String label;
    private final String description;

    DesignIntensity(String code, String label, String description) {
        this.code = code;
        this.label = label;
        this.description = description;
    }

    public String getCode() { return code; }

    public String getLabel() { return label; }

    public String getDescription() { return description; }

    /**
     * 根据 code 字符串解析为 DesignIntensity（不区分大小写）。
     *
     * @param code "flash"/"normal"/"height" 或 "FLASH"/"NORMAL"/"HEIGHT"
     * @return DesignIntensity，解析失败返回 FLASH（默认）
     */
    public static DesignIntensity fromCode(String code) {
        if (code == null) return FLASH;
        String lower = code.trim().toLowerCase();
        for (DesignIntensity d : values()) {
            if (d.code.equals(lower)) return d;
        }
        return FLASH;
    }

    /** 判断当前强度是否高于或等于指定级别。 */
    public boolean isAtLeast(DesignIntensity other) {
        return this.ordinal() >= other.ordinal();
    }

    /** 判断当前强度是否严格高于指定级别（用于增强环节判断）。 */
    public boolean isMoreThan(DesignIntensity other) {
        return this.ordinal() > other.ordinal();
    }
}
