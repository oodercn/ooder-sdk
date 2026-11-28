package net.ooder.annotation.spi;

import net.ooder.annotation.ui.ComponentType;

public interface WidgetMetaRegistry {

    String getWidgetMetaClassName(ComponentType componentType);

    Class<?> getWidgetMetaClass(ComponentType componentType);

    default int getPriority() {
        return 100;
    }
}
