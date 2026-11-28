package net.ooder.annotation.spi;

import net.ooder.annotation.ui.ComboInputType;
import net.ooder.annotation.ui.ComponentType;
import net.ooder.annotation.ui.ModuleViewType;

public class ComponentRegistryManager {

    private static volatile ComponentRegistryManager instance;

    private final ComponentTypeRegistrySPI componentTypeSPI;
    private final ViewMetaRegistrySPI viewMetaSPI;
    private final WidgetMetaRegistrySPI widgetMetaSPI;
    private final ComboBoxRegistrySPI comboBoxSPI;
    private final NlpComponentRegistrySPI nlpComponentSPI;
    private final AnnotationRegistrySPI annotationSPI;
    private final A2uiSkillRegistrySPI a2uiSkillSPI;

    private ComponentRegistryManager() {
        this.componentTypeSPI = ComponentTypeRegistrySPI.getInstance();
        this.viewMetaSPI = ViewMetaRegistrySPI.getInstance();
        this.widgetMetaSPI = WidgetMetaRegistrySPI.getInstance();
        this.comboBoxSPI = ComboBoxRegistrySPI.getInstance();
        this.nlpComponentSPI = NlpComponentRegistrySPI.getInstance();
        this.annotationSPI = AnnotationRegistrySPI.getInstance();
        this.a2uiSkillSPI = A2uiSkillRegistrySPI.getInstance();
    }

    public static ComponentRegistryManager getInstance() {
        if (instance == null) {
            synchronized (ComponentRegistryManager.class) {
                if (instance == null) {
                    instance = new ComponentRegistryManager();
                }
            }
        }
        return instance;
    }

    public Class<?> getComponentClass(ComponentType componentType) {
        return componentTypeSPI.getComponentClass(componentType);
    }

    public String getComponentClassName(ComponentType componentType) {
        return componentTypeSPI.getComponentClassName(componentType);
    }

    public Class<?> getViewMetaClass(ModuleViewType moduleViewType) {
        return viewMetaSPI.getViewMetaClass(moduleViewType);
    }

    public String getViewMetaClassName(ModuleViewType moduleViewType) {
        return viewMetaSPI.getViewMetaClassName(moduleViewType);
    }

    public Class<?> getWidgetMetaClass(ComponentType componentType) {
        return widgetMetaSPI.getWidgetMetaClass(componentType);
    }

    public String getWidgetMetaClassName(ComponentType componentType) {
        return widgetMetaSPI.getWidgetMetaClassName(componentType);
    }

    public Class<?> getComboBoxMetaClass(ComboInputType inputType) {
        return comboBoxSPI.getComboBoxMetaClass(inputType);
    }

    public String getComboBoxMetaClassName(ComboInputType inputType) {
        return comboBoxSPI.getComboBoxMetaClassName(inputType);
    }

    public Class<?> getComboBoxComponentClass(ComboInputType inputType) {
        return comboBoxSPI.getComboBoxComponentClass(inputType);
    }

    public String getComboBoxComponentClassName(ComboInputType inputType) {
        return comboBoxSPI.getComboBoxComponentClassName(inputType);
    }

    public void reloadAll() {
        componentTypeSPI.reload();
        viewMetaSPI.reload();
        widgetMetaSPI.reload();
        comboBoxSPI.reload();
        nlpComponentSPI.reload();
        annotationSPI.reload();
        a2uiSkillSPI.reload();
    }

    public void clearAllCache() {
        componentTypeSPI.clearCache();
        viewMetaSPI.clearCache();
        widgetMetaSPI.clearCache();
        comboBoxSPI.clearCache();
        nlpComponentSPI.clearCache();
        annotationSPI.clearCache();
        a2uiSkillSPI.clearCache();
    }

    public Class<?> getNlpComponentClass(String componentType) {
        return nlpComponentSPI.getNlpComponentClass(componentType);
    }

    public String getNlpComponentClassName(String componentType) {
        return nlpComponentSPI.getNlpComponentClassName(componentType);
    }

    public Class<?> getAnnotationClass(ComponentType componentType) {
        return annotationSPI.getAnnotationClass(componentType);
    }

    public String getAnnotationClassName(ComponentType componentType) {
        return annotationSPI.getAnnotationClassName(componentType);
    }

    public A2uiSkillRegistrySPI getA2uiSkillSPI() {
        return a2uiSkillSPI;
    }

    public String getSkillClassName(String skillId) {
        return a2uiSkillSPI.getSkillClassName(skillId);
    }

    public Class<?> getSkillClass(String skillId) {
        return a2uiSkillSPI.getSkillClass(skillId);
    }

    public java.util.Set<String> getSkillIds() {
        return a2uiSkillSPI.getSkillIds();
    }

    public String findSkillIdByComponentType(String componentType) {
        return a2uiSkillSPI.findSkillIdByComponentType(componentType);
    }
}
