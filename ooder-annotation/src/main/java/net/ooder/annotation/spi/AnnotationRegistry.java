package net.ooder.annotation.spi;

import net.ooder.annotation.ui.ComponentType;

public interface AnnotationRegistry {

    String getAnnotationClassName(ComponentType componentType);

    Class<?> getAnnotationClass(ComponentType componentType);

    default int getPriority() {
        return 100;
    }
}
