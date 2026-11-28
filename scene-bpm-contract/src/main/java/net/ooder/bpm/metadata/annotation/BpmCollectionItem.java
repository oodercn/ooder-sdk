package net.ooder.bpm.metadata.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * BPM 集合项元数据注解 — 标注在 List 类型字段上，声明集合项的结构。
 *
 * <p>用于 Grid 集合属性（如 skillList/capabilityList/routeBranches/performerList），
 * 反射器根据此注解生成 Grid 列定义和项编辑表单 schema。</p>
 *
 * <p>使用示例：</p>
 * <pre>
 * {@literal @}BpmField(label = "技能列表", type = "grid", section = "技能配置")
 * {@literal @}BpmCollectionItem(
 *     itemLabel = "技能",
 *     itemBeanClass = "net.ooder.scene.flow.definition.AgentSkillItem",
 *     columns = {"skillId:技能ID", "skillName:技能名称", "skillPriority:优先级", "enabled:启用"}
 * )
 * private List&lt;Map&lt;String, Object&gt;&gt; skillList = new ArrayList&lt;&gt;();
 * </pre>
 *
 * @see BpmField
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface BpmCollectionItem {

    /** 项显示名（如"技能"/"能力"/"分支"） */
    String itemLabel();

    /**
     * 项 Bean 类全名（反射获取项字段 schema）。
     * 空字符串=使用 columns 定义简单的字符串列。
     */
    String itemBeanClass() default "";

    /**
     * Grid 列定义（格式："字段名:列标题"）。
     * 如 {"skillId:技能ID", "skillName:技能名称"}
     */
    String[] columns() default {};

    /** 是否可添加新项 */
    boolean addable() default true;

    /** 是否可删除项 */
    boolean removable() default true;

    /** 是否可拖拽排序 */
    boolean sortable() default false;
}
