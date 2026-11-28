package net.ooder.bpm.metadata.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * BPM 属性面板元数据注解 — 标注在 Bean 类上，声明该 Bean 对应一个面板。
 *
 * <p>由 {@code BpmPanelSchemaReflector} 反射生成面板 schema，包含面板ID、显示名、
 * 适用活动类型、排序等信息。前端根据 schema 动态渲染面板标签页。</p>
 *
 * <p>使用示例：</p>
 * <pre>
 * {@literal @}BpmPanel(
 *     id = "llm-config",
 *     name = "LLM配置",
 *     icon = "🤖",
 *     targetEntity = "activity",
 *     applicableTypes = {"LLM_AGENT"},
 *     order = 20
 * )
 * public class LlmConfig { ... }
 * </pre>
 *
 * @see BpmField
 * @see BpmPanelType
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface BpmPanel {

    /** 面板ID（唯一标识，如 "basic"/"llm-config"/"human-operation"） */
    String id();

    /** 面板显示名（如"基础配置"/"LLM配置"） */
    String name();

    /** 面板图标（emoji或图标名） */
    String icon() default "";

    /** 目标实体类型：activity / route / process */
    String targetEntity() default "activity";

    /**
     * 适用的 ActivityType 列表（空数组=所有类型适用）。
     * 如 {"LLM_AGENT"} 表示仅 LLM_AGENT 活动显示此面板。
     */
    String[] applicableTypes() default {};

    /**
     * 适用的子模式列表（taskMode/llmMode/humanMode 值）。
     * 如 {"SCENE_GROUP"} 表示仅 taskMode=SCENE_GROUP 时显示。
     * 空数组=不按子模式过滤。
     *
     * <p><b>★ PA-9（2026-09-11 属性体系对齐）—— 保留未启用：</b>当前面板选择由
     * {@link BpmPanelType} 枚举驱动（{@code BpmPanelSchemaReflector} 用注册表 + 枚举的
     * {@code applicableTypes()}），本属性<b>不参与筛选</b>；子模式内的字段差异化由
     * {@code @BpmField.visibleWhen}（如 {@code humanMode == 'CONFIRM'}）在字段级实现。
     * 后续若引入枚举级 subMode 过滤再启用本属性。</p>
     */
    String[] applicableSubModes() default {};

    /** 面板排序（越小越靠前，默认999） */
    int order() default 999;

    /** 面板级可见条件（简化表达式，同 BpmField.visibleWhen 语法） */
    String visibleWhen() default "";
}
