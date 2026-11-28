package net.ooder.annotation.spi;

import net.ooder.annotation.ui.ComboInputType;

public interface ComboBoxRegistry {

    String getComboBoxMetaClassName(ComboInputType inputType);

    Class<?> getComboBoxMetaClass(ComboInputType inputType);

    String getComboBoxComponentClassName(ComboInputType inputType);

    Class<?> getComboBoxComponentClass(ComboInputType inputType);

    default int getPriority() {
        return 100;
    }
}
