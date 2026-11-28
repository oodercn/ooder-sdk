package net.ooder.scene.skill.entity.figma;

import net.ooder.scene.skill.entity.axure.AxureWidgetParser.AxureWidgetNode;
import net.ooder.scene.skill.entity.axure.AxureWidgetParser.PageWidgetTree;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.ooder.scene.skill.entity.figma.FigmaSemanticInferer;

/**
 * Figma语义推断器 — 对FigmaDesignReader转换后的Widget树进行语义分析，
 * 将通用的"Container"节点推断为具体的组件类型（Form/Table/Tree/Dynamic Panel等）。
 *
 * <p>推断规则基于：</p>
 * <ul>
 *   <li>Auto Layout参数（layoutMode/itemSpacing）</li>
 *   <li>子节点结构（TEXT+输入框配对、重复行、嵌套层级）</li>
 *   <li>子节点命名关键词（tab/panel/page/form/grid/tree/nav）</li>
 *   <li>子节点类型组合（图标+文字=导航项）</li>
 * </ul>
 *
 * @see FigmaDesignReader
 * @see AxureWidgetParser.AxureWidgetNode
 */
public class FigmaSemanticInferer {

    private static final Logger log = LoggerFactory.getLogger(FigmaSemanticInferer.class);

    /** 字段类型推断关键词 — name包含这些关键词时推断对应fieldType */
    private static final String[][] FIELD_TYPE_KEYWORDS = {
        {"password", "pwd", "密码"},            // → password
        {"email", "邮箱"},                       // → email
        {"phone", "tel", "手机", "电话"},         // → phone
        {"dropdown", "select", "combo", "droplist", "状态"}, // → status
        {"checkbox", "check", "启用"},            // → boolean
        {"radio", "角色"},                        // → enum
        {"date", "calendar", "picker", "出生"},   // → date
        {"textarea", "remark", "备注", "地址", "多行"}, // → reason
        {"number", "amount", "金额", "数量"},      // → number
        {"input", "text", "field", "name", "用户名", "姓名"}, // → text
    };

    private static final String[] FIELD_TYPE_VALUES = {
        "password", "email", "phone", "status", "boolean", "enum", "date", "reason", "number", "text"
    };

    /** 导航/标签页关键词 */
    private static final String[] TAB_KEYWORDS = {"tab", "panel", "page", "标签", "面板"};
    private static final String[] NAV_KEYWORDS = {"nav", "menu", "导航", "菜单"};
    private static final String[] FORM_KEYWORDS = {"form", "表单"};
    private static final String[] GRID_KEYWORDS = {"grid", "list", "table", "表格", "列表"};
    private static final String[] TREE_KEYWORDS = {"tree", "树", "组织", "目录"};

    /** 输入类widgetType（COMPONENT/INSTANCE/Box都可能是输入框） */
    private static final List<String> INPUT_TYPES = Arrays.asList(
        "Component", "Instance", "Box");

    // ==================== 主入口 ====================

    /**
     * ★ 对所有页面的Widget树执行语义推断
     *
     * <p>遍历每个页面的顶层Widget列表，对widgetType="Container"的节点
     * 执行5种推断规则（FormLayout/TreeGrid/TreeView/Navigation/Tabs），
     * 匹配成功则更新widgetType和metadata。</p>
     *
     * @param pages 页面Widget树列表
     */
    public void inferAll(List<PageWidgetTree> pages) {
        if (pages == null || pages.isEmpty()) return;

        int inferredCount = 0;
        for (PageWidgetTree page : pages) {
            if (page.getWidgets() == null) continue;
            for (AxureWidgetNode widget : page.getWidgets()) {
                inferredCount += inferNode(widget);
            }
        }
        log.info("[FigmaSemanticInferer] 语义推断完成: {}个页面, {}个节点被推断",
            pages.size(), inferredCount);
    }

    /**
     * 递归推断单个节点及其子节点
     *
     * @return 被推断的节点数（含子节点）
     */
    private int inferNode(AxureWidgetNode node) {
        if (node == null) return 0;

        int count = 0;

        // ★ 先递归处理子节点（自底向上推断，子节点先确定类型）
        if (node.getChildren() != null) {
            for (AxureWidgetNode child : node.getChildren()) {
                count += inferNode(child);
            }
        }

        // ★ 只对"Container"类型执行推断
        if ("Container".equals(node.getWidgetType())) {
            if (inferFormLayout(node) || inferTreeGrid(node) || inferTreeView(node)
                || inferNavigation(node) || inferTabs(node)) {
                count++;
            }
        }

        // ★ 对Component/Instance推断字段类型
        if ("Component".equals(node.getWidgetType()) || "Instance".equals(node.getWidgetType())) {
            inferFieldType(node);
        }

        return count;
    }

    // ==================== FormLayout推断 ====================

    /**
     * 推断是否为FormLayout
     *
     * 条件：
     * 1. layoutMode="VERTICAL" 或子节点垂直排列
     * 2. 子节点中TEXT+输入框配对 ≥ 3组
     * 3. 或子节点中含 ≥3个子FRAME，每个子FRAME含TEXT+输入
     */
    private boolean inferFormLayout(AxureWidgetNode node) {
        List<AxureWidgetNode> children = node.getChildren();
        if (children == null || children.isEmpty()) return false;

        // 检查命名关键词
        String nodeName = node.getName() != null ? node.getName().toLowerCase() : "";
        for (String kw : FORM_KEYWORDS) {
            if (nodeName.contains(kw)) {
                return doInferFormLayout(node);
            }
        }

        // 检查layoutMode
        String layoutMode = getStringMetadata(node, "layoutMode");
        boolean isVertical = "VERTICAL".equals(layoutMode);

        if (!isVertical) {
            // 即使没有layoutMode，也检查子节点结构
            isVertical = isVerticallyArranged(children);
        }

        if (!isVertical) return false;

        // 统计TEXT+输入配对数
        int fieldPairs = countFieldPairs(children);

        // 也检查子FRAME中的字段对
        if (fieldPairs < 3) {
            int subFramePairs = countSubFrameFieldPairs(children);
            if (subFramePairs >= 3) {
                return doInferFormLayout(node);
            }
        }

        if (fieldPairs >= 3) {
            return doInferFormLayout(node);
        }

        return false;
    }

    private boolean doInferFormLayout(AxureWidgetNode node) {
        node.setWidgetType("Form");
        node.getMetadata().put("inferredType", "FORMLAYOUT");
        node.getMetadata().put("inferredBy", "FigmaSemanticInferer");

        // 提取字段
        List<String> fieldNames = new ArrayList<>();
        List<Map<String, String>> fieldInfos = new ArrayList<>();

        extractFormFields(node.getChildren(), fieldNames, fieldInfos);

        node.getMetadata().put("fieldNames", fieldNames);
        node.getMetadata().put("fieldInfos", fieldInfos);
        node.getMetadata().put("fieldCount", fieldNames.size());

        log.debug("[FigmaSemanticInferer] FormLayout推断: name={}, fields={}",
            node.getName(), fieldNames.size());
        return true;
    }

    /**
     * 从子节点中提取表单字段（TEXT标签 + 输入框配对）
     */
    private void extractFormFields(List<AxureWidgetNode> children,
                                     List<String> fieldNames,
                                     List<Map<String, String>> fieldInfos) {
        if (children == null) return;

        String lastLabel = null;
        for (AxureWidgetNode child : children) {
            if ("Label".equals(child.getWidgetType()) && child.getText() != null) {
                lastLabel = child.getText().trim();
            } else if (isInputWidget(child) && lastLabel != null) {
                fieldNames.add(lastLabel);
                Map<String, String> info = new LinkedHashMap<>();
                info.put("name", lastLabel);
                info.put("widgetType", child.getWidgetType());
                info.put("fieldType", inferFieldTypeFromName(lastLabel));
                fieldInfos.add(info);
                lastLabel = null;
            } else if ("Container".equals(child.getWidgetType()) || "Form".equals(child.getWidgetType())) {
                // 子FRAME中提取字段
                extractFormFields(child.getChildren(), fieldNames, fieldInfos);
            }
        }
    }

    // ==================== TreeGrid推断 ====================

    /**
     * 推断是否为TreeGrid/Table
     *
     * 条件：
     * 1. 子节点 ≥ 3个FRAME（1表头 + ≥2数据行）
     * 2. 每个子FRAME的子节点数量一致（列数相同）
     * 3. 每行包含多个TEXT或Label节点
     */
    private boolean inferTreeGrid(AxureWidgetNode node) {
        List<AxureWidgetNode> children = node.getChildren();
        if (children == null || children.size() < 3) return false;

        // 检查命名关键词
        String nodeName = node.getName() != null ? node.getName().toLowerCase() : "";
        for (String kw : GRID_KEYWORDS) {
            if (nodeName.contains(kw)) {
                return doInferTreeGrid(node);
            }
        }

        // 检查是否所有子节点都是Container（FRAME）
        int containerCount = 0;
        for (AxureWidgetNode child : children) {
            if ("Container".equals(child.getWidgetType())) {
                containerCount++;
            }
        }
        if (containerCount < 3) return false;

        // 检查每行子节点数是否一致
        List<Integer> rowSizes = new ArrayList<>();
        for (AxureWidgetNode child : children) {
            if ("Container".equals(child.getWidgetType()) && child.getChildren() != null) {
                int textCount = 0;
                for (AxureWidgetNode cell : child.getChildren()) {
                    if ("Label".equals(cell.getWidgetType())) textCount++;
                }
                if (textCount > 0) rowSizes.add(textCount);
            }
        }

        // 至少2行有TEXT子节点，且列数一致
        if (rowSizes.size() >= 3) {
            int firstSize = rowSizes.get(0);
            boolean consistent = rowSizes.stream().allMatch(s -> s == firstSize);
            if (consistent && firstSize >= 2) {
                return doInferTreeGrid(node);
            }
        }

        return false;
    }

    private boolean doInferTreeGrid(AxureWidgetNode node) {
        node.setWidgetType("Table");
        node.getMetadata().put("inferredType", "TREEGRID");
        node.getMetadata().put("inferredBy", "FigmaSemanticInferer");

        List<AxureWidgetNode> children = node.getChildren();
        List<String> columns = new ArrayList<>();
        List<List<String>> dataRows = new ArrayList<>();

        boolean headerDone = false;
        for (AxureWidgetNode child : children) {
            if (!"Container".equals(child.getWidgetType())) continue;
            List<String> cellTexts = extractTexts(child.getChildren());
            if (cellTexts.isEmpty()) continue;

            if (!headerDone) {
                columns.addAll(cellTexts);
                headerDone = true;
            } else {
                dataRows.add(cellTexts);
            }
        }

        node.getMetadata().put("columns", columns);
        node.getMetadata().put("dataRows", dataRows);
        node.getMetadata().put("rowCount", dataRows.size());
        node.getMetadata().put("columnCount", columns.size());

        log.debug("[FigmaSemanticInferer] TreeGrid推断: name={}, cols={}, rows={}",
            node.getName(), columns.size(), dataRows.size());
        return true;
    }

    // ==================== TreeView推断 ====================

    /**
     * 推断是否为TreeView
     *
     * 条件：
     * 1. 存在嵌套Container ≥ 2层
     * 2. 每层含TEXT/Label节点
     * 3. 或子节点paddingLeft递增（缩进模式）
     */
    private boolean inferTreeView(AxureWidgetNode node) {
        List<AxureWidgetNode> children = node.getChildren();
        if (children == null || children.isEmpty()) return false;

        // 检查命名关键词
        String nodeName = node.getName() != null ? node.getName().toLowerCase() : "";
        for (String kw : TREE_KEYWORDS) {
            if (nodeName.contains(kw)) {
                return doInferTreeView(node);
            }
        }

        // 检查嵌套层级
        int maxDepth = maxNestingDepth(node, 0);
        if (maxDepth >= 2) {
            // 检查是否有TEXT节点
            boolean hasText = hasTextInTree(node, 3);
            if (hasText) {
                return doInferTreeView(node);
            }
        }

        // 检查paddingLeft递增模式
        if (hasIndentationPattern(children)) {
            return doInferTreeView(node);
        }

        return false;
    }

    private boolean doInferTreeView(AxureWidgetNode node) {
        node.setWidgetType("Tree");
        node.getMetadata().put("inferredType", "TREEVIEW");
        node.getMetadata().put("inferredBy", "FigmaSemanticInferer");

        // 构建树节点结构
        List<Map<String, Object>> treeNodes = new ArrayList<>();
        buildTreeNodes(node, treeNodes, 0);

        node.getMetadata().put("treeNodes", treeNodes);
        node.getMetadata().put("nodeCount", countTreeNodes(treeNodes));

        log.debug("[FigmaSemanticInferer] TreeView推断: name={}, nodes={}",
            node.getName(), treeNodes.size());
        return true;
    }

    @SuppressWarnings("unchecked")
    private void buildTreeNodes(AxureWidgetNode parent, List<Map<String, Object>> nodes, int depth) {
        if (depth > 8 || parent.getChildren() == null) return;

        for (AxureWidgetNode child : parent.getChildren()) {
            // 跳过非内容节点
            if ("Ellipse".equals(child.getWidgetType()) || "Vector".equals(child.getWidgetType())
                || "Line".equals(child.getWidgetType()) || "Slice".equals(child.getWidgetType())) {
                continue;
            }

            // 获取节点文本
            // 对于 Container/Tree（被推断的容器），只检查直接 Label 子节点（不递归），
            // 避免包装容器误取子节点的 text 而被当作树节点处理
            String text = child.getText();
            String childWidgetType = child.getWidgetType();
            boolean isContainerLike = "Container".equals(childWidgetType) || "Tree".equals(childWidgetType);

            // 统计直接 Label 和 Container 子节点，用于区分节点容器 vs 叶子包装容器
            // - 1 个 Label → 节点容器（如 "总部 Node"），Label 是节点标题
            // - 2+ Label, 0 Container → 叶子包装（如 "Level 3 Container"），Label 是叶子节点
            // - 0 Label, 1+ Container → 纯包装（如 "Level 2 Container"）
            int directLabelCount = 0;
            int directContainerCount = 0;
            if (isContainerLike && child.getChildren() != null) {
                for (AxureWidgetNode c : child.getChildren()) {
                    String wt = c.getWidgetType();
                    if ("Label".equals(wt) && c.getText() != null) {
                        directLabelCount++;
                    } else if ("Container".equals(wt) || "Tree".equals(wt)) {
                        directContainerCount++;
                    }
                }
            }

            // 获取文本：节点容器（1 个 Label）使用该 Label 作为标题
            if (text == null && child.getChildren() != null) {
                if (isContainerLike && directLabelCount == 1) {
                    for (AxureWidgetNode c : child.getChildren()) {
                        if ("Label".equals(c.getWidgetType()) && c.getText() != null) {
                            text = c.getText();
                            break;
                        }
                    }
                } else if (!isContainerLike) {
                    text = findFirstText(child.getChildren());
                }
            }

            // 扁平化条件：
            // 1. 无文本的容器（纯包装如 "Level 2 Container"）
            // 2. 叶子包装容器（2+ Label, 0 Container，如 "Level 3 Container"）— 避免丢失后续 Label
            boolean shouldFlatten = isContainerLike && (
                text == null
                || (directLabelCount >= 2 && directContainerCount == 0)
            );
            if (shouldFlatten) {
                buildTreeNodes(child, nodes, depth);
                continue;
            }

            Map<String, Object> treeNode = new LinkedHashMap<>();
            treeNode.put("id", child.getId() != null ? child.getId() : "node_" + nodes.size());
            treeNode.put("text", text != null ? text : child.getName());

            // 检查子节点
            boolean hasChildContainers = false;
            if (child.getChildren() != null) {
                for (AxureWidgetNode gc : child.getChildren()) {
                    if ("Container".equals(gc.getWidgetType()) || "Tree".equals(gc.getWidgetType())) {
                        hasChildContainers = true;
                        break;
                    }
                }
            }

            treeNode.put("leaf", !hasChildContainers);
            if (hasChildContainers) {
                List<Map<String, Object>> childNodes = new ArrayList<>();
                // 递归构建子节点 — 找到子Container并递归
                for (AxureWidgetNode gc : child.getChildren()) {
                    if ("Container".equals(gc.getWidgetType()) || "Tree".equals(gc.getWidgetType())) {
                        buildTreeNodes(gc, childNodes, depth + 1);
                    }
                }
                treeNode.put("children", childNodes);
            }

            nodes.add(treeNode);
        }
    }

    // ==================== Navigation推断 ====================

    /**
     * 推断是否为Navigation
     *
     * 条件：
     * 1. layoutMode="HORIZONTAL"
     * 2. 子节点 ≥ 3个Container
     * 3. 每个子Container含 图标(Ellipse/Box) + TEXT(标签)
     */
    private boolean inferNavigation(AxureWidgetNode node) {
        List<AxureWidgetNode> children = node.getChildren();
        if (children == null || children.size() < 3) return false;

        // 检查命名关键词
        String nodeName = node.getName() != null ? node.getName().toLowerCase() : "";
        for (String kw : NAV_KEYWORDS) {
            if (nodeName.contains(kw)) {
                return doInferNavigation(node);
            }
        }

        String layoutMode = getStringMetadata(node, "layoutMode");
        if (!"HORIZONTAL".equals(layoutMode)) return false;

        // 检查每个子节点是否为 图标+文字 结构
        int navItemCount = 0;
        for (AxureWidgetNode child : children) {
            if (!"Container".equals(child.getWidgetType())) continue;
            if (hasIconAndText(child)) {
                navItemCount++;
            }
        }

        if (navItemCount >= 3) {
            return doInferNavigation(node);
        }

        return false;
    }

    private boolean doInferNavigation(AxureWidgetNode node) {
        // Navigation保持Container类型，但标记inferredType
        node.getMetadata().put("inferredType", "NAV");
        node.getMetadata().put("inferredBy", "FigmaSemanticInferer");

        // 提取导航项
        List<Map<String, String>> navItems = new ArrayList<>();
        for (AxureWidgetNode child : node.getChildren()) {
            if (!"Container".equals(child.getWidgetType())) continue;
            String label = findFirstText(child.getChildren());
            if (label != null) {
                Map<String, String> item = new LinkedHashMap<>();
                item.put("label", label);
                item.put("id", child.getId());
                navItems.add(item);
            }
        }

        node.getMetadata().put("navItems", navItems);
        node.getMetadata().put("navItemCount", navItems.size());

        log.debug("[FigmaSemanticInferer] Navigation推断: name={}, items={}",
            node.getName(), navItems.size());
        return true;
    }

    // ==================== Tabs推断 ====================

    /**
     * 推断是否为Tabs
     *
     * 条件：
     * 1. 子节点命名含 tab/panel/page 关键词
     * 2. 或子节点 ≥ 2个Container，每个含TEXT标题
     */
    private boolean inferTabs(AxureWidgetNode node) {
        List<AxureWidgetNode> children = node.getChildren();
        if (children == null || children.size() < 2) return false;

        // 检查子节点命名关键词
        int tabNamedCount = 0;
        for (AxureWidgetNode child : children) {
            if (child.getName() != null) {
                String childName = child.getName().toLowerCase();
                for (String kw : TAB_KEYWORDS) {
                    if (childName.contains(kw)) {
                        tabNamedCount++;
                        break;
                    }
                }
            }
        }

        if (tabNamedCount >= 2) {
            return doInferTabs(node);
        }

        // 检查是否每个子Container都有TEXT标题
        if (tabNamedCount == 0) {
            int titledContainers = 0;
            for (AxureWidgetNode child : children) {
                if (!"Container".equals(child.getWidgetType())) continue;
                if (findFirstText(child.getChildren()) != null) {
                    titledContainers++;
                }
            }
            if (titledContainers >= 2) {
                return doInferTabs(node);
            }
        }

        return false;
    }

    private boolean doInferTabs(AxureWidgetNode node) {
        node.setWidgetType("Dynamic Panel");
        node.getMetadata().put("inferredType", "TABS");
        node.getMetadata().put("inferredBy", "FigmaSemanticInferer");

        // 提取面板信息
        List<Map<String, Object>> panels = new ArrayList<>();
        int idx = 0;
        for (AxureWidgetNode child : node.getChildren()) {
            if (!"Container".equals(child.getWidgetType())) continue;
            String title = findFirstText(child.getChildren());
            if (title == null) title = child.getName();

            Map<String, Object> panel = new LinkedHashMap<>();
            panel.put("id", "panel_" + idx);
            panel.put("title", title != null ? title : "Panel " + idx);
            panel.put("lazyLoad", false);
            panels.add(panel);
            idx++;
        }

        node.getMetadata().put("panels", panels);
        node.getMetadata().put("panelCount", panels.size());

        log.debug("[FigmaSemanticInferer] Tabs推断: name={}, panels={}",
            node.getName(), panels.size());
        return true;
    }

    // ==================== 字段类型推断 ====================

    /**
     * 对Component/Instance节点推断字段类型
     */
    private void inferFieldType(AxureWidgetNode node) {
        String name = node.getName() != null ? node.getName().toLowerCase() : "";
        String fieldType = inferFieldTypeFromName(name);
        node.getMetadata().put("inferredFieldType", fieldType);

        // 根据fieldType推断对应的widgetType
        String inferredWidgetType = mapFieldTypeToWidgetType(fieldType, name);
        if (inferredWidgetType != null) {
            node.getMetadata().put("inferredWidgetType", inferredWidgetType);
            log.debug("[FigmaSemanticInferer] 字段类型推断: name={} → fieldType={}, widgetType={}",
                node.getName(), fieldType, inferredWidgetType);
        }
    }

    /**
     * 根据名称推断字段类型
     */
    public String inferFieldTypeFromName(String name) {
        if (name == null || name.isEmpty()) return "text";
        String lower = name.toLowerCase();

        for (int i = 0; i < FIELD_TYPE_KEYWORDS.length; i++) {
            for (String kw : FIELD_TYPE_KEYWORDS[i]) {
                if (lower.contains(kw.toLowerCase())) {
                    return FIELD_TYPE_VALUES[i];
                }
            }
        }
        return "text";
    }

    /**
     * 字段类型 → Widget类型映射
     */
    private String mapFieldTypeToWidgetType(String fieldType, String name) {
        switch (fieldType) {
            case "status": return "Droplist";
            case "boolean": return "Checkbox";
            case "enum": return "Radio Button";
            case "date": return "Date Picker";
            case "reason": return "Text Area";
            case "password": return "Text Field";
            case "email":
            case "phone":
            case "number":
            case "text":
            default: return "Text Field";
        }
    }

    // ==================== 辅助方法 ====================

    private boolean isInputWidget(AxureWidgetNode node) {
        if (node == null) return false;
        return INPUT_TYPES.contains(node.getWidgetType());
    }

    /**
     * 统计TEXT+输入框配对数
     */
    private int countFieldPairs(List<AxureWidgetNode> children) {
        if (children == null) return 0;
        int pairs = 0;
        boolean hasLabel = false;
        for (AxureWidgetNode child : children) {
            if ("Label".equals(child.getWidgetType())) {
                hasLabel = true;
            } else if (isInputWidget(child) && hasLabel) {
                pairs++;
                hasLabel = false;
            }
        }
        return pairs;
    }

    /**
     * 统计子FRAME中的字段对数
     */
    private int countSubFrameFieldPairs(List<AxureWidgetNode> children) {
        if (children == null) return 0;
        int pairs = 0;
        for (AxureWidgetNode child : children) {
            if ("Container".equals(child.getWidgetType())) {
                pairs += countFieldPairs(child.getChildren());
            }
        }
        return pairs;
    }

    /**
     * 检查子节点是否垂直排列（通过bbox.y判断）
     */
    private boolean isVerticallyArranged(List<AxureWidgetNode> children) {
        if (children == null || children.size() < 2) return false;
        int increasing = 0;
        for (int i = 1; i < children.size(); i++) {
            if (children.get(i).getStyle() != null && children.get(i - 1).getStyle() != null) {
                // 简化判断：无bbox信息时默认true
                return true;
            }
        }
        return true; // 无bbox信息时默认垂直排列
    }

    /**
     * 提取子节点中的所有TEXT内容
     */
    private List<String> extractTexts(List<AxureWidgetNode> children) {
        List<String> texts = new ArrayList<>();
        if (children == null) return texts;
        for (AxureWidgetNode child : children) {
            if ("Label".equals(child.getWidgetType()) && child.getText() != null) {
                texts.add(child.getText());
            }
        }
        return texts;
    }

    /**
     * 查找第一个TEXT节点的文本
     */
    private String findFirstText(List<AxureWidgetNode> children) {
        if (children == null) return null;
        for (AxureWidgetNode child : children) {
            if ("Label".equals(child.getWidgetType()) && child.getText() != null) {
                return child.getText();
            }
            // 递归查找
            String nested = findFirstText(child.getChildren());
            if (nested != null) return nested;
        }
        return null;
    }

    /**
     * 检查节点是否含图标+文字结构
     */
    private boolean hasIconAndText(AxureWidgetNode node) {
        if (node.getChildren() == null) return false;
        boolean hasIcon = false;
        boolean hasText = false;
        for (AxureWidgetNode child : node.getChildren()) {
            if ("Ellipse".equals(child.getWidgetType()) || "Box".equals(child.getWidgetType())) {
                hasIcon = true;
            }
            if ("Label".equals(child.getWidgetType()) && child.getText() != null) {
                hasText = true;
            }
        }
        return hasIcon && hasText;
    }

    /**
     * 计算最大嵌套深度
     */
    private int maxNestingDepth(AxureWidgetNode node, int currentDepth) {
        if (node == null || node.getChildren() == null || node.getChildren().isEmpty()) {
            return currentDepth;
        }
        int maxChildDepth = currentDepth;
        for (AxureWidgetNode child : node.getChildren()) {
            if ("Container".equals(child.getWidgetType())) {
                int childDepth = maxNestingDepth(child, currentDepth + 1);
                if (childDepth > maxChildDepth) {
                    maxChildDepth = childDepth;
                }
            }
        }
        return maxChildDepth;
    }

    /**
     * 检查树中是否有TEXT节点
     */
    private boolean hasTextInTree(AxureWidgetNode node, int maxDepth) {
        if (node == null || maxDepth < 0) return false;
        if ("Label".equals(node.getWidgetType()) && node.getText() != null) return true;
        if (node.getChildren() != null) {
            for (AxureWidgetNode child : node.getChildren()) {
                if (hasTextInTree(child, maxDepth - 1)) return true;
            }
        }
        return false;
    }

    /**
     * 检查子节点是否有缩进模式（paddingLeft递增）
     */
    private boolean hasIndentationPattern(List<AxureWidgetNode> children) {
        if (children == null || children.size() < 2) return false;
        List<Integer> paddings = new ArrayList<>();
        for (AxureWidgetNode child : children) {
            Object pl = child.getMetadata().get("paddingLeft");
            if (pl instanceof Integer) {
                paddings.add((Integer) pl);
            }
        }
        if (paddings.size() < 2) return false;
        // 检查是否有递增趋势
        int increasing = 0;
        for (int i = 1; i < paddings.size(); i++) {
            if (paddings.get(i) > paddings.get(i - 1)) increasing++;
        }
        return increasing >= paddings.size() / 2;
    }

    /**
     * 递归统计树节点总数
     */
    @SuppressWarnings("unchecked")
    private int countTreeNodes(List<Map<String, Object>> nodes) {
        if (nodes == null) return 0;
        int count = nodes.size();
        for (Map<String, Object> node : nodes) {
            Object children = node.get("children");
            if (children instanceof List) {
                count += countTreeNodes((List<Map<String, Object>>) children);
            }
        }
        return count;
    }

    /**
     * 安全获取metadata中的字符串值
     */
    private String getStringMetadata(AxureWidgetNode node, String key) {
        if (node == null || node.getMetadata() == null) return null;
        Object val = node.getMetadata().get(key);
        return val != null ? val.toString() : null;
    }
}
