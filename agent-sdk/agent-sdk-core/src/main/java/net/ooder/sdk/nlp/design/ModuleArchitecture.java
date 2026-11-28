package net.ooder.sdk.nlp.design;

import java.util.ArrayList;
import java.util.List;

/**
 * Stage3: 模块分解与页面架构结果
 */
public class ModuleArchitecture {
    private boolean multiModule;
    private List<ModuleSpec> moduleSpecs = new ArrayList<>();
    private NavContainer navContainer;           // 仅NAV_BASED时有值
    private List<NavInteraction> navInteractions = new ArrayList<>();

    public static class ModuleSpec {
        private String componentType;            // Form/Grid/NavTree/NavGroup/...
        private String moduleName;               // PascalCase
        private String caption;                  // 中文标题
        private String description;              // 功能描述
        private String packageName;              // 包名(小写)
        private String buildLevel;               // DDD/FULL/STANDARD/SIMPLE
        private List<EntityDesign.EntityRelationship> relationships = new ArrayList<>();
        private List<ChildViewDescriptor> childViews = new ArrayList<>();  // NAV_CONTAINER时

        public ModuleSpec() {}

        public String getComponentType() { return componentType; }
        public void setComponentType(String componentType) { this.componentType = componentType; }
        public String getModuleName() { return moduleName; }
        public void setModuleName(String moduleName) { this.moduleName = moduleName; }
        public String getCaption() { return caption; }
        public void setCaption(String caption) { this.caption = caption; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public String getPackageName() { return packageName; }
        public void setPackageName(String packageName) { this.packageName = packageName; }
        public String getBuildLevel() { return buildLevel; }
        public void setBuildLevel(String buildLevel) { this.buildLevel = buildLevel; }
        public List<EntityDesign.EntityRelationship> getRelationships() { return relationships; }
        public void setRelationships(List<EntityDesign.EntityRelationship> relationships) { this.relationships = relationships; }
        public List<ChildViewDescriptor> getChildViews() { return childViews; }
        public void setChildViews(List<ChildViewDescriptor> childViews) { this.childViews = childViews; }

        public boolean isNavContainer() {
            return componentType != null && (
                componentType.equals("NavTree") || componentType.equals("NavGroup") ||
                componentType.equals("NavGallery") || componentType.equals("NavMenuBar") ||
                componentType.equals("NavTabs") || componentType.equals("NavFoldingTree") ||
                componentType.equals("NavButtonViews") || componentType.equals("NavButtonLayout") ||
                componentType.equals("NavFoldingTabs") || componentType.equals("NavStacks")
            );
        }
    }

    public static class NavContainer {
        private String navType;                  // NavTree/NavGroup/NavGallery/NavMenuBar/NavTabs/...
        private List<NavButton> navButtons = new ArrayList<>();
        private List<NavEvent> navEvents = new ArrayList<>();
        private String treeLabelField;           // NavTree时
        private String treeIdField;              // NavTree时
        private String treeParentField;          // NavTree时
        private String dataUrl;                  // 导航数据URL

        public NavContainer() {}

        public String getNavType() { return navType; }
        public void setNavType(String navType) { this.navType = navType; }
        public List<NavButton> getNavButtons() { return navButtons; }
        public void setNavButtons(List<NavButton> navButtons) { this.navButtons = navButtons; }
        public List<NavEvent> getNavEvents() { return navEvents; }
        public void setNavEvents(List<NavEvent> navEvents) { this.navEvents = navEvents; }
        public String getTreeLabelField() { return treeLabelField; }
        public void setTreeLabelField(String treeLabelField) { this.treeLabelField = treeLabelField; }
        public String getTreeIdField() { return treeIdField; }
        public void setTreeIdField(String treeIdField) { this.treeIdField = treeIdField; }
        public String getTreeParentField() { return treeParentField; }
        public void setTreeParentField(String treeParentField) { this.treeParentField = treeParentField; }
        public String getDataUrl() { return dataUrl; }
        public void setDataUrl(String dataUrl) { this.dataUrl = dataUrl; }
    }

    public static class NavButton {
        private String label;
        private String action;

        public NavButton() {}
        public NavButton(String label, String action) { this.label = label; this.action = action; }

        public String getLabel() { return label; }
        public void setLabel(String label) { this.label = label; }
        public String getAction() { return action; }
        public void setAction(String action) { this.action = action; }
    }

    public static class NavEvent {
        private String name;
        private String type;    // SELECT/CLICK/SEARCH/GOTO

        public NavEvent() {}
        public NavEvent(String name, String type) { this.name = name; this.type = type; }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
    }

    public static class NavInteraction {
        private String source;      // 模块名.事件名
        private String event;       // SELECT/CLICK/SEARCH
        private String target;      // 目标模块名
        private String action;      // filterByNav/load/refresh
        private String navParam;    // 传递参数名

        public NavInteraction() {}

        public String getSource() { return source; }
        public void setSource(String source) { this.source = source; }
        public String getEvent() { return event; }
        public void setEvent(String event) { this.event = event; }
        public String getTarget() { return target; }
        public void setTarget(String target) { this.target = target; }
        public String getAction() { return action; }
        public void setAction(String action) { this.action = action; }
        public String getNavParam() { return navParam; }
        public void setNavParam(String navParam) { this.navParam = navParam; }
    }

    public ModuleArchitecture() {}

    public boolean isMultiModule() { return multiModule; }
    public void setMultiModule(boolean multiModule) { this.multiModule = multiModule; }
    public List<ModuleSpec> getModuleSpecs() { return moduleSpecs; }
    public void setModuleSpecs(List<ModuleSpec> moduleSpecs) { this.moduleSpecs = moduleSpecs; }
    public NavContainer getNavContainer() { return navContainer; }
    public void setNavContainer(NavContainer navContainer) { this.navContainer = navContainer; }
    public List<NavInteraction> getNavInteractions() { return navInteractions; }
    public void setNavInteractions(List<NavInteraction> navInteractions) { this.navInteractions = navInteractions; }
}
