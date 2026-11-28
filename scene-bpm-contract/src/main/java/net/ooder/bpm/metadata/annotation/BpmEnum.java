package net.ooder.bpm.metadata.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * BPM 枚举关联注解 — 标注在字段上，声明其关联的 Java 枚举类。
 *
 * <p>与 {@link BpmField#enumClass()} 互为补充：当字段类型本身是 Java 枚举时，
 * 反射器可自动推断枚举类；此注解用于字段类型为 String 但值域来自枚举的场景。</p>
 *
 * <p>使用示例：</p>
 * <pre>
 * {@literal @}BpmField(label = "活动类型", type = "select")
 * {@literal @}BpmEnum(enumClass = "net.ooder.bpm.metadata.enums.ActivityType")
 * private String type;
 * </pre>
 *
 * @see BpmField
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface BpmEnum {

    /** 枚举类全名（如 "net.ooder.bpm.metadata.enums.ActivityType"） */
    String enumClass();

    /** 枚举值字段名（默认 "code"，枚举中用于存储的值字段） */
    String valueField() default "code";

    /** 枚举标签字段名（默认 "label"，枚举中用于显示的标签字段） */
    String labelField() default "label";
}
