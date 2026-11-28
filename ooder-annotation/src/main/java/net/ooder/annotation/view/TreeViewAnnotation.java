package net.ooder.annotation.view;

import net.ooder.annotation.NotNull;
import net.ooder.annotation.ui.*;
import net.ooder.annotation.CustomClass;

import java.lang.annotation.*;

@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.FIELD})
@CustomClass(viewType = CustomViewType.COMPONENT, moduleType = ModuleViewType.TREECONFIG, componentType = ComponentType.TREEVIEW)
public @interface TreeViewAnnotation {
    @NotNull
    boolean autoSave() default false;
    int autoSaveDelay() default 0;

    String expression() default "";

    String saveUrl() default "";

    String editorPath() default "";

    String loadChildUrl() default "";

    String dataUrl() default "";

    String rootId() default "00000000-0000-0000-0000-000000000000";

    @NotNull
    ResponsePathTypeEnum itemType() default ResponsePathTypeEnum.TREEVIEW;


}
