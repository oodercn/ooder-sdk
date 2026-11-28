package net.ooder.scene.skill.entity.figma;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import net.ooder.scene.skill.entity.axure.AxureWidgetParser;
import net.ooder.scene.skill.entity.axure.AxureWidgetParser.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.ooder.scene.skill.entity.figma.FigmaDesignReader;
import net.ooder.scene.skill.entity.figma.FigmaSemanticInferer;

/**
 * Figma设计文件读取器 — 将Figma设计稿转换为AxureWidgetNode树（项目现有IR）
 *
 * <p>本类是Figma REST API的Java客户端，用于把Figma设计文件解析成与
 * {@link AxureWidgetParser} 一致的中间表示（IR），从而复用项目已有的
 * Widget树处理流水线（字段甄别、组件映射、状态生成等）。</p>
 *
 * <p>核心能力：</p>
 * <ol>
 *   <li>解析Figma URL，提取file_key与node_id（兼容 /design/ 与 /file/ 两种路径）</li>
 *   <li>调用Figma REST API（基于HttpURLConnection，无外部HTTP依赖）</li>
 *   <li>使用fastjson2解析响应JSON</li>
 *   <li>将Figma节点递归映射为AxureWidgetNode树</li>
 *   <li>支持Auto Layout、组件属性、多页面（CANVAS→PageWidgetTree）</li>
 * </ol>
 *
 * <p>鉴权Token获取优先级：</p>
 * <ol>
 *   <li>方法参数显式传入的token</li>
 *   <li>系统属性 {@code figma.token}</li>
 *   <li>环境变量 {@code FIGMA_TOKEN}</li>
 * </ol>
 *
 * <p>当无Token时，可使用 {@link #readFromJson(String)} 从Figma导出的JSON文件读取（降级模式）。</p>
 *
 * @see AxureWidgetParser
 */
public class FigmaDesignReader {

    private static final Logger log = LoggerFactory.getLogger(FigmaDesignReader.class);

    // ==================== 常量定义 ====================

    /** Figma REST API 基础地址 */
    private static final String FIGMA_API_BASE = "https://api.figma.com/v1/files/";

    /** Figma Token 请求头名称 */
    private static final String FIGMA_TOKEN_HEADER = "X-Figma-Token";

    /** HTTP 连接超时（毫秒） */
    private static final int CONNECT_TIMEOUT_MS = 15000;

    /** HTTP 读取超时（毫秒） */
    private static final int READ_TIMEOUT_MS = 60000;

    // ==================== URL 解析正则 ====================

    /**
     * Figma URL正则 — 兼容两种路径形式：
     * <ul>
     *   <li>{@code https://www.figma.com/design/{file_key}/{file_name}?node-id={node_id}}</li>
     *   <li>{@code https://www.figma.com/file/{file_key}/{file_name}?node-id={node_id}}</li>
     * </ul>
     * 捕获组1=路径前缀(design/file)，组2=file_key，组3=可选node-id
     */
    private static final Pattern FIGMA_URL_PATTERN = Pattern.compile(
        "https?://(?:www\\.)?figma\\.com/(design|file)/([a-zA-Z0-9]+)(?:/[^?#]*)?(?:\\?[^#]*node-id=([0-9]+-[0-9]+))?",
        Pattern.CASE_INSENSITIVE);

    /** node-id查询参数正则（用于从query string中单独提取） */
    private static final Pattern NODE_ID_QUERY_PATTERN = Pattern.compile(
        "node-id=([0-9]+-[0-9]+)", Pattern.CASE_INSENSITIVE);

    // ==================== 公共API入口 ====================

    /**
     * ★ 从Figma URL读取设计稿（通过REST API）
     *
     * <p>解析URL提取file_key与node_id，调用Figma REST API获取设计文件JSON，
     * 然后转换为PageWidgetTree列表。每个Figma CANVAS节点对应一个PageWidgetTree。</p>
     *
     * @param figmaUrl Figma设计稿URL
     * @param token    Figma Personal Access Token
     * @return 页面Widget树列表（每个CANVAS一个页面）
     * @throws RuntimeException 当URL非法、Token缺失或API调用失败时抛出
     */
    public List<PageWidgetTree> readFromUrl(String figmaUrl, String token) {
        if (figmaUrl == null || figmaUrl.trim().isEmpty()) {
            throw new RuntimeException("Figma URL不能为空");
        }

        // ★ Step1: 解析URL，提取file_key与node_id
        FigmaUrlParts parts = parseFigmaUrl(figmaUrl);
        log.info("[FigmaDesignReader] URL解析结果: fileKey={}, nodeId={}", parts.fileKey, parts.nodeId);

        // ★ Step2: 解析Token（参数 > 系统属性 > 环境变量）
        String resolvedToken = resolveToken(token);
        if (resolvedToken == null || resolvedToken.trim().isEmpty()) {
            log.warn("[FigmaDesignReader] 未检测到Figma Token（参数/系统属性figma.token/环境变量FIGMA_TOKEN均缺失），"
                + "建议使用 readFromJson(String) 从Figma导出的JSON文件读取");
            throw new RuntimeException("Figma Token缺失：请通过参数传入、设置系统属性figma.token"
                + "或环境变量FIGMA_TOKEN；或使用readFromJson从导出JSON读取");
        }

        // ★ Step3: 调用REST API
        String jsonResponse;
        try {
            jsonResponse = callFigmaApi(parts.fileKey, parts.nodeId, resolvedToken);
        } catch (IOException e) {
            log.error("[FigmaDesignReader] 调用Figma API失败: fileKey={}, nodeId={}, error={}",
                parts.fileKey, parts.nodeId, e.getMessage());
            throw new RuntimeException("调用Figma REST API失败: " + e.getMessage(), e);
        }

        // ★ Step4: 解析JSON为PageWidgetTree列表
        return readFromJson(jsonResponse);
    }

    /**
     * ★ 从Figma URL读取设计稿（自动检测Token）
     *
     * <p>Token获取顺序：系统属性 {@code figma.token} → 环境变量 {@code FIGMA_TOKEN}。</p>
     *
     * @param figmaUrl Figma设计稿URL
     * @return 页面Widget树列表
     */
    public List<PageWidgetTree> readFromUrl(String figmaUrl) {
        return readFromUrl(figmaUrl, null);
    }

    /**
     * ★ 从Figma导出的JSON内容读取设计稿（降级模式，无需API Token）
     *
     * <p>适用于无Figma API访问权限的场景：用户在Figma中手动导出JSON，
     * 再通过本方法解析。解析逻辑与API模式一致。</p>
     *
     * @param jsonContent Figma导出的JSON字符串
     * @return 页面Widget树列表
     * @throws RuntimeException 当JSON解析失败时抛出
     */
    public List<PageWidgetTree> readFromJson(String jsonContent) {
        if (jsonContent == null || jsonContent.trim().isEmpty()) {
            throw new RuntimeException("Figma JSON内容不能为空");
        }

        log.info("[FigmaDesignReader] 开始解析Figma JSON, contentLength={}", jsonContent.length());

        // ★ Step1: 解析JSON
        JSONObject root;
        try {
            root = JSON.parseObject(jsonContent);
        } catch (Exception e) {
            log.error("[FigmaDesignReader] JSON解析失败: {}", e.getMessage());
            throw new RuntimeException("Figma JSON解析失败: " + e.getMessage(), e);
        }

        if (root == null) {
            throw new RuntimeException("Figma JSON解析结果为空");
        }

        // ★ Step2: 检测响应模式 — nodes API响应包含"nodes"字段，file API响应包含"document"字段
        JSONObject document;
        if (root.containsKey("nodes") && root.getJSONObject("nodes") != null) {
            // nodes API响应：{"nodes": {"{nodeId}": {"document": {...}}}}
            JSONObject nodes = root.getJSONObject("nodes");
            // 取第一个node的document
            String firstKey = nodes.keySet().iterator().next();
            JSONObject nodeEntry = nodes.getJSONObject(firstKey);
            document = nodeEntry != null ? nodeEntry.getJSONObject("document") : null;
            log.debug("[FigmaDesignReader] 检测到nodes API响应模式, firstNodeKey={}", firstKey);
        } else if (root.containsKey("document")) {
            // file API响应：{"document": {...}}
            document = root.getJSONObject("document");
            log.debug("[FigmaDesignReader] 检测到file API响应模式");
        } else {
            // 直接当作document处理
            document = root;
            log.debug("[FigmaDesignReader] 直接作为document解析");
        }

        if (document == null) {
            log.warn("[FigmaDesignReader] document字段为空，返回空页面列表");
            return new ArrayList<>();
        }

        // ★ Step3: 递归转换document → PageWidgetTree列表
        List<PageWidgetTree> pages = new ArrayList<>();
        Map<String, Integer> typeStats = new LinkedHashMap<>();
        int totalNodes = 0;

        JSONArray children = document.getJSONArray("children");
        if (children != null) {
            for (int i = 0; i < children.size(); i++) {
                JSONObject canvasNode = children.getJSONObject(i);
                String nodeType = safeGetString(canvasNode, "type");
                if ("CANVAS".equals(nodeType)) {
                    // 每个CANVAS对应一个页面
                    PageWidgetTree page = convertCanvasToPage(canvasNode, typeStats);
                    if (page != null) {
                        pages.add(page);
                    }
                } else {
                    // 非CANVAS顶层节点，也转换为页面（兜底）
                    totalNodes += convertAndCount(canvasNode, typeStats);
                    PageWidgetTree page = new PageWidgetTree();
                    page.setPageName(safeGetString(canvasNode, "name", "UnnamedPage"));
                    page.setPageId(safeGetString(canvasNode, "id", "page_" + i));
                    List<AxureWidgetNode> widgets = new ArrayList<>();
                    AxureWidgetNode widget = convertNode(canvasNode, typeStats);
                    if (widget != null) {
                        widgets.add(widget);
                    }
                    page.setWidgets(widgets);
                    page.setSourceStrategy("figma_json:nested_top");
                    pages.add(page);
                }
            }
        }

        // ★ Step4: 语义推断 — 对Container节点推断Form/Table/Tree/Nav/Tabs
        FigmaSemanticInferer inferer = new FigmaSemanticInferer();
        inferer.inferAll(pages);

        // ★ Step5: 统计日志
        log.info("[FigmaDesignReader] 解析完成: 共{}个页面, 总节点数={}, 按类型分布={}",
            pages.size(), totalNodes + sumStats(typeStats), typeStats);

        return pages;
    }

    /**
     * ★ 便捷方法：将所有页面扁平化为单一Widget列表
     *
     * <p>调用 {@link #readFromUrl(String, String)} 获取多页面结果，
     * 然后将所有页面的Widget合并为单个列表返回。适用于不关心页面边界的场景。</p>
     *
     * @param figmaUrl Figma设计稿URL
     * @param token    Figma Token
     * @return 所有页面Widget的扁平列表
     */
    public List<AxureWidgetNode> readAllWidgets(String figmaUrl, String token) {
        List<PageWidgetTree> pages = readFromUrl(figmaUrl, token);
        List<AxureWidgetNode> allWidgets = new ArrayList<>();
        for (PageWidgetTree page : pages) {
            if (page.getWidgets() != null) {
                allWidgets.addAll(page.getWidgets());
            }
        }
        log.info("[FigmaDesignReader] 扁平化完成: {}个页面 → {}个顶层Widget", pages.size(), allWidgets.size());
        return allWidgets;
    }

    // ==================== URL 解析 ====================

    /**
     * 解析Figma URL，提取file_key与node_id
     *
     * <p>支持两种URL格式：</p>
     * <ul>
     *   <li>{@code https://www.figma.com/design/{file_key}/{file_name}?node-id={node_id}}</li>
     *   <li>{@code https://www.figma.com/file/{file_key}/{file_name}?node-id={node_id}}</li>
     * </ul>
     *
     * <p>注意：URL中node-id使用 {@code -} 分隔（如 {@code 1-2}），
     * 但Figma API使用 {@code :} 分隔（如 {@code 1:2}），本方法会自动转换。</p>
     *
     * @param figmaUrl Figma URL
     * @return 解析结果（file_key与node_id）
     * @throws RuntimeException 当URL格式非法时抛出
     */
    private FigmaUrlParts parseFigmaUrl(String figmaUrl) {
        Matcher m = FIGMA_URL_PATTERN.matcher(figmaUrl);
        if (!m.find()) {
            throw new RuntimeException("非法的Figma URL格式: " + figmaUrl
                + "（应为 https://www.figma.com/design/{file_key}/{name}?node-id={node_id}）");
        }

        String fileKey = m.group(2);
        String nodeIdFromUrl = m.group(3);

        // 如果正则未捕获node-id（可能query参数顺序不同），再用专用正则尝试
        if (nodeIdFromUrl == null) {
            Matcher qm = NODE_ID_QUERY_PATTERN.matcher(figmaUrl);
            if (qm.find()) {
                nodeIdFromUrl = qm.group(1);
            }
        }

        // URL中的node-id使用"-"分隔，API需要":"分隔
        String nodeId = null;
        if (nodeIdFromUrl != null) {
            nodeId = nodeIdFromUrl.replace("-", ":");
        }

        return new FigmaUrlParts(fileKey, nodeId);
    }

    /**
     * 解析Token：参数 > 系统属性 > 环境变量
     */
    private String resolveToken(String explicitToken) {
        if (explicitToken != null && !explicitToken.trim().isEmpty()) {
            return explicitToken.trim();
        }
        // 系统属性 figma.token
        String sysProp = System.getProperty("figma.token");
        if (sysProp != null && !sysProp.trim().isEmpty()) {
            log.debug("[FigmaDesignReader] Token来源: 系统属性 figma.token");
            return sysProp.trim();
        }
        // 环境变量 FIGMA_TOKEN
        String envVar = System.getenv("FIGMA_TOKEN");
        if (envVar != null && !envVar.trim().isEmpty()) {
            log.debug("[FigmaDesignReader] Token来源: 环境变量 FIGMA_TOKEN");
            return envVar.trim();
        }
        return null;
    }

    // ==================== REST API 调用 ====================

    /**
     * 调用Figma REST API
     *
     * <p>根据是否有node_id选择端点：</p>
     * <ul>
     *   <li>有node_id：{@code GET /v1/files/{file_key}/nodes?ids={node_id}}（仅请求指定节点）</li>
     *   <li>无node_id：{@code GET /v1/files/{file_key}}（请求整个文件）</li>
     * </ul>
     *
     * @param fileKey Figma文件key
     * @param nodeId  节点ID（可为null，表示获取整个文件）
     * @param token   Figma Token
     * @return API响应JSON字符串
     * @throws IOException 当网络/IO错误时抛出
     */
    private String callFigmaApi(String fileKey, String nodeId, String token) throws IOException {
        String apiUrl;
        if (nodeId != null && !nodeId.trim().isEmpty()) {
            apiUrl = FIGMA_API_BASE + fileKey + "/nodes?ids=" + nodeId;
            log.info("[FigmaDesignReader] 调用Figma nodes API: fileKey={}, nodeId={}", fileKey, nodeId);
        } else {
            apiUrl = FIGMA_API_BASE + fileKey;
            log.info("[FigmaDesignReader] 调用Figma file API: fileKey={}", fileKey);
        }

        HttpURLConnection conn = null;
        try {
            URL url = new URL(apiUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setRequestProperty(FIGMA_TOKEN_HEADER, token);
            conn.setRequestProperty("Accept", "application/json");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setDoInput(true);
            conn.setDoOutput(false);

            int responseCode = conn.getResponseCode();
            log.debug("[FigmaDesignReader] API响应码: {}", responseCode);

            if (responseCode != HttpURLConnection.HTTP_OK) {
                String errorBody = readStream(conn.getErrorStream());
                throw new IOException("Figma API返回错误状态码 " + responseCode
                    + ": " + truncate(errorBody, 500));
            }

            return readStream(conn.getInputStream());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /**
     * 读取输入流为字符串
     */
    private String readStream(InputStream is) throws IOException {
        if (is == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
            new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }

    /**
     * 截断字符串到指定长度（用于日志/错误信息）
     */
    private String truncate(String s, int maxLen) {
        if (s == null) return "";
        return s.length() <= maxLen ? s : s.substring(0, maxLen) + "...(truncated)";
    }

    // ==================== CANVAS → PageWidgetTree 转换 ====================

    /**
     * 将Figma CANVAS节点转换为PageWidgetTree
     *
     * <p>Figma中每个CANVAS代表一个页面（Page），其children为页面内的顶层Frame/Group等。</p>
     *
     * @param canvasNode Figma CANVAS节点JSON
     * @param typeStats  类型统计Map（累计）
     * @return PageWidgetTree
     */
    private PageWidgetTree convertCanvasToPage(JSONObject canvasNode, Map<String, Integer> typeStats) {
        if (canvasNode == null) return null;

        String pageName = safeGetString(canvasNode, "name", "UnnamedPage");
        String pageId = safeGetString(canvasNode, "id", "canvas_" + System.identityHashCode(canvasNode));

        PageWidgetTree page = new PageWidgetTree();
        page.setPageName(pageName);
        page.setPageId(pageId);
        page.setSourceStrategy("figma_api:canvas");

        List<AxureWidgetNode> widgets = new ArrayList<>();
        JSONArray children = canvasNode.getJSONArray("children");
        if (children != null) {
            for (int i = 0; i < children.size(); i++) {
                JSONObject child = children.getJSONObject(i);
                AxureWidgetNode widget = convertNode(child, typeStats);
                if (widget != null) {
                    widgets.add(widget);
                }
            }
        }
        page.setWidgets(widgets);

        log.debug("[FigmaDesignReader] CANVAS转页面: name={}, id={}, widgets={}",
            pageName, pageId, widgets.size());
        return page;
    }

    // ==================== Figma节点 → AxureWidgetNode 转换 ====================

    /**
     * ★ 递归将Figma节点转换为AxureWidgetNode
     *
     * <p>Figma节点类型映射规则：</p>
     * <ul>
     *   <li>DOCUMENT → 跳过（根节点，由上层处理）</li>
     *   <li>CANVAS → 由上层convertCanvasToPage处理，本方法返回null</li>
     *   <li>FRAME / GROUP / BOOLEAN_OPERATION → "Container"</li>
     *   <li>TEXT → "Label"</li>
     *   <li>RECTANGLE → "Box"</li>
     *   <li>COMPONENT → "Component"</li>
     *   <li>INSTANCE → "Instance"</li>
     *   <li>TABLE → "Table"</li>
     *   <li>TABLE_CELL → "TableCell"</li>
     *   <li>LINE → "Line"</li>
     *   <li>ELLIPSE → "Ellipse"</li>
     *   <li>VECTOR → "Vector"</li>
     *   <li>SLICE → "Slice"</li>
     * </ul>
     *
     * @param figmaNode Figma节点JSON
     * @param typeStats 类型统计Map（累计）
     * @return AxureWidgetNode，或null（DOCUMENT/CANVAS等跳过类型）
     */
    private AxureWidgetNode convertNode(JSONObject figmaNode, Map<String, Integer> typeStats) {
        if (figmaNode == null) return null;

        String nodeType = safeGetString(figmaNode, "type");
        String nodeId = safeGetString(figmaNode, "id");
        String nodeName = safeGetString(figmaNode, "name");

        // 累计类型统计
        if (nodeType != null) {
            typeStats.merge(nodeType, 1, Integer::sum);
        }

        // DOCUMENT/CANVAS由上层处理，跳过
        if ("DOCUMENT".equals(nodeType) || "CANVAS".equals(nodeType)) {
            return null;
        }

        // 映射Figma类型 → Axure widgetType
        String widgetType = mapFigmaTypeToWidgetType(nodeType);
        if (widgetType == null) {
            log.debug("[FigmaDesignReader] 未识别的Figma节点类型: type={}, name={}, 跳过", nodeType, nodeName);
            return null;
        }

        // 创建AxureWidgetNode
        AxureWidgetNode widget = new AxureWidgetNode();
        widget.setWidgetType(widgetType);
        widget.setId(nodeId);
        widget.setName(nodeName);

        // ★ TEXT节点提取文本内容
        if ("TEXT".equals(nodeType)) {
            String characters = safeGetString(figmaNode, "characters");
            widget.setText(characters);
            if (characters != null && !characters.isEmpty()) {
                widget.setName(characters.length() > 30 ? characters.substring(0, 30) : characters);
            }
        }

        // ★ 提取样式
        AxureStyle style = extractStyle(figmaNode);
        widget.setStyle(style);
        log.debug("[FigmaDesignReader] 样式提取: id={}, type={}, fillColor={}, borderColor={}, size={}x{}",
            nodeId, widgetType, style.getFillColor(), style.getBorderColor(),
            style.getWidth(), style.getHeight());

        // ★ 提取Auto Layout元数据
        extractAutoLayout(figmaNode, widget.getMetadata());

        // ★ 组件属性（COMPONENT/INSTANCE）
        if ("COMPONENT".equals(nodeType) || "INSTANCE".equals(nodeType)) {
            extractComponentProperties(figmaNode, widget.getMetadata());
        }

        // ★ 递归处理子节点
        JSONArray children = figmaNode.getJSONArray("children");
        if (children != null && children.size() > 0) {
            for (int i = 0; i < children.size(); i++) {
                JSONObject child = children.getJSONObject(i);
                AxureWidgetNode childWidget = convertNode(child, typeStats);
                if (childWidget != null) {
                    widget.addChild(childWidget);
                }
            }
        }

        return widget;
    }

    /**
     * Figma节点类型 → Axure widgetType 映射
     *
     * @param figmaType Figma节点type字段
     * @return 对应的widgetType，null表示跳过
     */
    private String mapFigmaTypeToWidgetType(String figmaType) {
        if (figmaType == null) return null;
        switch (figmaType) {
            case "FRAME":
            case "GROUP":
            case "BOOLEAN_OPERATION":
                return "Container";
            case "TEXT":
                return "Label";
            case "RECTANGLE":
                return "Box";
            case "COMPONENT":
                return "Component";
            case "INSTANCE":
                return "Instance";
            case "TABLE":
                return "Table";
            case "TABLE_CELL":
                return "TableCell";
            case "LINE":
                return "Line";
            case "ELLIPSE":
                return "Ellipse";
            case "VECTOR":
                return "Vector";
            case "SLICE":
                return "Slice";
            // DOCUMENT/CANVAS由上层处理，返回null表示跳过
            case "DOCUMENT":
            case "CANVAS":
                return null;
            default:
                // 未识别类型，默认为Container
                log.debug("[FigmaDesignReader] 未识别的Figma类型默认映射为Container: {}", figmaType);
                return "Container";
        }
    }

    // ==================== 样式提取（Figma → AxureStyle） ====================

    /**
     * ★ 从Figma节点提取样式信息
     *
     * <p>提取规则：</p>
     * <ul>
     *   <li>fills[0] (type=SOLID): color {r,g,b} (0-1 float) → hex fillColor</li>
     *   <li>fills[0].opacity → fillOpacity</li>
     *   <li>strokes[0] (type=SOLID): → borderColor</li>
     *   <li>strokeWeight → borderWidth</li>
     *   <li>cornerRadius → cornerRadius</li>
     *   <li>absoluteBoundingBox.width/height → width/height</li>
     *   <li>style.fontFamily → fontFamily</li>
     *   <li>style.fontSize → fontSize</li>
     *   <li>style.fontWeight → fontWeight (400→normal, 700→bold)</li>
     *   <li>style.textAlignHorizontal → textAlign</li>
     * </ul>
     *
     * @param figmaNode Figma节点JSON
     * @return AxureStyle样式对象
     */
    private AxureStyle extractStyle(JSONObject figmaNode) {
        AxureStyle style = new AxureStyle();

        // ★ 填充色：fills数组第一个SOLID类型
        JSONArray fills = figmaNode.getJSONArray("fills");
        if (fills != null && fills.size() > 0) {
            JSONObject fill = fills.getJSONObject(0);
            String fillType = safeGetString(fill, "type");
            if ("SOLID".equals(fillType)) {
                JSONObject color = fill.getJSONObject("color");
                if (color != null) {
                    double r = color.getDoubleValue("r");
                    double g = color.getDoubleValue("g");
                    double b = color.getDoubleValue("b");
                    style.setFillColor(rgbToHex(r, g, b));
                }
                // fill自身opacity
                Double fillOpacity = getDoubleOrNull(fill, "opacity");
                if (fillOpacity != null) {
                    style.setFillOpacity(fillOpacity);
                }
            }
        }

        // ★ 描边：strokes数组第一个SOLID类型
        JSONArray strokes = figmaNode.getJSONArray("strokes");
        if (strokes != null && strokes.size() > 0) {
            JSONObject stroke = strokes.getJSONObject(0);
            String strokeType = safeGetString(stroke, "type");
            if ("SOLID".equals(strokeType)) {
                JSONObject color = stroke.getJSONObject("color");
                if (color != null) {
                    double r = color.getDoubleValue("r");
                    double g = color.getDoubleValue("g");
                    double b = color.getDoubleValue("b");
                    style.setBorderColor(rgbToHex(r, g, b));
                }
            }
        }

        // ★ 描边宽度
        Integer strokeWeight = getIntegerOrNull(figmaNode, "strokeWeight");
        if (strokeWeight != null) {
            style.setBorderWidth(strokeWeight);
            // Figma默认描边样式为solid
            if (style.getBorderStyle() == null) {
                style.setBorderStyle("solid");
            }
        }

        // ★ 圆角
        Integer cornerRadius = getIntegerOrNull(figmaNode, "cornerRadius");
        if (cornerRadius != null) {
            style.setCornerRadius(cornerRadius);
        }

        // ★ 尺寸：absoluteBoundingBox
        JSONObject bbox = figmaNode.getJSONObject("absoluteBoundingBox");
        if (bbox != null) {
            Integer width = getIntegerOrNull(bbox, "width");
            Integer height = getIntegerOrNull(bbox, "height");
            if (width != null) style.setWidth(width);
            if (height != null) style.setHeight(height);
        }

        // ★ 字体样式：style子对象
        JSONObject styleNode = figmaNode.getJSONObject("style");
        if (styleNode != null) {
            String fontFamily = safeGetString(styleNode, "fontFamily");
            if (fontFamily != null) {
                style.setFontFamily(fontFamily);
            }

            Integer fontSize = getIntegerOrNull(styleNode, "fontSize");
            if (fontSize != null) {
                style.setFontSize(fontSize);
            }

            // fontWeight: 数值或字符串，映射 400→normal, 700→bold
            Object fontWeightObj = styleNode.get("fontWeight");
            if (fontWeightObj != null) {
                String fontWeight = mapFontWeight(fontWeightObj.toString());
                style.setFontWeight(fontWeight);
            }

            // 文本对齐
            String textAlignH = safeGetString(styleNode, "textAlignHorizontal");
            if (textAlignH != null) {
                style.setTextAlign(textAlignH.toLowerCase());
            }
        }

        return style;
    }

    /**
     * 字重映射：400→normal, 700→bold，其他保持原值
     */
    private String mapFontWeight(String fontWeight) {
        if (fontWeight == null) return null;
        switch (fontWeight) {
            case "400":
                return "normal";
            case "700":
                return "bold";
            default:
                return fontWeight;
        }
    }

    /**
     * Figma RGB (0-1 float) → hex字符串
     *
     * @param r 红色分量 (0-1)
     * @param g 绿色分量 (0-1)
     * @param b 蓝色分量 (0-1)
     * @return 形如 "#FF00AA" 的hex字符串
     */
    private static String rgbToHex(double r, double g, double b) {
        int ri = Math.min(255, Math.max(0, (int) Math.round(r * 255)));
        int gi = Math.min(255, Math.max(0, (int) Math.round(g * 255)));
        int bi = Math.min(255, Math.max(0, (int) Math.round(b * 255)));
        return String.format("#%02X%02X%02X", ri, gi, bi);
    }

    // ==================== Auto Layout 提取 ====================

    /**
     * ★ 提取Auto Layout参数到node.metadata
     *
     * <p>提取以下字段（存在时）：</p>
     * <ul>
     *   <li>layoutMode (HORIZONTAL/VERTICAL/NONE)</li>
     *   <li>itemSpacing</li>
     *   <li>paddingLeft / paddingRight / paddingTop / paddingBottom</li>
     *   <li>primaryAxisAlignItems (MIN/CENTER/MAX/SPACE_BETWEEN)</li>
     *   <li>counterAxisAlignItems (MIN/CENTER/MAX)</li>
     *   <li>layoutGrow</li>
     *   <li>layoutAlign</li>
     * </ul>
     *
     * @param figmaNode Figma节点JSON
     * @param metadata  目标metadata Map
     */
    private void extractAutoLayout(JSONObject figmaNode, Map<String, Object> metadata) {
        if (figmaNode == null || metadata == null) return;

        // layoutMode
        String layoutMode = safeGetString(figmaNode, "layoutMode");
        if (layoutMode != null && !"NONE".equals(layoutMode)) {
            metadata.put("layoutMode", layoutMode);
        }

        // itemSpacing
        Integer itemSpacing = getIntegerOrNull(figmaNode, "itemSpacing");
        if (itemSpacing != null) {
            metadata.put("itemSpacing", itemSpacing);
        }

        // padding（四个方向）
        Integer paddingLeft = getIntegerOrNull(figmaNode, "paddingLeft");
        if (paddingLeft != null) metadata.put("paddingLeft", paddingLeft);
        Integer paddingRight = getIntegerOrNull(figmaNode, "paddingRight");
        if (paddingRight != null) metadata.put("paddingRight", paddingRight);
        Integer paddingTop = getIntegerOrNull(figmaNode, "paddingTop");
        if (paddingTop != null) metadata.put("paddingTop", paddingTop);
        Integer paddingBottom = getIntegerOrNull(figmaNode, "paddingBottom");
        if (paddingBottom != null) metadata.put("paddingBottom", paddingBottom);

        // 主轴对齐
        String primaryAxisAlign = safeGetString(figmaNode, "primaryAxisAlignItems");
        if (primaryAxisAlign != null) {
            metadata.put("primaryAxisAlignItems", primaryAxisAlign);
        }

        // 交叉轴对齐
        String counterAxisAlign = safeGetString(figmaNode, "counterAxisAlignItems");
        if (counterAxisAlign != null) {
            metadata.put("counterAxisAlignItems", counterAxisAlign);
        }

        // layoutGrow
        Integer layoutGrow = getIntegerOrNull(figmaNode, "layoutGrow");
        if (layoutGrow != null && layoutGrow != 0) {
            metadata.put("layoutGrow", layoutGrow);
        }

        // layoutAlign
        String layoutAlign = safeGetString(figmaNode, "layoutAlign");
        if (layoutAlign != null && !"INHERIT".equals(layoutAlign)) {
            metadata.put("layoutAlign", layoutAlign);
        }
    }

    // ==================== 组件属性提取 ====================

    /**
     * ★ 提取组件属性（COMPONENT/INSTANCE节点）
     *
     * <p>提取以下信息到metadata：</p>
     * <ul>
     *   <li>componentPropertyDefinitions → metadata.componentProperties</li>
     *   <li>componentId → metadata.componentId</li>
     * </ul>
     *
     * @param figmaNode Figma节点JSON
     * @param metadata  目标metadata Map
     */
    private void extractComponentProperties(JSONObject figmaNode, Map<String, Object> metadata) {
        if (figmaNode == null || metadata == null) return;

        // componentPropertyDefinitions（仅COMPONENT节点有）
        JSONObject propDefs = figmaNode.getJSONObject("componentPropertyDefinitions");
        if (propDefs != null && !propDefs.isEmpty()) {
            // 转为普通Map存入metadata
            Map<String, Object> propsMap = new LinkedHashMap<>();
            for (String key : propDefs.keySet()) {
                propsMap.put(key, propDefs.get(key));
            }
            metadata.put("componentProperties", propsMap);
        }

        // componentId（INSTANCE节点引用的组件ID）
        String componentId = safeGetString(figmaNode, "componentId");
        if (componentId != null) {
            metadata.put("componentId", componentId);
        }
    }

    // ==================== 辅助方法 ====================

    /**
     * 安全获取字符串字段（返回null表示不存在）
     */
    private String safeGetString(JSONObject obj, String key) {
        if (obj == null || key == null) return null;
        String val = obj.getString(key);
        return val;
    }

    /**
     * 安全获取字符串字段，带默认值
     */
    private String safeGetString(JSONObject obj, String key, String defaultValue) {
        String val = safeGetString(obj, key);
        return (val == null || val.isEmpty()) ? defaultValue : val;
    }

    /**
     * 安全获取Integer字段（返回null表示不存在）
     */
    private Integer getIntegerOrNull(JSONObject obj, String key) {
        if (obj == null || key == null) return null;
        Integer val = obj.getInteger(key);
        return val;
    }

    /**
     * 安全获取Double字段（返回null表示不存在）
     */
    private Double getDoubleOrNull(JSONObject obj, String key) {
        if (obj == null || key == null) return null;
        Double val = obj.getDouble(key);
        return val;
    }

    /**
     * 转换单个节点并返回其子树节点总数（用于顶层非CANVAS节点的统计）
     */
    private int convertAndCount(JSONObject figmaNode, Map<String, Integer> typeStats) {
        AxureWidgetNode widget = convertNode(figmaNode, typeStats);
        return widget != null ? countNodes(widget) : 0;
    }

    /**
     * 统计一棵Widget树的节点总数
     */
    private int countNodes(AxureWidgetNode node) {
        if (node == null) return 0;
        int count = 1;
        if (node.getChildren() != null) {
            for (AxureWidgetNode child : node.getChildren()) {
                count += countNodes(child);
            }
        }
        return count;
    }

    /**
     * 累加类型统计Map中的所有值
     */
    private int sumStats(Map<String, Integer> typeStats) {
        int sum = 0;
        if (typeStats != null) {
            for (Integer v : typeStats.values()) {
                if (v != null) sum += v;
            }
        }
        return sum;
    }

    // ==================== 内部类 ====================

    /**
     * Figma URL解析结果
     */
    private static class FigmaUrlParts {
        /** Figma文件key（URL路径段） */
        final String fileKey;
        /** 节点ID（已转换为API格式，使用":"分隔；null表示未指定node-id） */
        final String nodeId;

        FigmaUrlParts(String fileKey, String nodeId) {
            this.fileKey = fileKey;
            this.nodeId = nodeId;
        }
    }
}
