package net.ooder.scene.skill.entity.axure;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.ooder.scene.skill.entity.axure.AxureWidgetParser;

/**
 * Axure Widget树解析器 — 从Axure HTML导出包解析Widget层级结构
 *
 * <p>解析策略：</p>
 * <ol>
 *   <li>检测Axure标记（axure/Axure/prototype）</li>
 *   <li>解析HTML DOM → 识别Axure Widget特征</li>
 *   <li>构建AxureWidgetNode树（保留父子关系）</li>
 *   <li>提取样式（font/border/fill/size）</li>
 *   <li>提取交互（OnClick/OnValueChanged/OnSelectionChange）</li>
 * </ol>
 *
 * <p>对齐的Axure Widget类型：Box/Button/TextField/Table/DynamicPanel/Tree等，
 * 详见 widget-mapping-rules.json 的 widgetTypeMapping 配置。</p>
 */
public class AxureWidgetParser {

    private static final Logger log = LoggerFactory.getLogger(AxureWidgetParser.class);

    // ==================== Axure Widget Node 定义 ====================

    /**
     * Axure Widget节点（保留层级结构）
     */
    public static class AxureWidgetNode {
        /** Widget类型（Box/Button/TextField/Table/DynamicPanel/Tree/...） */
        private String widgetType;
        /** Axure组件ID */
        private String id;
        /** Axure组件名称 */
        private String name;
        /** 文本内容 */
        private String text;
        /** 样式信息 */
        private AxureStyle style;
        /** 交互事件列表 */
        private List<AxureInteraction> interactions;
        /** 子Widget列表（Dynamic Panel的states、Table的cells） */
        private List<AxureWidgetNode> children;
        /** 扩展元数据 */
        private Map<String, Object> metadata;
        /** Dynamic Panel状态列表（仅Dynamic Panel类型有值） */
        private List<AxurePanelState> states;

        public AxureWidgetNode() {
            this.children = new ArrayList<>();
            this.interactions = new ArrayList<>();
            this.metadata = new LinkedHashMap<>();
        }

        public AxureWidgetNode(String widgetType, String name, String text) {
            this();
            this.widgetType = widgetType;
            this.name = name;
            this.text = text;
        }

        // getters/setters
        public String getWidgetType() { return widgetType; }
        public void setWidgetType(String widgetType) { this.widgetType = widgetType; }
        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getText() { return text; }
        public void setText(String text) { this.text = text; }
        public AxureStyle getStyle() { return style; }
        public void setStyle(AxureStyle style) { this.style = style; }
        public List<AxureInteraction> getInteractions() { return interactions; }
        public void setInteractions(List<AxureInteraction> interactions) { this.interactions = interactions; }
        public List<AxureWidgetNode> getChildren() { return children; }
        public void setChildren(List<AxureWidgetNode> children) { this.children = children; }
        public Map<String, Object> getMetadata() { return metadata; }
        public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }
        public List<AxurePanelState> getStates() { return states; }
        public void setStates(List<AxurePanelState> states) { this.states = states; }

        public void addChild(AxureWidgetNode child) {
            if (child != null) this.children.add(child);
        }

        public boolean hasChildren() {
            return children != null && !children.isEmpty();
        }
    }

    /**
     * Axure样式信息
     */
    public static class AxureStyle {
        private String fontFamily;
        private Integer fontSize;
        private String fontWeight;
        private String fontColor;
        private String borderColor;
        private Integer borderWidth;
        private String borderStyle;
        private String fillColor;
        private Double fillOpacity;
        private Integer width;
        private Integer height;
        private String textAlign;
        private String padding;
        private String margin;
        private Integer cornerRadius;

        // getters/setters
        public String getFontFamily() { return fontFamily; }
        public void setFontFamily(String fontFamily) { this.fontFamily = fontFamily; }
        public Integer getFontSize() { return fontSize; }
        public void setFontSize(Integer fontSize) { this.fontSize = fontSize; }
        public String getFontWeight() { return fontWeight; }
        public void setFontWeight(String fontWeight) { this.fontWeight = fontWeight; }
        public String getFontColor() { return fontColor; }
        public void setFontColor(String fontColor) { this.fontColor = fontColor; }
        public String getBorderColor() { return borderColor; }
        public void setBorderColor(String borderColor) { this.borderColor = borderColor; }
        public Integer getBorderWidth() { return borderWidth; }
        public void setBorderWidth(Integer borderWidth) { this.borderWidth = borderWidth; }
        public String getBorderStyle() { return borderStyle; }
        public void setBorderStyle(String borderStyle) { this.borderStyle = borderStyle; }
        public String getFillColor() { return fillColor; }
        public void setFillColor(String fillColor) { this.fillColor = fillColor; }
        public Double getFillOpacity() { return fillOpacity; }
        public void setFillOpacity(Double fillOpacity) { this.fillOpacity = fillOpacity; }
        public Integer getWidth() { return width; }
        public void setWidth(Integer width) { this.width = width; }
        public Integer getHeight() { return height; }
        public void setHeight(Integer height) { this.height = height; }
        public String getTextAlign() { return textAlign; }
        public void setTextAlign(String textAlign) { this.textAlign = textAlign; }
        public String getPadding() { return padding; }
        public void setPadding(String padding) { this.padding = padding; }
        public String getMargin() { return margin; }
        public void setMargin(String margin) { this.margin = margin; }
        public Integer getCornerRadius() { return cornerRadius; }
        public void setCornerRadius(Integer cornerRadius) { this.cornerRadius = cornerRadius; }
    }

    /**
     * Axure交互事件
     */
    public static class AxureInteraction {
        /** 事件类型（OnClick/OnValueChanged/OnSelectionChange/OnItemToggle/OnPageLoad） */
        private String eventType;
        /** 目标Widget */
        private String targetWidget;
        /** 动作（SetText/Show/Hide/OpenLink） */
        private String action;
        /** 动作参数 */
        private Map<String, Object> params;

        public AxureInteraction() {
            this.params = new LinkedHashMap<>();
        }

        public AxureInteraction(String eventType, String action) {
            this();
            this.eventType = eventType;
            this.action = action;
        }

        public String getEventType() { return eventType; }
        public void setEventType(String eventType) { this.eventType = eventType; }
        public String getTargetWidget() { return targetWidget; }
        public void setTargetWidget(String targetWidget) { this.targetWidget = targetWidget; }
        public String getAction() { return action; }
        public void setAction(String action) { this.action = action; }
        public Map<String, Object> getParams() { return params; }
        public void setParams(Map<String, Object> params) { this.params = params; }
    }

    /**
     * Axure Dynamic Panel状态（对齐ood Tabs的TabItem）
     */
    public static class AxurePanelState {
        /** 状态名称（如"State1", "默认"） */
        private String stateName;
        /** 状态ID */
        private String stateId;
        /** 状态内的Widget列表 */
        private List<AxureWidgetNode> widgets;
        /** 是否默认显示状态 */
        private boolean isDefault;

        public AxurePanelState() {
            this.widgets = new ArrayList<>();
        }

        // getters/setters
        public String getStateName() { return stateName; }
        public void setStateName(String stateName) { this.stateName = stateName; }
        public String getStateId() { return stateId; }
        public void setStateId(String stateId) { this.stateId = stateId; }
        public List<AxureWidgetNode> getWidgets() { return widgets; }
        public void setWidgets(List<AxureWidgetNode> widgets) { this.widgets = widgets; }
        public boolean isDefault() { return isDefault; }
        public void setDefault(boolean isDefault) { this.isDefault = isDefault; }
    }

    /**
     * ★ 页面Widget树 — 多页面Axure原型分割后的单页结果
     *
     * <p>每个PageWidgetTree对应Axure原型中的一个页面(Page)，
     * 包含页面名称/ID和该页面独立解析出的Widget树。</p>
     */
    public static class PageWidgetTree {
        /** 页面名称（如"首页"、"用户管理"） */
        private String pageName;
        /** 页面ID */
        private String pageId;
        /** 该页面的Widget树 */
        private List<AxureWidgetNode> widgets;
        /** 页面检测来源策略 */
        private String sourceStrategy;

        public PageWidgetTree() {
            this.widgets = new ArrayList<>();
        }

        public PageWidgetTree(String pageName, String pageId, List<AxureWidgetNode> widgets) {
            this.pageName = pageName;
            this.pageId = pageId;
            this.widgets = widgets != null ? widgets : new ArrayList<>();
        }

        // getters/setters
        public String getPageName() { return pageName; }
        public void setPageName(String pageName) { this.pageName = pageName; }
        public String getPageId() { return pageId; }
        public void setPageId(String pageId) { this.pageId = pageId; }
        public List<AxureWidgetNode> getWidgets() { return widgets; }
        public void setWidgets(List<AxureWidgetNode> widgets) { this.widgets = widgets; }
        public String getSourceStrategy() { return sourceStrategy; }
        public void setSourceStrategy(String sourceStrategy) { this.sourceStrategy = sourceStrategy; }
    }

    // ==================== 解析正则 ====================

    private static final Pattern ID_PATTERN = Pattern.compile(
        "id=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern NAME_PATTERN = Pattern.compile(
        "(?:data-name|name)=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern CLASS_PATTERN = Pattern.compile(
        "class=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);

    private static final Pattern FONT_FAMILY_PATTERN = Pattern.compile(
        "font-family:\\s*([^;\"']+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern FONT_SIZE_PATTERN = Pattern.compile(
        "font-size:\\s*(\\d+)px", Pattern.CASE_INSENSITIVE);
    private static final Pattern FONT_WEIGHT_PATTERN = Pattern.compile(
        "font-weight:\\s*(bold|normal|\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern COLOR_PATTERN = Pattern.compile(
        "color:\\s*(#[0-9a-fA-F]{3,6}|rgb\\([^)]+\\))", Pattern.CASE_INSENSITIVE);
    private static final Pattern BACKGROUND_PATTERN = Pattern.compile(
        "background(?:-color)?:\\s*(#[0-9a-fA-F]{3,6}|rgb\\([^)]+\\))", Pattern.CASE_INSENSITIVE);
    private static final Pattern BORDER_PATTERN = Pattern.compile(
        "border:\\s*(\\d+)px\\s+(solid|dashed|dotted)\\s+(#[0-9a-fA-F]{3,6})", Pattern.CASE_INSENSITIVE);
    private static final Pattern WIDTH_PATTERN = Pattern.compile(
        "width:\\s*(\\d+)px", Pattern.CASE_INSENSITIVE);
    private static final Pattern HEIGHT_PATTERN = Pattern.compile(
        "height:\\s*(\\d+)px", Pattern.CASE_INSENSITIVE);
    private static final Pattern TEXT_ALIGN_PATTERN = Pattern.compile(
        "text-align:\\s*(left|center|right)", Pattern.CASE_INSENSITIVE);

    // ==================== 公共解析入口 ====================

    /**
     * 解析Axure HTML导出包，构建Widget节点树
     *
     * @param htmlContent Axure导出的HTML内容
     * @return Widget节点列表（顶层）
     */
    public List<AxureWidgetNode> parse(String htmlContent) {
        List<AxureWidgetNode> widgets = new ArrayList<>();
        if (htmlContent == null || htmlContent.isEmpty()) {
            return widgets;
        }

        log.info("[AxureWidgetParser] 开始解析Axure HTML, contentLength={}", htmlContent.length());

        // ★ Step1: 检测Axure标记
        boolean isAxure = detectAxureMarker(htmlContent);
        if (!isAxure) {
            log.debug("[AxureWidgetParser] 未检测到Axure标记，按普通HTML解析");
        }

        // ★ Step2: 解析Table Widget（Axure常用table展示数据）
        parseTableWidgets(htmlContent, widgets);

        // ★ Step3: 解析Form Widget（含input/select/textarea）
        parseFormWidgets(htmlContent, widgets);

        // ★ Step4: 解析Dynamic Panel / Tab Control（Axure特征div）
        parseDynamicPanelWidgets(htmlContent, widgets);

        // ★ Step5: 解析Tree Widget
        parseTreeWidgets(htmlContent, widgets);

        // ★ Step6: 解析基础Widget（Button/Label/Image）
        parseBasicWidgets(htmlContent, widgets);

        log.info("[AxureWidgetParser] 解析完成: 共{}个顶层Widget", widgets.size());
        return widgets;
    }

    // ==================== 多页面分割解析（Gap-5） ====================

    // 页面分割正则：按优先级尝试3种策略
    private static final Pattern PAGE_BY_DATA_ATTR = Pattern.compile(
        "<div[^>]*data-page(?:-id)?=[\"']([^\"']+)[\"'][^>]*>([\\s\\S]*?)</div>\\s*(?=<div[^>]*data-page|$)",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern PAGE_BY_AXURE_DEFAULT = Pattern.compile(
        "<div[^>]*class=[\"'][^\"']*axure_default[^\"']*[\"'][^>]*id=[\"']([^\"']+)[\"'][^>]*>([\\s\\S]*?)</div>\\s*(?=<div[^>]*class=[\"'][^\"']*axure_default|$)",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern PAGE_BY_IFRAME = Pattern.compile(
        "<iframe[^>]*src=[\"']([^\"']+\\.html)[\"'][^>]*>",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern PAGE_TITLE_BY_ID = Pattern.compile(
        "<div[^>]*id=[\"']([^\"']+)[\"'][^>]*class=[\"'][^\"']*axure_default[^\"']*[\"']",
        Pattern.CASE_INSENSITIVE);

    /**
     * ★ 多页面分割解析 — 将Axure原型HTML按页面(Page)分割后分别解析Widget树
     *
     * <p>分割策略（按优先级尝试）：</p>
     * <ol>
     *   <li>策略1：按 {@code <div data-page-id="xxx">} 或 {@code <div data-page="xxx">} 标记分割</li>
     *   <li>策略2：按 {@code <div class="axure_default" id="page1">} 样式标记分割</li>
     *   <li>策略3：按 {@code <iframe src="xxx.html">} 引用分割（仅提取引用清单，内容需后续加载）</li>
     *   <li>Fallback：无页面标记则返回单个PageWidgetTree（兼容现有单页面行为）</li>
     * </ol>
     *
     * @param htmlContent Axure导出的HTML内容（可能含多页面）
     * @return 页面Widget树列表，每个元素对应一个页面的Widget树
     */
    public List<PageWidgetTree> parsePages(String htmlContent) {
        List<PageWidgetTree> pages = new ArrayList<>();
        if (htmlContent == null || htmlContent.isEmpty()) {
            return pages;
        }

        log.info("[AxureWidgetParser.parsePages] 开始多页面分割解析, contentLength={}", htmlContent.length());

        // ★ 策略1：data-page-id / data-page 属性
        if (trySplitByDataAttr(htmlContent, pages)) {
            log.info("[AxureWidgetParser.parsePages] 策略1命中(data-page属性): {}个页面", pages.size());
            return pages;
        }

        // ★ 策略2：axure_default class + id
        if (trySplitByAxureDefault(htmlContent, pages)) {
            log.info("[AxureWidgetParser.parsePages] 策略2命中(axure_default): {}个页面", pages.size());
            return pages;
        }

        // ★ 策略3：iframe 引用（仅记录引用，不解析内容）
        if (trySplitByIframe(htmlContent, pages)) {
            log.info("[AxureWidgetParser.parsePages] 策略3命中(iframe引用): {}个页面", pages.size());
            return pages;
        }

        // ★ Fallback：无页面标记，按单页面处理（兼容现有行为）
        List<AxureWidgetNode> widgets = parse(htmlContent);
        PageWidgetTree singlePage = new PageWidgetTree(
            "default", "page_default", widgets);
        singlePage.setSourceStrategy("fallback_single");
        pages.add(singlePage);
        log.info("[AxureWidgetParser.parsePages] Fallback单页面模式: {}个Widget", widgets.size());
        return pages;
    }

    /** 策略1：按 data-page-id / data-page 属性分割 */
    private boolean trySplitByDataAttr(String html, List<PageWidgetTree> pages) {
        Matcher m = PAGE_BY_DATA_ATTR.matcher(html);
        boolean matched = false;
        while (m.find()) {
            matched = true;
            String pageId = m.group(1);
            String sectionHtml = m.group(2);
            String pageName = inferPageName(pageId, sectionHtml);
            List<AxureWidgetNode> widgets = parse(sectionHtml);
            PageWidgetTree page = new PageWidgetTree(pageName, pageId, widgets);
            page.setSourceStrategy("data_page_attr");
            pages.add(page);
            log.debug("[parsePages/策略1] 页面分割: id={}, name={}, widgets={}", pageId, pageName, widgets.size());
        }
        return matched;
    }

    /** 策略2：按 axure_default class + id 分割 */
    private boolean trySplitByAxureDefault(String html, List<PageWidgetTree> pages) {
        Matcher m = PAGE_BY_AXURE_DEFAULT.matcher(html);
        boolean matched = false;
        while (m.find()) {
            matched = true;
            String pageId = m.group(1);
            String sectionHtml = m.group(2);
            String pageName = inferPageName(pageId, sectionHtml);
            List<AxureWidgetNode> widgets = parse(sectionHtml);
            PageWidgetTree page = new PageWidgetTree(pageName, pageId, widgets);
            page.setSourceStrategy("axure_default_class");
            pages.add(page);
            log.debug("[parsePages/策略2] 页面分割: id={}, name={}, widgets={}", pageId, pageName, widgets.size());
        }
        return matched;
    }

    /** 策略3：按 iframe 引用分割（仅记录引用清单，实际内容需后续加载） */
    private boolean trySplitByIframe(String html, List<PageWidgetTree> pages) {
        Matcher m = PAGE_BY_IFRAME.matcher(html);
        boolean matched = false;
        while (m.find()) {
            matched = true;
            String src = m.group(1);
            String pageId = src.replaceAll("[^a-zA-Z0-9_]", "_");
            String pageName = inferPageName(pageId, src);
            // iframe策略无法直接解析内容，仅记录引用，Widget列表为空
            PageWidgetTree page = new PageWidgetTree(pageName, pageId, new ArrayList<>());
            page.setSourceStrategy("iframe_ref:" + src);
            pages.add(page);
            log.debug("[parsePages/策略3] iframe引用: src={}, pageId={}", src, pageId);
        }
        return matched;
    }

    /** 推断页面名称：优先从内容中提取标题，否则从pageId生成 */
    private String inferPageName(String pageId, String content) {
        if (content != null && !content.isEmpty()) {
            // 尝试从<h1>/<title>/<div class="page-title">提取
            Pattern titlePattern = Pattern.compile(
                "<(?:h1|title)[^>]*>([^<]{1,50})</(?:h1|title)>",
                Pattern.CASE_INSENSITIVE);
            Matcher tm = titlePattern.matcher(content);
            if (tm.find()) {
                return tm.group(1).trim();
            }
            Pattern pageTitlePattern = Pattern.compile(
                "<div[^>]*class=[\"'][^\"']*page-title[^\"']*[\"'][^>]*>([^<]{1,50})</div>",
                Pattern.CASE_INSENSITIVE);
            Matcher ptm = pageTitlePattern.matcher(content);
            if (ptm.find()) {
                return ptm.group(1).trim();
            }
        }
        // 从pageId生成
        if (pageId != null && !pageId.isEmpty()) {
            String name = pageId.replaceAll("[_-]+", " ").trim();
            if (!name.isEmpty()) {
                return name.substring(0, 1).toUpperCase() + (name.length() > 1 ? name.substring(1) : "");
            }
        }
        return "UnnamedPage";
    }

    // ==================== Axure标记检测 ====================

    private boolean detectAxureMarker(String html) {
        String lowerHtml = html.toLowerCase();
        return lowerHtml.contains("axure") || lowerHtml.contains("axureprototype")
            || lowerHtml.contains("prototype");
    }

    // ==================== Table Widget解析 ====================

    private void parseTableWidgets(String html, List<AxureWidgetNode> widgets) {
        // 匹配<table>...</table>块
        Pattern tablePattern = Pattern.compile(
            "<table[^>]*>([\\s\\S]*?)</table>", Pattern.CASE_INSENSITIVE);
        Matcher m = tablePattern.matcher(html);
        int tableIdx = 0;
        while (m.find()) {
            String tableHtml = m.group(0);
            String innerHtml = m.group(1);

            AxureWidgetNode tableNode = new AxureWidgetNode("Table", "Table_" + tableIdx, "");
            tableNode.setId("table_" + tableIdx);

            // 提取列头
            List<String> columns = extractTableCells(innerHtml, "th");
            if (columns.isEmpty()) {
                // 无th则取第一行tr的td作为列头
                Pattern firstRowPattern = Pattern.compile(
                    "<tr[^>]*>([\\s\\S]*?)</tr>", Pattern.CASE_INSENSITIVE);
                Matcher rowMatcher = firstRowPattern.matcher(innerHtml);
                if (rowMatcher.find()) {
                    columns = extractTableCells(rowMatcher.group(1), "td");
                }
            }
            tableNode.getMetadata().put("columns", columns);

            // 提取数据行
            List<List<String>> dataRows = new ArrayList<>();
            Pattern rowPattern = Pattern.compile(
                "<tr[^>]*>([\\s\\S]*?)</tr>", Pattern.CASE_INSENSITIVE);
            Matcher rowMatcher = rowPattern.matcher(innerHtml);
            int rowIdx = 0;
            while (rowMatcher.find() && rowIdx < 50) { // 限制最多50行
                if (rowIdx > 0 || columns.isEmpty()) { // 跳过表头行（若已作为columns）
                    List<String> cells = extractTableCells(rowMatcher.group(1), "td");
                    if (!cells.isEmpty()) {
                        dataRows.add(cells);
                    }
                }
                rowIdx++;
            }
            tableNode.getMetadata().put("dataRows", dataRows);
            tableNode.getMetadata().put("rowCount", dataRows.size());
            tableNode.getMetadata().put("columnCount", columns.size());

            // 提取样式
            tableNode.setStyle(extractStyle(tableHtml));

            widgets.add(tableNode);
            tableIdx++;
            log.debug("[AxureWidgetParser] 解析Table: columns={}, rows={}",
                columns.size(), dataRows.size());
        }
    }

    private List<String> extractTableCells(String html, String tagName) {
        List<String> cells = new ArrayList<>();
        Pattern cellPattern = Pattern.compile(
            "<" + tagName + "[^>]*>([\\s\\S]*?)</" + tagName + ">", Pattern.CASE_INSENSITIVE);
        Matcher m = cellPattern.matcher(html);
        while (m.find()) {
            String cellText = m.group(1).replaceAll("<[^>]+>", "").trim();
            if (!cellText.isEmpty() && cellText.length() < 50) {
                cells.add(cellText);
            }
        }
        return cells;
    }

    // ==================== Form Widget解析 ====================

    private void parseFormWidgets(String html, List<AxureWidgetNode> widgets) {
        // 检测<form>或含input/select/textarea的区域
        boolean hasForm = html.contains("<form") || html.contains("<input")
            || html.contains("<select") || html.contains("<textarea");

        if (!hasForm) return;

        AxureWidgetNode formNode = new AxureWidgetNode("Form", "Form_0", "");
        formNode.setId("form_0");

        List<String> fieldNames = new ArrayList<>();
        List<Map<String, String>> fieldInfos = new ArrayList<>();

        // 提取input字段
        Pattern inputPattern = Pattern.compile(
            "<input[^>]*(?:name|id|placeholder)=[\"']([^\"']+)[\"'][^>]*>",
            Pattern.CASE_INSENSITIVE);
        Matcher m = inputPattern.matcher(html);
        while (m.find()) {
            String fieldName = m.group(1);
            String inputType = extractAttribute(m.group(0), "type");
            fieldNames.add(fieldName);
            Map<String, String> info = new LinkedHashMap<>();
            info.put("name", fieldName);
            info.put("inputType", inputType != null ? inputType : "text");
            info.put("widgetType", mapInputTypeToWidget(inputType));
            fieldInfos.add(info);
        }

        // 提取select字段
        Pattern selectPattern = Pattern.compile(
            "<select[^>]*(?:name|id)=[\"']([^\"']+)[\"'][^>]*>",
            Pattern.CASE_INSENSITIVE);
        m = selectPattern.matcher(html);
        while (m.find()) {
            String fieldName = m.group(1);
            fieldNames.add(fieldName);
            Map<String, String> info = new LinkedHashMap<>();
            info.put("name", fieldName);
            info.put("inputType", "select");
            info.put("widgetType", "Droplist");
            fieldInfos.add(info);
        }

        // 提取textarea字段
        Pattern textareaPattern = Pattern.compile(
            "<textarea[^>]*(?:name|id)=[\"']([^\"']+)[\"'][^>]*>",
            Pattern.CASE_INSENSITIVE);
        m = textareaPattern.matcher(html);
        while (m.find()) {
            String fieldName = m.group(1);
            fieldNames.add(fieldName);
            Map<String, String> info = new LinkedHashMap<>();
            info.put("name", fieldName);
            info.put("inputType", "textarea");
            info.put("widgetType", "Text Area");
            fieldInfos.add(info);
        }

        // 提取label（关联字段名）
        Pattern labelPattern = Pattern.compile(
            "<label[^>]*>([^<]{1,30})</label>", Pattern.CASE_INSENSITIVE);
        m = labelPattern.matcher(html);
        List<String> labels = new ArrayList<>();
        while (m.find()) {
            labels.add(m.group(1).trim());
        }

        formNode.getMetadata().put("fieldNames", fieldNames);
        formNode.getMetadata().put("fieldInfos", fieldInfos);
        formNode.getMetadata().put("labels", labels);
        formNode.getMetadata().put("fieldCount", fieldNames.size());

        // 为每个字段创建子Widget
        for (Map<String, String> info : fieldInfos) {
            AxureWidgetNode fieldNode = new AxureWidgetNode(
                info.get("widgetType"), info.get("name"), "");
            fieldNode.setId("field_" + info.get("name"));
            formNode.addChild(fieldNode);
        }

        if (!fieldNames.isEmpty()) {
            widgets.add(formNode);
            log.debug("[AxureWidgetParser] 解析Form: fields={}", fieldNames.size());
        }
    }

    private String mapInputTypeToWidget(String inputType) {
        if (inputType == null) return "Text Field";
        switch (inputType.toLowerCase()) {
            case "text": return "Text Field";
            case "password": return "Text Field";
            case "email": return "Text Field";
            case "number": return "Text Field";
            case "checkbox": return "Checkbox";
            case "radio": return "Radio Button";
            case "date": return "Date Picker";
            case "textarea": return "Text Area";
            default: return "Text Field";
        }
    }

    // ==================== Dynamic Panel / Tab Control 解析 ====================

    private void parseDynamicPanelWidgets(String html, List<AxureWidgetNode> widgets) {
        // Axure Dynamic Panel特征：class含dynamic-panel或data-state属性
        Pattern dpPattern = Pattern.compile(
            "<div[^>]*class=[\"'][^\"']*(?:dynamic-panel|dynamicpanel|panel-state)[^\"']*[\"'][^>]*>",
            Pattern.CASE_INSENSITIVE);
        Matcher m = dpPattern.matcher(html);
        int dpIdx = 0;
        while (m.find()) {
            String dpHtml = m.group(0);
            AxureWidgetNode dpNode = new AxureWidgetNode("Dynamic Panel", "DynamicPanel_" + dpIdx, "");
            dpNode.setId("dynamic_panel_" + dpIdx);

            // ★ 深度解析Panel States（3种策略：state class/id、role=tabpanel、data-panel-state）
            List<AxurePanelState> panelStates = extractPanelStates(html.substring(m.end()), dpNode.getId());
            dpNode.setStates(panelStates);

            // 提取states（子div）—— 兼容保留children结构
            Pattern statePattern = Pattern.compile(
                "<div[^>]*class=[\"'][^\"']*(?:state|panel-content)[^\"']*[\"'][^>]*>([\\s\\S]*?)</div>",
                Pattern.CASE_INSENSITIVE);
            Matcher stateMatcher = statePattern.matcher(html.substring(m.end()));
            int stateIdx = 0;
            while (stateMatcher.find() && stateIdx < 10) {
                AxureWidgetNode stateNode = new AxureWidgetNode(
                    "Panel State", "State_" + stateIdx, "");
                stateNode.setId("state_" + stateIdx);
                stateNode.getMetadata().put("stateIndex", stateIdx);
                dpNode.addChild(stateNode);
                stateIdx++;
            }

            dpNode.getMetadata().put("stateCount", stateIdx);
            dpNode.getMetadata().put("panelStateCount", panelStates.size());
            dpNode.setStyle(extractStyle(dpHtml));
            widgets.add(dpNode);
            dpIdx++;
            log.debug("[AxureWidgetParser] 解析DynamicPanel: childrenStates={}, panelStates={}",
                stateIdx, panelStates.size());
        }

        // Tab Control特征：class含tab-control或tabs-container
        Pattern tabPattern = Pattern.compile(
            "<div[^>]*class=[\"'][^\"']*(?:tab-control|tabcontrol|tabs-container)[^\"']*[\"'][^>]*>",
            Pattern.CASE_INSENSITIVE);
        m = tabPattern.matcher(html);
        int tabIdx = 0;
        while (m.find()) {
            String tabHtml = m.group(0);
            AxureWidgetNode tabNode = new AxureWidgetNode("Tab Control", "TabControl_" + tabIdx, "");
            tabNode.setId("tab_control_" + tabIdx);

            // 提取tab项
            Pattern tabItemPattern = Pattern.compile(
                "<div[^>]*class=[\"'][^\"']*(?:tab-item|tab)[^\"']*[\"'][^>]*>([^<]{1,30})</div>",
                Pattern.CASE_INSENSITIVE);
            Matcher itemMatcher = tabItemPattern.matcher(html.substring(m.end()));
            int itemIdx = 0;
            while (itemMatcher.find() && itemIdx < 10) {
                String tabTitle = itemMatcher.group(1).trim();
                AxureWidgetNode itemNode = new AxureWidgetNode("Tab Item", tabTitle, tabTitle);
                itemNode.setId("tab_item_" + itemIdx);
                tabNode.addChild(itemNode);
                itemIdx++;
            }

            tabNode.getMetadata().put("tabCount", itemIdx);
            tabNode.setStyle(extractStyle(tabHtml));
            widgets.add(tabNode);
            tabIdx++;
            log.debug("[AxureWidgetParser] 解析TabControl: tabs={}", itemIdx);
        }
    }

    // ==================== Dynamic Panel State 深度解析 ====================

    /**
     * 从Dynamic Panel HTML中提取状态列表
     * Axure导出的HTML中，Dynamic Panel的状态通常以<div class="axure_default_state">或
     * <div id="...state...">形式存在
     *
     * @param html Dynamic Panel的HTML内容
     * @param widgetId Panel的Widget ID
     * @return 状态列表
     */
    private List<AxurePanelState> extractPanelStates(String html, String widgetId) {
        List<AxurePanelState> states = new ArrayList<>();
        if (html == null || html.isEmpty()) {
            return states;
        }

        // 策略1: 匹配 axure_panel_state 或 state 相关class/id
        Pattern statePattern = Pattern.compile(
            "<div[^>]*(?:class=\"[^\"]*state[^\"]*\"|id=\"([^\"]*state[^\"]*)\")[^>]*>(.*?)</div>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
        Matcher stateMatcher = statePattern.matcher(html);
        int stateIndex = 0;
        while (stateMatcher.find()) {
            String stateId = stateMatcher.group(1) != null ? stateMatcher.group(1) : "state_" + stateIndex;
            String stateContent = stateMatcher.group(2);
            AxurePanelState state = new AxurePanelState();
            state.setStateId(stateId);
            state.setStateName("State" + (stateIndex + 1));
            state.setDefault(stateIndex == 0);
            state.setWidgets(parse(stateContent));  // 递归解析状态内Widget
            states.add(state);
            stateIndex++;
        }

        // 策略2: 如果未找到状态，尝试匹配 role="tabpanel" (Axure 9+导出格式)
        if (states.isEmpty()) {
            Pattern tabPanelPattern = Pattern.compile(
                "<div[^>]*role=[\"']tabpanel[\"'][^>]*>(.*?)</div>",
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
            Matcher tabPanelMatcher = tabPanelPattern.matcher(html);
            stateIndex = 0;
            while (tabPanelMatcher.find()) {
                String stateContent = tabPanelMatcher.group(1);
                AxurePanelState state = new AxurePanelState();
                state.setStateId("tabpanel_" + stateIndex);
                state.setStateName("Tab" + (stateIndex + 1));
                state.setDefault(stateIndex == 0);
                state.setWidgets(parse(stateContent));
                states.add(state);
                stateIndex++;
            }
        }

        // 策略3: 如果仍未找到，尝试匹配 data-panel-state 属性
        if (states.isEmpty()) {
            Pattern dataStatePattern = Pattern.compile(
                "<div[^>]*data-panel-state=[\"']([^\"']+)[\"'][^>]*>(.*?)</div>",
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
            Matcher dataStateMatcher = dataStatePattern.matcher(html);
            stateIndex = 0;
            while (dataStateMatcher.find()) {
                String stateName = dataStateMatcher.group(1);
                String stateContent = dataStateMatcher.group(2);
                AxurePanelState state = new AxurePanelState();
                state.setStateId("data_state_" + stateIndex);
                state.setStateName(stateName);
                state.setDefault(stateIndex == 0);
                state.setWidgets(parse(stateContent));
                states.add(state);
                stateIndex++;
            }
        }

        if (!states.isEmpty()) {
            log.debug("[AxureWidgetParser] PanelState深度解析: widgetId={}, stateCount={}",
                widgetId, states.size());
        }
        return states;
    }

    // ==================== Tree Widget 解析 ====================

    private void parseTreeWidgets(String html, List<AxureWidgetNode> widgets) {
        // Tree特征：class含tree-view/treeview（不匹配裸tree避免tree-children等误匹配）
        Pattern treePattern = Pattern.compile(
            "<(?:ul|div)[^>]*class=[\"'][^\"']*(?:tree-view|treeview)[^\"']*[\"'][^>]*>",
            Pattern.CASE_INSENSITIVE);
        Matcher m = treePattern.matcher(html);
        int treeIdx = 0;
        while (m.find()) {
            String treeHtml = m.group(0);
            AxureWidgetNode treeNode = new AxureWidgetNode("Tree", "Tree_" + treeIdx, "");
            treeNode.setId("tree_" + treeIdx);

            // 提取树节点（li或div）
            Pattern nodePattern = Pattern.compile(
                "<(?:li|div)[^>]*class=[\"'][^\"']*(?:tree-node|node)[^\"']*[\"'][^>]*>([^<]{1,30})",
                Pattern.CASE_INSENSITIVE);
            Matcher nodeMatcher = nodePattern.matcher(html.substring(m.end()));
            int nodeIdx = 0;
            while (nodeMatcher.find() && nodeIdx < 100) {
                String nodeText = nodeMatcher.group(1).trim();
                if (!nodeText.isEmpty()) {
                    AxureWidgetNode childNode = new AxureWidgetNode("Tree Node", nodeText, nodeText);
                    childNode.setId("tree_node_" + nodeIdx);
                    treeNode.addChild(childNode);
                    nodeIdx++;
                }
            }

            treeNode.getMetadata().put("nodeCount", nodeIdx);
            treeNode.setStyle(extractStyle(treeHtml));
            widgets.add(treeNode);
            treeIdx++;
            log.debug("[AxureWidgetParser] 解析Tree: nodes={}", nodeIdx);
        }
    }

    // ==================== 基础Widget解析 ====================

    private void parseBasicWidgets(String html, List<AxureWidgetNode> widgets) {
        // Button
        Pattern buttonPattern = Pattern.compile(
            "<button[^>]*>([^<]{1,30})</button>", Pattern.CASE_INSENSITIVE);
        Matcher m = buttonPattern.matcher(html);
        int btnIdx = 0;
        while (m.find()) {
            String btnText = m.group(1).trim();
            if (!btnText.isEmpty()) {
                AxureWidgetNode btnNode = new AxureWidgetNode("Button", btnText, btnText);
                btnNode.setId("button_" + btnIdx);
                widgets.add(btnNode);
                btnIdx++;
            }
        }

        // Label/Span文本
        Pattern spanPattern = Pattern.compile(
            "<span[^>]*>([^<]{2,30})</span>", Pattern.CASE_INSENSITIVE);
        m = spanPattern.matcher(html);
        int labelIdx = 0;
        while (m.find() && labelIdx < 50) {
            String spanText = m.group(1).trim();
            if (!spanText.isEmpty() && !spanText.matches("^[\\s\\-=_*#•·]+$")) {
                AxureWidgetNode labelNode = new AxureWidgetNode("Label", spanText, spanText);
                labelNode.setId("label_" + labelIdx);
                widgets.add(labelNode);
                labelIdx++;
            }
        }

        // Image
        Pattern imgPattern = Pattern.compile(
            "<img[^>]*src=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
        m = imgPattern.matcher(html);
        int imgIdx = 0;
        while (m.find() && imgIdx < 20) {
            String src = m.group(1);
            AxureWidgetNode imgNode = new AxureWidgetNode("Image", "Image_" + imgIdx, "");
            imgNode.setId("image_" + imgIdx);
            imgNode.getMetadata().put("src", src);
            widgets.add(imgNode);
            imgIdx++;
        }
    }

    // ==================== 样式提取 ====================

    private AxureStyle extractStyle(String html) {
        AxureStyle style = new AxureStyle();
        Matcher m;

        m = FONT_FAMILY_PATTERN.matcher(html);
        if (m.find()) style.setFontFamily(m.group(1).trim());

        m = FONT_SIZE_PATTERN.matcher(html);
        if (m.find()) style.setFontSize(Integer.parseInt(m.group(1)));

        m = FONT_WEIGHT_PATTERN.matcher(html);
        if (m.find()) style.setFontWeight(m.group(1));

        m = COLOR_PATTERN.matcher(html);
        if (m.find()) style.setFontColor(m.group(1));

        m = BACKGROUND_PATTERN.matcher(html);
        if (m.find()) style.setFillColor(m.group(1));

        m = BORDER_PATTERN.matcher(html);
        if (m.find()) {
            style.setBorderWidth(Integer.parseInt(m.group(1)));
            style.setBorderStyle(m.group(2));
            style.setBorderColor(m.group(3));
        }

        m = WIDTH_PATTERN.matcher(html);
        if (m.find()) style.setWidth(Integer.parseInt(m.group(1)));

        m = HEIGHT_PATTERN.matcher(html);
        if (m.find()) style.setHeight(Integer.parseInt(m.group(1)));

        m = TEXT_ALIGN_PATTERN.matcher(html);
        if (m.find()) style.setTextAlign(m.group(1));

        return style;
    }

    // ==================== 辅助方法 ====================

    private String extractAttribute(String html, String attrName) {
        Pattern p = Pattern.compile(attrName + "=[\"']([^\"']*)[\"']", Pattern.CASE_INSENSITIVE);
        Matcher m = p.matcher(html);
        return m.find() ? m.group(1) : null;
    }

    /**
     * 从Widget树中提取所有字段名（兼容现有字段甄别流程）
     */
    @SuppressWarnings("unchecked")
    public List<String> extractFieldNames(List<AxureWidgetNode> widgets) {
        List<String> fields = new ArrayList<>();
        if (widgets == null) return fields;

        for (AxureWidgetNode widget : widgets) {
            if ("Form".equals(widget.getWidgetType())) {
                Object fieldNames = widget.getMetadata().get("fieldNames");
                if (fieldNames instanceof List) {
                    fields.addAll((List<String>) fieldNames);
                }
            } else if ("Table".equals(widget.getWidgetType())) {
                Object columns = widget.getMetadata().get("columns");
                if (columns instanceof List) {
                    fields.addAll((List<String>) columns);
                }
            } else if ("Tree".equals(widget.getWidgetType())) {
                // 树节点文本作为字段
                for (AxureWidgetNode child : widget.getChildren()) {
                    if (child.getText() != null && !child.getText().isEmpty()) {
                        fields.add(child.getText());
                    }
                }
            }
        }
        return fields;
    }
}
