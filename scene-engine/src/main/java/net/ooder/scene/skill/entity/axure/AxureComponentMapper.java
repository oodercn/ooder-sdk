package net.ooder.scene.skill.entity.axure;

import net.ooder.scene.component.UiComponentType;
import net.ooder.scene.skill.entity.axure.AxureWidgetParser.AxureInteraction;
import net.ooder.scene.skill.entity.axure.AxureWidgetParser.AxureStyle;
import net.ooder.scene.skill.entity.axure.AxureWidgetParser.AxureWidgetNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.ooder.scene.skill.entity.axure.AxureComponentMapper;

/**
 * Axure Widget → ood ComponentType 映射器
 *
 * <p>参照 widget-mapping-rules.json 配置，将Axure Widget类型映射到ood ComponentType，
 * 并构建组件级元数据（properties/events/styles/fields）。</p>
 *
 * <p>映射规则：</p>
 * <ul>
 *   <li>Table/Repeater → TREEGRID</li>
 *   <li>Dynamic Panel/Tab Control → TABS</li>
 *   <li>Tree → TREEVIEW</li>
 *   <li>Form → FORMLAYOUT</li>
 *   <li>TextField/Droplist/Checkbox → INPUT/COMBOINPUT/CHECKBOX</li>
 * </ul>
 */
public class AxureComponentMapper {

    private static final Logger log = LoggerFactory.getLogger(AxureComponentMapper.class);

    // ==================== 映射结果定义 ====================

    /**
     * 组件映射结果 — 单个Widget映射到ood组件的完整结果
     */
    public static class ComponentMappingResult {
        /** ood组件类型（TREEGRID/FORMLAYOUT/TABS/TREEVIEW/INPUT/...） */
        private String componentType;
        /** 原Axure Widget类型 */
        private String axureWidgetType;
        /** 组件名称 */
        private String name;
        /** 组件标题 */
        private String caption;
        /** 字段列表（FormLayout/TreeGrid的字段） */
        private List<String> fields;
        /** 列定义（TreeGrid的列头） */
        private List<String> columns;
        /** 数据行（TreeGrid的数据） */
        private List<List<String>> dataRows;
        /** 面板列表（Tabs的面板） */
        private List<Map<String, Object>> panels;
        /** 树节点列表（TreeView的节点） */
        private List<Map<String, Object>> nodes;
        /** 样式信息 */
        private AxureStyle style;
        /** 交互事件映射 */
        private List<Map<String, String>> interactions;
        /** 字段类型映射 */
        private Map<String, String> fieldTypes;
        /** 子组件映射结果 */
        private List<ComponentMappingResult> children;
        /** 是否主组件 */
        private boolean primary;
        /** 扩展元数据 */
        private Map<String, Object> metadata;

        public ComponentMappingResult() {
            this.fields = new ArrayList<>();
            this.columns = new ArrayList<>();
            this.dataRows = new ArrayList<>();
            this.panels = new ArrayList<>();
            this.nodes = new ArrayList<>();
            this.interactions = new ArrayList<>();
            this.fieldTypes = new LinkedHashMap<>();
            this.children = new ArrayList<>();
            this.metadata = new LinkedHashMap<>();
        }

        // getters/setters
        public String getComponentType() { return componentType; }
        public void setComponentType(String componentType) { this.componentType = componentType; }
        public String getAxureWidgetType() { return axureWidgetType; }
        public void setAxureWidgetType(String axureWidgetType) { this.axureWidgetType = axureWidgetType; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getCaption() { return caption; }
        public void setCaption(String caption) { this.caption = caption; }
        public List<String> getFields() { return fields; }
        public void setFields(List<String> fields) { this.fields = fields; }
        public List<String> getColumns() { return columns; }
        public void setColumns(List<String> columns) { this.columns = columns; }
        public List<List<String>> getDataRows() { return dataRows; }
        public void setDataRows(List<List<String>> dataRows) { this.dataRows = dataRows; }
        public List<Map<String, Object>> getPanels() { return panels; }
        public void setPanels(List<Map<String, Object>> panels) { this.panels = panels; }
        public List<Map<String, Object>> getNodes() { return nodes; }
        public void setNodes(List<Map<String, Object>> nodes) { this.nodes = nodes; }
        public AxureStyle getStyle() { return style; }
        public void setStyle(AxureStyle style) { this.style = style; }
        public List<Map<String, String>> getInteractions() { return interactions; }
        public void setInteractions(List<Map<String, String>> interactions) { this.interactions = interactions; }
        public Map<String, String> getFieldTypes() { return fieldTypes; }
        public void setFieldTypes(Map<String, String> fieldTypes) { this.fieldTypes = fieldTypes; }
        public List<ComponentMappingResult> getChildren() { return children; }
        public void setChildren(List<ComponentMappingResult> children) { this.children = children; }
        public boolean isPrimary() { return primary; }
        public void setPrimary(boolean primary) { this.primary = primary; }
        public Map<String, Object> getMetadata() { return metadata; }
        public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }

        public boolean isFormField() {
            UiComponentType type = UiComponentType.fromValue(componentType);
            return type != null && type.isFormField();
        }

        public boolean isTableColumn() {
            return UiComponentType.TREEGRID.getValue().equals(componentType) && !columns.isEmpty();
        }
    }

    // ==================== Widget类型映射表（内置默认，可被配置覆盖） ====================

    private static final Map<String, String> WIDGET_TYPE_MAPPING = new LinkedHashMap<>();
    static {
        // 容器类
        WIDGET_TYPE_MAPPING.put("Box", UiComponentType.DIV.getValue());
        WIDGET_TYPE_MAPPING.put("Rectangle", UiComponentType.BLOCK.getValue());
        WIDGET_TYPE_MAPPING.put("Dynamic Panel", UiComponentType.TABS.getValue());
        WIDGET_TYPE_MAPPING.put("Tab Control", UiComponentType.TABS.getValue());
        WIDGET_TYPE_MAPPING.put("Form", UiComponentType.FORMLAYOUT.getValue());
        // 数据展示类
        WIDGET_TYPE_MAPPING.put("Table", UiComponentType.TREEGRID.getValue());
        WIDGET_TYPE_MAPPING.put("Repeater", UiComponentType.TREEGRID.getValue());
        WIDGET_TYPE_MAPPING.put("Tree", UiComponentType.TREEVIEW.getValue());
        WIDGET_TYPE_MAPPING.put("NavTree", UiComponentType.NAV.getValue());
        // 字段类
        WIDGET_TYPE_MAPPING.put("Text Field", UiComponentType.INPUT.getValue());
        WIDGET_TYPE_MAPPING.put("Text Area", UiComponentType.MULTILINES.getValue());
        WIDGET_TYPE_MAPPING.put("Droplist", UiComponentType.COMBOINPUT.getValue());
        WIDGET_TYPE_MAPPING.put("List Box", UiComponentType.LIST.getValue());
        WIDGET_TYPE_MAPPING.put("Checkbox", UiComponentType.CHECKBOX.getValue());
        WIDGET_TYPE_MAPPING.put("Radio Button", UiComponentType.RADIOBOX.getValue());
        WIDGET_TYPE_MAPPING.put("Date Picker", UiComponentType.DATEPICKER.getValue());
        // 基础元素
        WIDGET_TYPE_MAPPING.put("Button", UiComponentType.BUTTON.getValue());
        WIDGET_TYPE_MAPPING.put("Label", UiComponentType.LABEL.getValue());
        WIDGET_TYPE_MAPPING.put("Text", UiComponentType.LABEL.getValue());
        WIDGET_TYPE_MAPPING.put("Image", UiComponentType.IMAGE.getValue());
    }

    /** ★ Figma Container → inferredType → effective widgetType 映射 */
    private static final Map<String, String> FIGMA_INFERRED_TYPE_MAPPING = new LinkedHashMap<>();
    static {
        FIGMA_INFERRED_TYPE_MAPPING.put(UiComponentType.FORMLAYOUT.getValue(), "Form");
        FIGMA_INFERRED_TYPE_MAPPING.put(UiComponentType.TREEGRID.getValue(), "Table");
        FIGMA_INFERRED_TYPE_MAPPING.put(UiComponentType.TREEVIEW.getValue(), "Tree");
        FIGMA_INFERRED_TYPE_MAPPING.put(UiComponentType.TABS.getValue(), "Dynamic Panel");
        FIGMA_INFERRED_TYPE_MAPPING.put(UiComponentType.NAV.getValue(), "NavTree");
    }

    // ==================== Axure inputType → FieldType 映射 ====================

    private static final Map<String, String> FIELD_TYPE_MAPPING = new LinkedHashMap<>();
    static {
        FIELD_TYPE_MAPPING.put("Text Field", "text");
        FIELD_TYPE_MAPPING.put("Text Area", "reason");
        FIELD_TYPE_MAPPING.put("Droplist", "status");
        FIELD_TYPE_MAPPING.put("Checkbox", "boolean");
        FIELD_TYPE_MAPPING.put("Radio Button", "enum");
        FIELD_TYPE_MAPPING.put("Date Picker", "date");
    }

    // ==================== 主组件优先级（高→低） ====================

    private static final List<String> COMPONENT_PRIORITY = Arrays.asList(
        UiComponentType.TREEGRID.getValue(), UiComponentType.FORMLAYOUT.getValue(),
        UiComponentType.TABS.getValue(), UiComponentType.TREEVIEW.getValue(),
        UiComponentType.LIST.getValue(), UiComponentType.GALLERY.getValue()
    );

    // ==================== 映射入口 ====================

    /**
     * 执行Widget→Component映射
     *
     * @param widgets Axure Widget节点列表
     * @return 组件映射结果列表
     */
    public List<ComponentMappingResult> map(List<AxureWidgetNode> widgets) {
        List<ComponentMappingResult> results = new ArrayList<>();
        if (widgets == null || widgets.isEmpty()) {
            return results;
        }

        log.info("[AxureComponentMapper] 开始映射, widgetCount={}", widgets.size());

        for (AxureWidgetNode widget : widgets) {
            ComponentMappingResult result = mapSingle(widget);
            if (result != null) {
                results.add(result);
            }
        }

        // ★ 标记主组件（按优先级选择）
        markPrimaryComponent(results);

        log.info("[AxureComponentMapper] 映射完成: 共{}个组件, 主组件={}",
            results.size(), results.stream().filter(ComponentMappingResult::isPrimary)
                .map(ComponentMappingResult::getComponentType).findFirst().orElse("无"));

        return results;
    }

    // ==================== 有效WidgetType解析（Figma语义推断支持） ====================

    /**
     * ★ 解析有效的widgetType — 处理Figma语义推断结果
     *
     * <p>当widgetType为"Container"时，检查metadata.inferredType，
     * 映射到对应的Axure widgetType（Form/Table/Tree/Dynamic Panel）。
     * 如果无推断结果，返回null（跳过）。</p>
     *
     * <p>当widgetType为"Component"/"Instance"时，检查metadata.inferredWidgetType，
     * 使用推断的widgetType（Text Field/Droplist/Checkbox等）。
     * 如果无推断结果，默认为"Text Field"（通用输入框）。</p>
     *
     * @param widget Widget节点
     * @return 有效的widgetType，null表示跳过
     */
    private String resolveEffectiveWidgetType(AxureWidgetNode widget) {
        String widgetType = widget.getWidgetType();
        if (widgetType == null) return null;

        // ★ Container → 检查Figma语义推断结果
        if ("Container".equals(widgetType)) {
            Object inferredType = widget.getMetadata().get("inferredType");
            if (inferredType != null) {
                String mapped = FIGMA_INFERRED_TYPE_MAPPING.get(inferredType.toString());
                if (mapped != null) {
                    log.debug("[AxureComponentMapper] Container→{} (inferredType={})",
                        mapped, inferredType);
                    return mapped;
                }
                // NAV已映射到NavTree，无需特殊处理
            }
            // Container无推断结果 — 跳过
            return null;
        }

        // ★ Component/Instance → 检查推断的widgetType
        if ("Component".equals(widgetType) || "Instance".equals(widgetType)) {
            Object inferredWidgetType = widget.getMetadata().get("inferredWidgetType");
            if (inferredWidgetType != null) {
                return inferredWidgetType.toString();
            }
            // 无推断结果，默认为Text Field
            return "Text Field";
        }

        // 其他类型直接返回
        return widgetType;
    }

    // ==================== 单Widget映射 ====================

    @SuppressWarnings("unchecked")
    private ComponentMappingResult mapSingle(AxureWidgetNode widget) {
        if (widget == null || widget.getWidgetType() == null) return null;

        // ★ 解析有效widgetType（处理Figma语义推断结果）
        String effectiveWidgetType = resolveEffectiveWidgetType(widget);
        if (effectiveWidgetType == null) {
            log.debug("[AxureComponentMapper] 未识别的Widget类型: {}, 跳过", widget.getWidgetType());
            return null;
        }

        String componentType = WIDGET_TYPE_MAPPING.get(effectiveWidgetType);
        if (componentType == null) {
            log.debug("[AxureComponentMapper] Widget类型 '{}' (effective='{}') 无映射, 跳过",
                widget.getWidgetType(), effectiveWidgetType);
            return null;
        }

        ComponentMappingResult result = new ComponentMappingResult();
        result.setComponentType(componentType);
        result.setAxureWidgetType(effectiveWidgetType);
        result.setName(widget.getName());
        result.setCaption(widget.getName());
        result.setStyle(widget.getStyle());

        // ★ 按组件类型特化处理
        UiComponentType enumType = UiComponentType.fromValue(componentType);
        if (enumType == UiComponentType.TREEGRID) {
            mapTreeGrid(widget, result);
        } else if (enumType == UiComponentType.FORMLAYOUT) {
            mapFormLayout(widget, result);
        } else if (enumType == UiComponentType.TABS) {
            mapTabs(widget, result);
        } else if (enumType == UiComponentType.TREEVIEW) {
            mapTreeView(widget, result);
        } else if (enumType == UiComponentType.NAV) {
            mapNavTree(widget, result);
        }
        // 其他类型（字段类、基础元素）无需特化

        // ★ 映射交互事件
        mapInteractions(widget, result);

        return result;
    }

    // ==================== TreeGrid映射（Table/Repeater） ====================

    @SuppressWarnings("unchecked")
    private void mapTreeGrid(AxureWidgetNode widget, ComponentMappingResult result) {
        Object columns = widget.getMetadata().get("columns");
        Object dataRows = widget.getMetadata().get("dataRows");

        if (columns instanceof List) {
            result.setColumns((List<String>) columns);
            result.getFields().addAll((List<String>) columns); // 列名同时作为字段
        }
        if (dataRows instanceof List) {
            result.setDataRows((List<List<String>>) dataRows);
        }

        result.getMetadata().put("rowCount", widget.getMetadata().get("rowCount"));
        result.getMetadata().put("columnCount", widget.getMetadata().get("columnCount"));

        log.debug("[AxureComponentMapper] TreeGrid映射: columns={}, rows={}",
            result.getColumns().size(), result.getDataRows().size());
    }

    // ==================== FormLayout映射（Form） ====================

    @SuppressWarnings("unchecked")
    private void mapFormLayout(AxureWidgetNode widget, ComponentMappingResult result) {
        Object fieldNames = widget.getMetadata().get("fieldNames");
        Object fieldInfos = widget.getMetadata().get("fieldInfos");
        Object labels = widget.getMetadata().get("labels");

        if (fieldNames instanceof List) {
            result.setFields((List<String>) fieldNames);
        }
        if (labels instanceof List && !((List<String>) labels).isEmpty()) {
            // 若有label，优先使用label作为字段名
            List<String> labelList = (List<String>) labels;
            if (result.getFields().isEmpty() || result.getFields().size() < labelList.size()) {
                result.setFields(labelList);
            }
        }

        // 字段类型映射 — 优先使用 FigmaSemanticInferer 已推断的 fieldType，
        // 其次通过 widgetType 查 FIELD_TYPE_MAPPING，最后回退为 "text"
        if (fieldInfos instanceof List) {
            for (Object infoObj : (List<Object>) fieldInfos) {
                if (infoObj instanceof Map) {
                    Map<String, String> info = (Map<String, String>) infoObj;
                    String fieldName = info.get("name");
                    String widgetType = info.get("widgetType");
                    String inferredFieldType = info.get("fieldType");
                    String fieldType;
                    if (inferredFieldType != null && !inferredFieldType.isEmpty()) {
                        fieldType = inferredFieldType;
                    } else {
                        fieldType = FIELD_TYPE_MAPPING.getOrDefault(widgetType, "text");
                    }
                    result.getFieldTypes().put(fieldName, fieldType);
                }
            }
        }

        result.getMetadata().put("fieldCount", widget.getMetadata().get("fieldCount"));

        log.debug("[AxureComponentMapper] FormLayout映射: fields={}", result.getFields().size());
    }

    // ==================== Tabs映射（Dynamic Panel/Tab Control） ====================

    private void mapTabs(AxureWidgetNode widget, ComponentMappingResult result) {
        int idx = 0;
        for (AxureWidgetNode child : widget.getChildren()) {
            Map<String, Object> panel = new LinkedHashMap<>();
            panel.put("id", "panel_" + idx);
            panel.put("title", child.getName() != null ? child.getName() : "Panel " + idx);
            panel.put("lazyLoad", false);
            result.getPanels().add(panel);
            idx++;
        }
        result.getMetadata().put("panelCount", idx);

        log.debug("[AxureComponentMapper] Tabs映射: panels={}", result.getPanels().size());
    }

    // ==================== TreeView映射（Tree） ====================

    @SuppressWarnings("unchecked")
    private void mapTreeView(AxureWidgetNode widget, ComponentMappingResult result) {
        // 优先复用 FigmaSemanticInferer 已构建的 treeNodes（含递归 nodeCount）
        Object treeNodes = widget.getMetadata().get("treeNodes");
        if (treeNodes instanceof List) {
            result.getNodes().addAll((List<Map<String, Object>>) treeNodes);
        } else {
            buildTreeNodes(widget, result.getNodes(), 0);
        }
        Object nodeCount = widget.getMetadata().get("nodeCount");
        result.getMetadata().put("nodeCount", nodeCount != null ? nodeCount : result.getNodes().size());

        log.debug("[AxureComponentMapper] TreeView映射: nodes={}", result.getNodes().size());
    }

    // ==================== NavTree映射（Navigation） ====================

    @SuppressWarnings("unchecked")
    private void mapNavTree(AxureWidgetNode widget, ComponentMappingResult result) {
        // 复用 FigmaSemanticInferer 已提取的 navItems
        Object navItems = widget.getMetadata().get("navItems");
        if (navItems instanceof List) {
            List<Map<String, Object>> navList = (List<Map<String, Object>>) navItems;
            for (Map<String, Object> item : navList) {
                Map<String, Object> panel = new LinkedHashMap<>();
                panel.put("label", item.get("label"));
                panel.put("id", item.get("id"));
                result.getPanels().add(panel);
            }
        }
        Object navItemCount = widget.getMetadata().get("navItemCount");
        result.getMetadata().put("navItemCount", navItemCount != null ? navItemCount : result.getPanels().size());

        log.debug("[AxureComponentMapper] NavTree映射: items={}", result.getPanels().size());
    }

    @SuppressWarnings("unchecked")
    private void buildTreeNodes(AxureWidgetNode parent, List<Map<String, Object>> nodes, int depth) {
        if (depth > 8) return; // 限制树深度

        for (AxureWidgetNode child : parent.getChildren()) {
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("id", child.getId() != null ? child.getId() : "node_" + nodes.size());
            node.put("text", child.getText() != null ? child.getText() : child.getName());
            node.put("leaf", !child.hasChildren());
            if (child.hasChildren()) {
                List<Map<String, Object>> childNodes = new ArrayList<>();
                buildTreeNodes(child, childNodes, depth + 1);
                node.put("children", childNodes);
            }
            nodes.add(node);
        }
    }

    // ==================== 交互事件映射 ====================

    private void mapInteractions(AxureWidgetNode widget, ComponentMappingResult result) {
        if (widget.getInteractions() == null) return;

        for (AxureInteraction interaction : widget.getInteractions()) {
            String eventType = interaction.getEventType();
            if (eventType == null) continue;

            Map<String, String> mapping = new LinkedHashMap<>();
            mapping.put("axureEvent", eventType);
            mapping.put("action", interaction.getAction());

            // 按组件类型映射到ood事件
            String oodEvent = mapInteractionToOodEvent(eventType, result.getComponentType());
            if (oodEvent != null) {
                mapping.put("oodEvent", oodEvent);
                result.getInteractions().add(mapping);
            }
        }
    }

    private String mapInteractionToOodEvent(String axureEvent, String componentType) {
        UiComponentType enumType = UiComponentType.fromValue(componentType);
        switch (axureEvent) {
            case "OnClick":
                if (enumType == UiComponentType.TREEGRID) return "ROW_CLICK";
                if (enumType == UiComponentType.FORMLAYOUT) return "SAVE";
                if (enumType == UiComponentType.TABS) return "TAB_CHANGE";
                if (enumType == UiComponentType.TREEVIEW) return "NODE_CLICK";
                if (enumType == UiComponentType.BUTTON) return "CLICK";
                break;
            case "OnDoubleClick":
                if (enumType == UiComponentType.TREEGRID) return "DBLCLICK";
                break;
            case "OnValueChanged":
                if (enumType == UiComponentType.FORMLAYOUT) return "FIELD_CHANGE";
                break;
            case "OnSelectionChange":
                if (enumType == UiComponentType.TABS) return "TAB_CHANGE";
                if (enumType == UiComponentType.TREEVIEW) return "SELECT";
                break;
            case "OnItemToggle":
                if (enumType == UiComponentType.TREEVIEW) return "TOGGLE";
                break;
            case "OnPageLoad":
                if (enumType == UiComponentType.TREEGRID) return "RELOAD";
                if (enumType == UiComponentType.FORMLAYOUT) return "FORM_LOAD";
                break;
        }
        return null;
    }

    // ==================== 主组件标记 ====================

    private void markPrimaryComponent(List<ComponentMappingResult> results) {
        for (String priorityType : COMPONENT_PRIORITY) {
            for (ComponentMappingResult result : results) {
                if (priorityType.equals(result.getComponentType())) {
                    result.setPrimary(true);
                    return; // 只标记第一个最高优先级的
                }
            }
        }
        // 若无优先级匹配，标记第一个为主组件
        if (!results.isEmpty() && results.stream().noneMatch(ComponentMappingResult::isPrimary)) {
            results.get(0).setPrimary(true);
        }
    }

    // ==================== 辅助方法 ====================

    /**
     * 获取主组件类型
     */
    public String determinePrimaryComponentType(List<ComponentMappingResult> results) {
        if (results == null || results.isEmpty()) return null;
        return results.stream()
            .filter(ComponentMappingResult::isPrimary)
            .map(ComponentMappingResult::getComponentType)
            .findFirst()
            .orElse(results.get(0).getComponentType());
    }

    /**
     * 从映射结果中提取所有字段（供字段甄别使用）
     */
    public List<String> extractAllFields(List<ComponentMappingResult> results) {
        List<String> allFields = new ArrayList<>();
        if (results == null) return allFields;

        for (ComponentMappingResult result : results) {
            if (!result.getFields().isEmpty()) {
                allFields.addAll(result.getFields());
            } else if (!result.getColumns().isEmpty()) {
                allFields.addAll(result.getColumns());
            }
        }
        return allFields;
    }
}
