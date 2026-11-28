package net.ooder.domain.spi.unit;

/**
 * 工具引用注解 —— 原 {@code net.ooder.studio.chat.capability.ToolRef}。
 *
 * <p>用于 {@link CapabilityDeclaration#tools()}，声明能力提供的单个工具。</p>
 *
 * <p><b>★ P2-b 第一版（2026-10-29）：</b>{@link #designIntensity()} 曾折中为字符串数组
 * （{@code "FLASH"/"NORMAL"/"HEIGHT"}），由内核 {@code CapabilityToolAdapter} 用
 * {@code DesignIntensity.fromCode} 还原枚举，目的是不动内核 84 处 {@code DesignIntensity} 引用、
 * 把改造面压到最小。</p>
 *
 * <p><b>★ P2-b Option A（2026-10-30，现行口径）：</b>上述折中已废弃 —— {@code DesignIntensity}
 * 整体迁入 SPI（{@code net.ooder.domain.spi.unit.DesignIntensity}），本注解属性回到
 * {@code DesignIntensity[]}，<b>类型安全保留、注解对内核零引用</b>。代价是内核基线前移：
 * 必须重发 {@code ooder-studio:lib}，否则业务包/插件会报旧枚举与新枚举不可转换。</p>
 *
 * @author OODER Team
 * @since 2026-10-29（finance 内核解耦 P2-b）
 */
public @interface ToolRef {

    /** 工具 ID（唯一标识）。 */
    String id();

    /** 工具描述。 */
    String description() default "";

    /** JSON Schema 文件路径（相对于 skill 目录）。 */
    String schema() default "";

    /** 工具披露级别：{@code ALWAYS} / {@code SCENE} / {@code ACTIVITY} / {@code DEMAND}（默认 SCENE）。 */
    String disclosure() default "SCENE";

    /**
     * 设计强度级别（可多选）。为空表示适用于所有级别。
     * 取值：{@link DesignIntensity#FLASH} / {@link DesignIntensity#NORMAL} / {@link DesignIntensity#HEIGHT}。
     */
    DesignIntensity[] designIntensity() default {};
}
