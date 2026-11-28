package net.ooder.annotation;

import net.ooder.annotation.menu.CustomFormMenu;
import net.ooder.annotation.ui.ComponentType;
import net.ooder.annotation.CustomClass;
import net.ooder.annotation.ui.CustomViewType;
import net.ooder.annotation.ui.ModuleViewType;

import java.lang.annotation.*;

@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.CONSTRUCTOR, ElementType.TYPE})
@CustomClass(viewType = CustomViewType.COMPONENT, moduleType = ModuleViewType.NAVFOLDINGTABSCONFIG, componentType = ComponentType.FOLDINGTABS)
public @interface NavFoldingTabsAnnotation {

    String caption() default "";

    Class[] customService() default {};

    CustomFormMenu[] customMenu() default {};

    CustomFormMenu[] bottombarMenu() default {};

    ComponentType[] bindTypes() default {ComponentType.TREEBAR, ComponentType.TREEVIEW};
}
