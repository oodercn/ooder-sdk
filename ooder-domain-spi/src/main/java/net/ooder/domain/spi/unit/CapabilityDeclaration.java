package net.ooder.domain.spi.unit;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 能力声明注解 —— 原 {@code net.ooder.studio.chat.capability.CapabilityDeclaration}。
 *
 * <p><b>★ P2-b（2026-10-29）上移到 SPI</b>：属性只依赖 SPI 内的 {@link ChatCapabilityType}
 * 与 {@link ToolRef}，业务包（ooder-biz-*）可直接声明能力，不再因注解而编译依赖 Studio 内核。</p>
 *
 * <p>内核 {@code CapabilityRegistry} 仍按此注解扫描并注册能力；{@code CapabilityUnit}
 * 与 {@code CapabilityUnitPortAdapter} 都从这里取声明。</p>
 *
 * <pre>
 * &#64;CapabilityDeclaration(
 *     id = "finance-data",
 *     type = ChatCapabilityType.FINANCE_DATA,
 *     category = "bank-statement",
 *     mainFirst = "bank_statement_query",
 *     tools = { &#64;ToolRef(id = "bank_statement_query", disclosure = "DEMAND") }
 * )
 * </pre>
 *
 * @author OODER Team
 * @since 2026-10-29（finance 内核解耦 P2-b）
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface CapabilityDeclaration {

    /** 能力 ID（唯一标识）。 */
    String id();

    /** 能力类型。 */
    ChatCapabilityType type();

    /** 主入口工具（自驱入口）。 */
    String mainFirst() default "";

    /** 协作能力列表。 */
    String[] collaborativeCapabilities() default {};

    /** 能力提供的工具列表。 */
    ToolRef[] tools() default {};

    /** 能力描述。 */
    String description() default "";

    /**
     * 业务类型分类（对应工具目录类别 code），用于能力工具的分类归属。
     * 示例：{@code "component_design"} / {@code "knowledge_retrieval"} / {@code "bank-statement"}。
     */
    String category() default "";

    /**
     * 业务场景组 ID（10 大业务域之一，可空）。
     *
     * <p>取值参考 {@code BusinessSceneGroupId} 常量（如 {@code SG-DATABASE-DESIGN}）；
     * 空字符串表示该能力属于全局池，可被任意业务场景组复用。</p>
     */
    String businessScenarioGroup() default "";
}
