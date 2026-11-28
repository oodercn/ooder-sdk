package net.ooder.annotation.view;


import net.ooder.annotation.ui.*;
import net.ooder.annotation.CustomClass;

import java.lang.annotation.*;

@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.FIELD})
@CustomClass(viewType = CustomViewType.COMPONENT, moduleType = ModuleViewType.GALLERYCONFIG, componentType = ComponentType.GALLERY)
public @interface GalleryViewAnnotation {


    String expression() default "";

    String saveUrl() default "";

    String searchUrl() default "";

    String sortPath() default "";

    String addPath() default "";

    String editorPath() default "";

    String delPath() default "";

    String dataUrl() default "";

    String clickFlagPath() default "";

    boolean cache() default true;

    boolean autoSave() default false;
    int autoSaveDelay() default 0;

    String itemCaption() default "";

    String itemId() default "";


}
