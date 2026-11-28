package net.ooder.sdk.nlp.design;

import java.util.*;

/**
 * Stage4: 四分离设计结果(Properties+Styles+Events+Behaviors)
 */
public class FourSeparationDesign {
    private List<ModuleFourSeparation> modules = new ArrayList<>();

    public static class ModuleFourSeparation {
        private String moduleName;
        private PropertiesDimension properties = new PropertiesDimension();
        private StylesDimension styles = new StylesDimension();
        private EventsDimension events = new EventsDimension();
        private BehaviorsDimension behaviors = new BehaviorsDimension();

        public ModuleFourSeparation() {}
        public ModuleFourSeparation(String moduleName) { this.moduleName = moduleName; }

        public String getModuleName() { return moduleName; }
        public void setModuleName(String moduleName) { this.moduleName = moduleName; }
        public PropertiesDimension getProperties() { return properties; }
        public void setProperties(PropertiesDimension properties) { this.properties = properties; }
        public StylesDimension getStyles() { return styles; }
        public void setStyles(StylesDimension styles) { this.styles = styles; }
        public EventsDimension getEvents() { return events; }
        public void setEvents(EventsDimension events) { this.events = events; }
        public BehaviorsDimension getBehaviors() { return behaviors; }
        public void setBehaviors(BehaviorsDimension behaviors) { this.behaviors = behaviors; }
    }

    public static class PropertiesDimension {
        private Map<String, Object> moduleProperties = new LinkedHashMap<>();
        private Map<String, Object> componentProperties = new LinkedHashMap<>();
        private List<FieldDescriptor> fields = new ArrayList<>();
        private List<HeaderDefinition> headers = new ArrayList<>();
        private Map<String, Object> navConfig = new LinkedHashMap<>();
        private Map<String, Object> layoutConfig = new LinkedHashMap<>();

        public Map<String, Object> getModuleProperties() { return moduleProperties; }
        public void setModuleProperties(Map<String, Object> moduleProperties) { this.moduleProperties = moduleProperties; }
        public Map<String, Object> getComponentProperties() { return componentProperties; }
        public void setComponentProperties(Map<String, Object> componentProperties) { this.componentProperties = componentProperties; }
        public List<FieldDescriptor> getFields() { return fields; }
        public void setFields(List<FieldDescriptor> fields) { this.fields = fields; }
        public List<HeaderDefinition> getHeaders() { return headers; }
        public void setHeaders(List<HeaderDefinition> headers) { this.headers = headers; }
        public Map<String, Object> getNavConfig() { return navConfig; }
        public void setNavConfig(Map<String, Object> navConfig) { this.navConfig = navConfig; }
        public Map<String, Object> getLayoutConfig() { return layoutConfig; }
        public void setLayoutConfig(Map<String, Object> layoutConfig) { this.layoutConfig = layoutConfig; }
    }

    public static class HeaderDefinition {
        private String field;
        private String caption;
        private String width;       // "200px"
        private String align;       // left/center/right

        public HeaderDefinition() {}
        public HeaderDefinition(String field, String caption, String width) {
            this.field = field; this.caption = caption; this.width = width;
        }

        public String getField() { return field; }
        public void setField(String field) { this.field = field; }
        public String getCaption() { return caption; }
        public void setCaption(String caption) { this.caption = caption; }
        public String getWidth() { return width; }
        public void setWidth(String width) { this.width = width; }
        public String getAlign() { return align; }
        public void setAlign(String align) { this.align = align; }
    }

    public static class StylesDimension {
        private Map<String, Object> moduleStyles = new LinkedHashMap<>();
        private Map<String, Object> componentStyles = new LinkedHashMap<>();
        private Map<String, String> colWidths = new LinkedHashMap<>();  // fieldName -> "200px"
        private String headerHeight;
        private String rowHeight;
        private String bgcolor;
        private Map<String, Object> layoutStyles = new LinkedHashMap<>();

        public Map<String, Object> getModuleStyles() { return moduleStyles; }
        public void setModuleStyles(Map<String, Object> moduleStyles) { this.moduleStyles = moduleStyles; }
        public Map<String, Object> getComponentStyles() { return componentStyles; }
        public void setComponentStyles(Map<String, Object> componentStyles) { this.componentStyles = componentStyles; }
        public Map<String, String> getColWidths() { return colWidths; }
        public void setColWidths(Map<String, String> colWidths) { this.colWidths = colWidths; }
        public String getHeaderHeight() { return headerHeight; }
        public void setHeaderHeight(String headerHeight) { this.headerHeight = headerHeight; }
        public String getRowHeight() { return rowHeight; }
        public void setRowHeight(String rowHeight) { this.rowHeight = rowHeight; }
        public String getBgcolor() { return bgcolor; }
        public void setBgcolor(String bgcolor) { this.bgcolor = bgcolor; }
        public Map<String, Object> getLayoutStyles() { return layoutStyles; }
        public void setLayoutStyles(Map<String, Object> layoutStyles) { this.layoutStyles = layoutStyles; }
    }

    public static class EventsDimension {
        private Map<String, Object> moduleEvents = new LinkedHashMap<>();
        private Map<String, Object> componentEvents = new LinkedHashMap<>();
        private List<ModuleArchitecture.NavInteraction> navInteractions = new ArrayList<>();
        private List<ContentLoadAction> contentLoadActions = new ArrayList<>();

        public Map<String, Object> getModuleEvents() { return moduleEvents; }
        public void setModuleEvents(Map<String, Object> moduleEvents) { this.moduleEvents = moduleEvents; }
        public Map<String, Object> getComponentEvents() { return componentEvents; }
        public void setComponentEvents(Map<String, Object> componentEvents) { this.componentEvents = componentEvents; }
        public List<ModuleArchitecture.NavInteraction> getNavInteractions() { return navInteractions; }
        public void setNavInteractions(List<ModuleArchitecture.NavInteraction> navInteractions) { this.navInteractions = navInteractions; }
        public List<ContentLoadAction> getContentLoadActions() { return contentLoadActions; }
        public void setContentLoadActions(List<ContentLoadAction> contentLoadActions) { this.contentLoadActions = contentLoadActions; }
    }

    public static class ContentLoadAction {
        private String trigger;
        private String action;
        private Map<String, Object> params = new LinkedHashMap<>();

        public ContentLoadAction() {}

        public String getTrigger() { return trigger; }
        public void setTrigger(String trigger) { this.trigger = trigger; }
        public String getAction() { return action; }
        public void setAction(String action) { this.action = action; }
        public Map<String, Object> getParams() { return params; }
        public void setParams(Map<String, Object> params) { this.params = params; }
    }

    public static class BehaviorsDimension {
        private List<ApiCaller> apiCallers = new ArrayList<>();
        private Map<String, Object> functions = new LinkedHashMap<>();
        private List<Object> formulas = new ArrayList<>();
        private String customAppend;
        private List<PostInvokeAction> postInvokeActions = new ArrayList<>();
        private List<String> crudOperations = new ArrayList<>();  // QUERY/CREATE/UPDATE/DELETE/EXPORT/IMPORT

        public List<ApiCaller> getApiCallers() { return apiCallers; }
        public void setApiCallers(List<ApiCaller> apiCallers) { this.apiCallers = apiCallers; }
        public Map<String, Object> getFunctions() { return functions; }
        public void setFunctions(Map<String, Object> functions) { this.functions = functions; }
        public List<Object> getFormulas() { return formulas; }
        public void setFormulas(List<Object> formulas) { this.formulas = formulas; }
        public String getCustomAppend() { return customAppend; }
        public void setCustomAppend(String customAppend) { this.customAppend = customAppend; }
        public List<PostInvokeAction> getPostInvokeActions() { return postInvokeActions; }
        public void setPostInvokeActions(List<PostInvokeAction> postInvokeActions) { this.postInvokeActions = postInvokeActions; }
        public List<String> getCrudOperations() { return crudOperations; }
        public void setCrudOperations(List<String> crudOperations) { this.crudOperations = crudOperations; }
    }

    public static class ApiCaller {
        private String name;
        private String url;
        private String method;      // GET/POST/PUT/DELETE
        private Map<String, Object> params = new LinkedHashMap<>();

        public ApiCaller() {}

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getUrl() { return url; }
        public void setUrl(String url) { this.url = url; }
        public String getMethod() { return method; }
        public void setMethod(String method) { this.method = method; }
        public Map<String, Object> getParams() { return params; }
        public void setParams(Map<String, Object> params) { this.params = params; }
    }

    public static class PostInvokeAction {
        private String trigger;
        private String action;

        public PostInvokeAction() {}
        public PostInvokeAction(String trigger, String action) { this.trigger = trigger; this.action = action; }

        public String getTrigger() { return trigger; }
        public void setTrigger(String trigger) { this.trigger = trigger; }
        public String getAction() { return action; }
        public void setAction(String action) { this.action = action; }
    }

    public FourSeparationDesign() {}

    public List<ModuleFourSeparation> getModules() { return modules; }
    public void setModules(List<ModuleFourSeparation> modules) { this.modules = modules; }

    public ModuleFourSeparation getModuleByName(String moduleName) {
        return modules.stream()
            .filter(m -> moduleName.equals(m.getModuleName()))
            .findFirst()
            .orElse(null);
    }
}
