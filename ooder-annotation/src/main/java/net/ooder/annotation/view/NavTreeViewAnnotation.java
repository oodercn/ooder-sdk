package net.ooder.annotation.view;

import net.ooder.annotation.NotNull;
import net.ooder.annotation.ui.*;
import net.ooder.annotation.CustomClass;

import java.lang.annotation.*;

@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD})
@CustomClass(viewType = CustomViewType.COMPONENT, moduleType = ModuleViewType.NAVTREECONFIG, componentType = ComponentType.TREEVIEW)
public @interface NavTreeViewAnnotation {

    String expression() default "";

    String saveUrl() default "";

    @NotNull
    boolean autoSave() default false;
    int autoSaveDelay() default 0;

    String editorPath() default "";

    String loadChildUrl() default "";

    String dataUrl() default "";

    String rootId() default "00000000-0000-0000-0000-000000000000";

    @NotNull
    ResponsePathTypeEnum itemType() default ResponsePathTypeEnum.TREEVIEW;


}
