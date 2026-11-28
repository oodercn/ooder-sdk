package net.ooder.annotation.spi;

import net.ooder.annotation.ui.ComponentType;

public interface ComponentTypeRegistry {

    String getComponentClassName(ComponentType componentType);

    Class<?> getComponentClass(ComponentType componentType);

    default int getPriority() {
        return 100;
    }
}
