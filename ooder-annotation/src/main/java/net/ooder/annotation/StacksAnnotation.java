package net.ooder.annotation;


import net.ooder.annotation.menu.CustomFormMenu;
import net.ooder.annotation.ui.BorderType;
import net.ooder.annotation.ui.ComponentType;
import net.ooder.annotation.ui.SelModeType;

import java.lang.annotation.*;

@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.CONSTRUCTOR, ElementType.TYPE})
public @interface StacksAnnotation {

    String caption() default "";

    Class[] customService() default {};

    CustomFormMenu[] customMenu() default {};

    CustomFormMenu[] bottombarMenu() default {};

    ComponentType[] bindTypes() default {ComponentType.TREEBAR, ComponentType.TREEVIEW};

    // ★ 2026-10-28（W3 契约漂移收敛）：Stacks 运行时继承 ood.UI.Tabs，这几个样式属性
    //   一直只在 TabsAnnotation 上，读 StacksAnnotation 的设计器/代码生成拿不到 ⇒ 补齐。
    BorderType borderType() default BorderType.none;

    SelModeType selMode() default SelModeType.single;

    boolean noHandler() default false;

    boolean noPanel() default false;

    boolean autoItemColor() default true;

    boolean autoIconColor() default true;
}
