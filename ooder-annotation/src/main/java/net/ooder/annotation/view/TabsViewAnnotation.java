package net.ooder.annotation.view;


import net.ooder.annotation.NotNull;
import net.ooder.annotation.ui.*;
import net.ooder.annotation.CustomClass;

import java.lang.annotation.*;

@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD})
@CustomClass(viewType = CustomViewType.COMPONENT, moduleType = ModuleViewType.NAVTABSCONFIG, componentType = ComponentType.TABS)
public @interface TabsViewAnnotation {

    String expression() default "";

    String saveUrl() default "";

    String dataUrl() default "";

    String reSetUrl() default "";
    @NotNull
    boolean autoSave() default false;
    int autoSaveDelay() default 0;
    @NotNull
    boolean cache() default false;

    @NotNull
    ResponsePathTypeEnum itemType() default ResponsePathTypeEnum.TABS;


}
