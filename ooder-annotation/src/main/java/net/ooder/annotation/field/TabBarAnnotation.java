package net.ooder.annotation.field;


import net.ooder.annotation.CustomClass;
import net.ooder.annotation.ui.ComponentType;
import net.ooder.annotation.ui.CustomViewType;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@CustomClass(viewType = CustomViewType.COMPONENT, componentType = ComponentType.MTABBAR)
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.FIELD})
public @interface TabBarAnnotation {

    String id() default "";

    String name() default "";

    String icon() default "";

    String items() default "[]";

    String activeColor() default "";

    boolean activeIndicator() default true;

    // ★ 2026-10-28（W3 契约漂移收敛）：前端 ood.UI.TabBar 的 activeIndex / fixed
    //   一直存在但注解未声明 ⇒ 设计器无法设置初始激活项、无法关闭固定底栏。
    int activeIndex() default 0;

    boolean fixed() default true;
}