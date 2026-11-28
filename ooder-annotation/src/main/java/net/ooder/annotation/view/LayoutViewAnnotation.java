package net.ooder.annotation.view;

import net.ooder.annotation.ui.*;
import net.ooder.annotation.CustomClass;

import java.lang.annotation.*;

@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.FIELD})
@CustomClass(viewType = CustomViewType.COMPONENT, moduleType = ModuleViewType.LAYOUTCONFIG, componentType = ComponentType.LAYOUT)
public @interface LayoutViewAnnotation {

    String dataUrl() default "";

    boolean cache() default true;

    boolean autoSave() default false;
    int autoSaveDelay() default 0;


}
