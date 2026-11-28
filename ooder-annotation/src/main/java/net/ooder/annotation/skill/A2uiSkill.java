package net.ooder.annotation.skill;

import net.ooder.annotation.ui.ComponentType;
import net.ooder.annotation.ui.ModuleViewType;

import java.lang.annotation.*;

@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE})
public @interface A2uiSkill {

    String id();

    String name() default "";

    String description() default "";

    String version() default "1.0.0";

    String category() default "data-display";

    String[] capabilities() default {};

    ModuleViewType moduleViewType() default ModuleViewType.NONE;

    ComponentType componentType() default ComponentType.MODULE;

    int priority() default 100;
}
