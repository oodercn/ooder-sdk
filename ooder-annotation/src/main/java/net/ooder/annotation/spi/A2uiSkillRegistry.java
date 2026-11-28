package net.ooder.annotation.spi;

import net.ooder.annotation.ui.ComponentType;
import net.ooder.annotation.ui.ModuleViewType;

import java.util.Set;

public interface A2uiSkillRegistry {

    String getSkillClassName(String skillId);

    Class<?> getSkillClass(String skillId);

    Set<String> getSkillIds();

    String getCategory(String skillId);

    ModuleViewType getModuleViewType(String skillId);

    ComponentType getComponentType(String skillId);

    String findSkillIdByComponentType(String componentType);

    default int getPriority() {
        return 100;
    }
}
