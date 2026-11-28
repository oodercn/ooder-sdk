package net.ooder.bpm.metadata.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 属性分组注解 — 标记一个字段属于特定的属性分组。
 *
 * <p>用于在面板插件内将字段按逻辑分组展示，支持折叠/展开。
 *
 * <p>用法示例：
 * <pre>
 * {@literal @}PanelPlugin(id = "agent-llm", name = "LLM配置")
 * public class AgentLlmProperty {
 *
 *     {@literal @}PropertyGroup(name = "模型配置", order = 1)
 *     private String llmProvider;
 *
 *     {@literal @}PropertyGroup(name = "模型配置", order = 2)
 *     private String llmModel;
 *
 *     {@literal @}PropertyGroup(name = "高级参数", order = 2, defaultCollapsed = true)
 *     private Double temperature;
 * }
 * </pre>
 *
 * <p>同一 {@code name} 的字段将被归入同一分组，按 {@code order} 排序。
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface PropertyGroup {

    /** 分组名称 (相同名称的字段归入同一分组) */
    String name() default "";

    /** 分组内排序 (数字越小越靠前) */
    int order() default 100;

    /** 是否可折叠 */
    boolean collapsible() default true;

    /** 默认是否折叠 (仅在 collapsible=true 时生效) */
    boolean defaultCollapsed() default false;

    /** 分组图标 */
    String icon() default "";
}
