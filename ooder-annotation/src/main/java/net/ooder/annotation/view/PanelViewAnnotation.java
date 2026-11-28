package net.ooder.annotation.view;


import net.ooder.annotation.ui.*;
import net.ooder.annotation.CustomClass;

import java.lang.annotation.*;

@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.FIELD})
@CustomClass(viewType = CustomViewType.COMPONENT, moduleType = ModuleViewType.PANELCONFIG, componentType = ComponentType.PANEL)
public @interface PanelViewAnnotation {

    String expression() default "";

    String saveUrl() default "";

    String reSetUrl() default "";

    String dataUrl() default "";


    String searchUrl() default "";

    String caption() default "";

    boolean autoSave() default false;
    int autoSaveDelay() default 0;


}
