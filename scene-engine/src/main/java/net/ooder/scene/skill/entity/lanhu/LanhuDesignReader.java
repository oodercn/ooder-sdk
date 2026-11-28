package net.ooder.scene.skill.entity.lanhu;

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
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 蓝湖（Lanhu）设计读取器 — 将蓝湖设计稿转换为AxureWidgetNode树（项目现有IR）
 *
 * <p>蓝湖是国内主流的设计协作平台（类似Zeplin），但与Figma不同，
 * 蓝湖没有官方开放的REST API用于设计数据提取。本读取器支持两种模式：</p>
 *
 * <ol>
 *   <li><b>JSON导出模式（主模式）</b>：接收预导出的蓝湖/Sketch JSON（通过MCP工具或手动导出），
 *       解析Sketch图层树并转换为AxureWidgetNode。JSON结构基于Sketch图层格式。</li>
 *   <li><b>URL+Cookie模式（尽力模式）</b>：接收蓝湖URL和Cookie字符串，
 *       调用蓝湖内部API获取设计数据。此模式为尽力而为，可能因蓝湖API变更而失效。</li>
 * </ol>
 *
 * <p>核心能力：</p>
 * <ol>
 *   <li>解析Sketch图层树（class: rectangle/text/group/symbol/bitmap/slice）</li>
 *   <li>样式转换（fills/borders/cornerRadius/frame → AxureStyle）</li>
 *   <li>多画板（artboards）支持 → 多PageWidgetTree</li>
 *   <li>蓝湖URL解析（提取boardId与projectId）</li>
 *   <li>UnoCSS原子类提取（存入node.metadata）</li>
 *   <li>Cookie鉴权（参数 > 系统属性 > 环境变量）</li>
 * </ol>
 *
 * <p>Cookie获取优先级：</p>
 * <ol>
 *   <li>方法参数显式传入的cookie</li>
 *   <li>系统属性 {@code lanhu.cookie}</li>
 *   <li>环境变量 {@code LANHU_COOKIE}</li>
 * </ol>
 *
 * <p>当无Cookie时，建议使用 {@link #readFromJson(String)} 从预导出的JSON读取。</p>
 *
 * @see AxureWidgetParser
 */
public class LanhuDesignReader {

    private static final Logger log = LoggerFactory.getLogger(LanhuDesignReader.class);

    // ==================== 常量定义 ====================

    /** 蓝湖内部API基础地址（board详情接口） */
    private static final String LANHU_API_BASE =
        "https://lanhuapp.com/api/project/board/detail?board_id=";

    /** HTTP连接超时（毫秒） */
    private static final int CONNECT_TIMEOUT_MS = 15000;

    /** HTTP读取超时（毫秒） */
    private static final int READ_TIMEOUT_MS = 60000;

    // ==================== URL解析正则 ====================

    /**
     * 蓝湖URL正则 — 兼容两种路由形式：
     * <ul>
     *   <li>{@code https://lanhuapp.com/web/#/item/project/board?pid=xxx&boardId=yyy}</li>
     *   <li>{@code https://lanhuapp.com/web/#/item/project/boardDetach?pid=xxx&boardId=yyy}</li>
     * </ul>
     * 捕获组1=查询参数部分（用于后续提取pid与boardId）
     */
    private static final Pattern LANHU_URL_PATTERN = Pattern.compile(
        "https?://(?:www\\.)?lanhuapp\\.com/web/#/item/project/(?:board|boardDetach)\\?(.*)",
        Pattern.CASE_INSENSITIVE);

    /** pid查询参数正则（项目ID） */
    private static final Pattern PID_PATTERN = Pattern.compile(
        "(?:^|&)pid=([^&]+)", Pattern.CASE_INSENSITIVE);

    /** boardId查询参数正则（画板ID） */
    private static final Pattern BOARD_ID_PATTERN = Pattern.compile(
        "(?:^|&)boardId=([^&]+)", Pattern.CASE_INSENSITIVE);

    // ==================== 公共API入口 ====================

    /**
     * ★ 从蓝湖导出的JSON内容读取设计稿（主模式，无需Cookie）
     *
     * <p>适用于通过蓝湖MCP工具（如 {@code @star_work/lanhu-mcp}、{@code lhdev-mcp}）
     * 或手动导出的Sketch格式JSON。JSON结构示例：
     * <pre>{@code
     * {
     *   "layers": [
     *     {
     *       "id": "abc123",
     *       "name": "Button-Primary",
     *       "class": "rectangle",
     *       "frame": {"x": 0, "y": 0, "width": 120, "height": 40},
     *       "style": {
     *         "fills": [{"color": "#3399FF", "opacity": 1.0}],
     *         "borders": [{"color": "#CCCCCC", "thickness": 1}],
     *         "cornerRadius": 8
     *       },
     *       "text": "确定",
     *       "fontFamily": "PingFang SC",
     *       "fontSize": 14,
     *       "fontWeight": 400,
     *       "textAlign": "left",
     *       "children": [...]
     *     }
     *   ]
     * }
     * }</pre>
     *
     * <p>如果JSON包含多个artboards或pages，将返回多个PageWidgetTree。</p>
     *
     * @param jsonContent 蓝湖导出的JSON字符串
     * @return 页面Widget树列表（每个artboard/page一个）
     * @throws RuntimeException 当JSON解析失败时抛出
     */
    public List<PageWidgetTree> readFromJson(String jsonContent) {
        if (jsonContent == null || jsonContent.trim().isEmpty()) {
            throw new RuntimeException("蓝湖JSON内容不能为空");
        }

        log.info("[LanhuDesignReader] 开始解析蓝湖JSON, contentLength={}", jsonContent.length());

        // ★ Step1: 解析JSON
        JSONObject root;
        try {
            root = JSON.parseObject(jsonContent);
        } catch (Exception e) {
            log.error("[LanhuDesignReader] JSON解析失败: {}", e.getMessage());
            throw new RuntimeException("蓝湖JSON解析失败: " + e.getMessage(), e);
        }

        if (root == null) {
            throw new RuntimeException("蓝湖JSON解析结果为空");
        }

        // ★ Step2: 转换为PageWidgetTree列表
        return parseJsonToPages(root);
    }

    /**
     * ★ 从蓝湖URL读取设计稿（URL+Cookie模式，尽力而为）
     *
     * <p>解析URL提取boardId，调用蓝湖内部API获取设计数据，
     * 然后转换为PageWidgetTree列表。</p>
     *
     * <p>注意：蓝湖没有官方开放API，此模式调用的是内部接口，
     * 可能因蓝湖API变更而失效。建议优先使用 {@link #readFromJson(String)}。</p>
     *
     * @param lanhuUrl 蓝湖设计稿URL
     * @param cookie   蓝湖Cookie字符串（可为null，自动检测）
     * @return 页面Widget树列表
     * @throws RuntimeException 当URL非法或Cookie缺失时抛出
     */
    public List<PageWidgetTree> readFromUrl(String lanhuUrl, String cookie) {
        if (lanhuUrl == null || lanhuUrl.trim().isEmpty()) {
            throw new RuntimeException("蓝湖URL不能为空");
        }

        // ★ Step1: 解析URL，提取boardId与projectId
        LanhuUrlParts parts = parseLanhuUrl(lanhuUrl);
        log.info("[LanhuDesignReader] URL解析结果: boardId={}, projectId={}",
            parts.boardId, parts.projectId);

        if (parts.boardId == null) {
            throw new RuntimeException("无法从URL提取boardId: " + lanhuUrl
                + "（应为 https://lanhuapp.com/web/#/item/project/board?pid=xxx&boardId=yyy）");
        }

        // ★ Step2: 解析Cookie（参数 > 系统属性 > 环境变量）
        String resolvedCookie = resolveCookie(cookie);
        if (resolvedCookie == null || resolvedCookie.trim().isEmpty()) {
            log.warn("[LanhuDesignReader] 未检测到蓝湖Cookie（参数/系统属性lanhu.cookie/环境变量LANHU_COOKIE均缺失），"
                + "建议使用 readFromJson(String) 从蓝湖导出的JSON文件读取");
            throw new RuntimeException("蓝湖Cookie缺失：请通过参数传入、设置系统属性lanhu.cookie"
                + "或环境变量LANHU_COOKIE；或使用readFromJson从导出JSON读取");
        }

        // ★ Step3: 调用蓝湖内部API（尽力而为，失败时返回空列表）
        String jsonResponse;
        try {
            jsonResponse = callLanhuApi(parts.boardId, resolvedCookie);
        } catch (IOException e) {
            log.warn("[LanhuDesignReader] 调用蓝湖API失败: boardId={}, error={}，"
                + "建议使用 readFromJson(String) 从导出JSON读取", parts.boardId, e.getMessage());
            return new ArrayList<>();
        }

        // ★ Step4: 解析JSON为PageWidgetTree列表
        return readFromJson(jsonResponse);
    }

    /**
     * ★ 从蓝湖URL读取设计稿（自动检测Cookie）
     *
     * <p>Cookie获取顺序：系统属性 {@code lanhu.cookie} → 环境变量 {@code LANHU_COOKIE}。</p>
     *
     * @param lanhuUrl 蓝湖设计稿URL
     * @return 页面Widget树列表
     */
    public List<PageWidgetTree> readFromUrl(String lanhuUrl) {
        return readFromUrl(lanhuUrl, null);
    }

    /**
     * ★ 便捷方法：将所有页面扁平化为单一Widget列表
     *
     * <p>调用 {@link #readFromJson(String)} 获取多页面结果，
     * 然后将所有页面的Widget合并为单个列表返回。适用于不关心页面边界的场景。</p>
     *
     * @param jsonContent 蓝湖导出的JSON字符串
     * @return 所有页面Widget的扁平列表
     */
    public List<AxureWidgetNode> readAllWidgets(String jsonContent) {
        List<PageWidgetTree> pages = readFromJson(jsonContent);
        List<AxureWidgetNode> allWidgets = new ArrayList<>();
        for (PageWidgetTree page : pages) {
            if (page.getWidgets() != null) {
                allWidgets.addAll(page.getWidgets());
            }
        }
        log.info("[LanhuDesignReader] 扁平化完成: {}个页面 → {}个顶层Widget",
            pages.size(), allWidgets.size());
        return allWidgets;
    }

    // ==================== URL解析 ====================

    /**
     * 解析蓝湖URL，提取boardId与projectId
     *
     * <p>支持两种URL格式：</p>
     * <ul>
     *   <li>{@code https://lanhuapp.com/web/#/item/project/board?pid=xxx&boardId=yyy}</li>
     *   <li>{@code https://lanhuapp.com/web/#/item/project/boardDetach?pid=xxx&boardId=yyy}</li>
     * </ul>
     *
     * @param lanhuUrl 蓝湖URL
     * @return 解析结果（boardId与projectId）
     * @throws RuntimeException 当URL格式非法时抛出
     */
    private LanhuUrlParts parseLanhuUrl(String lanhuUrl) {
        Matcher m = LANHU_URL_PATTERN.matcher(lanhuUrl);
        if (!m.find()) {
            throw new RuntimeException("非法的蓝湖URL格式: " + lanhuUrl
                + "（应为 https://lanhuapp.com/web/#/item/project/board?pid=xxx&boardId=yyy）");
        }

        String queryString = m.group(1);

        // 提取pid（项目ID）
        String projectId = null;
        Matcher pidMatcher = PID_PATTERN.matcher(queryString);
        if (pidMatcher.find()) {
            projectId = pidMatcher.group(1);
        }

        // 提取boardId（画板ID）
        String boardId = null;
        Matcher boardIdMatcher = BOARD_ID_PATTERN.matcher(queryString);
        if (boardIdMatcher.find()) {
            boardId = boardIdMatcher.group(1);
        }

        return new LanhuUrlParts(boardId, projectId);
    }

    /**
     * 解析Cookie：参数 > 系统属性 > 环境变量
     */
    private String resolveCookie(String explicitCookie) {
        if (explicitCookie != null && !explicitCookie.trim().isEmpty()) {
            return explicitCookie.trim();
        }
        // 系统属性 lanhu.cookie
        String sysProp = System.getProperty("lanhu.cookie");
        if (sysProp != null && !sysProp.trim().isEmpty()) {
            log.debug("[LanhuDesignReader] Cookie来源: 系统属性 lanhu.cookie");
            return sysProp.trim();
        }
        // 环境变量 LANHU_COOKIE
        String envVar = System.getenv("LANHU_COOKIE");
        if (envVar != null && !envVar.trim().isEmpty()) {
            log.debug("[LanhuDesignReader] Cookie来源: 环境变量 LANHU_COOKIE");
            return envVar.trim();
        }
        return null;
    }

    // ==================== 蓝湖API调用 ====================

    /**
     * 调用蓝湖内部API获取画板详情
     *
     * <p>端点：{@code GET https://lanhuapp.com/api/project/board/detail?board_id=xxx}</p>
     * <p>鉴权：通过Cookie头传递（蓝湖使用Cookie鉴权，非OAuth/Token）</p>
     *
     * @param boardId 画板ID
     * @param cookie  Cookie字符串
     * @return API响应JSON字符串
     * @throws IOException 当网络/IO错误时抛出
     */
    private String callLanhuApi(String boardId, String cookie) throws IOException {
        String apiUrl = LANHU_API_BASE + boardId;
        log.info("[LanhuDesignReader] 调用蓝湖API: boardId={}", boardId);

        HttpURLConnection conn = null;
        try {
            URL url = new URL(apiUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Cookie", cookie);
            conn.setRequestProperty("Accept", "application/json");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setDoInput(true);
            conn.setDoOutput(false);

            int responseCode = conn.getResponseCode();
            log.debug("[LanhuDesignReader] API响应码: {}", responseCode);

            if (responseCode != HttpURLConnection.HTTP_OK) {
                String errorBody = readStream(conn.getErrorStream());
                throw new IOException("蓝湖API返回错误状态码 " + responseCode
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

    // ==================== JSON → PageWidgetTree 转换 ====================

    /**
     * ★ 将蓝湖JSON根对象解析为PageWidgetTree列表
     *
     * <p>支持以下JSON结构：</p>
     * <ol>
     *   <li>{@code {"artboards": [...]}} — 多画板，每个artboard对应一个PageWidgetTree</li>
     *   <li>{@code {"pages": [...]}} — 多页面，每个page对应一个PageWidgetTree</li>
     *   <li>{@code {"layers": [...]}} — 单页面，layers为顶层Widget</li>
     *   <li>API响应：{@code {"code": 200, "data": {...}}} — 自动解包data字段</li>
     * </ol>
     *
     * @param root JSON根对象
     * @return 页面Widget树列表
     */
    private List<PageWidgetTree> parseJsonToPages(JSONObject root) {
        List<PageWidgetTree> pages = new ArrayList<>();

        // ★ 解包API响应：如果存在data字段（蓝湖API响应格式 {"code":200,"data":{...}}）
        if (root.containsKey("data") && root.get("data") instanceof JSONObject) {
            root = root.getJSONObject("data");
            log.debug("[LanhuDesignReader] 检测到API响应格式，已解包data字段");
        }

        if (root == null) {
            log.warn("[LanhuDesignReader] JSON根对象为空，返回空页面列表");
            return pages;
        }

        // ★ 情况1：artboards数组 — 每个artboard对应一个页面
        JSONArray artboards = root.getJSONArray("artboards");
        if (artboards != null && artboards.size() > 0) {
            for (int i = 0; i < artboards.size(); i++) {
                JSONObject artboard = artboards.getJSONObject(i);
                PageWidgetTree page = convertArtboardToPage(artboard, "lanhu_json:artboard");
                if (page != null) {
                    pages.add(page);
                }
            }
            log.info("[LanhuDesignReader] 检测到{}个artboard", pages.size());
            return pages;
        }

        // ★ 情况2：pages数组 — 每个page对应一个页面
        JSONArray pagesArray = root.getJSONArray("pages");
        if (pagesArray != null && pagesArray.size() > 0) {
            for (int i = 0; i < pagesArray.size(); i++) {
                JSONObject pageObj = pagesArray.getJSONObject(i);
                PageWidgetTree page = convertArtboardToPage(pageObj, "lanhu_json:page");
                if (page != null) {
                    pages.add(page);
                }
            }
            log.info("[LanhuDesignReader] 检测到{}个page", pages.size());
            return pages;
        }

        // ★ 情况3：layers数组 — 单页面
        JSONArray layers = root.getJSONArray("layers");
        if (layers != null && layers.size() > 0) {
            PageWidgetTree page = new PageWidgetTree();
            page.setPageName(safeGetString(root, "name", "default"));
            page.setPageId(safeGetString(root, "id", "page_0"));
            page.setSourceStrategy("lanhu_json:layers");
            List<AxureWidgetNode> widgets = new ArrayList<>();
            for (int i = 0; i < layers.size(); i++) {
                JSONObject layer = layers.getJSONObject(i);
                AxureWidgetNode widget = convertLayer(layer);
                if (widget != null) {
                    widgets.add(widget);
                }
            }
            page.setWidgets(widgets);
            pages.add(page);
            log.info("[LanhuDesignReader] 检测到单页面layers模式, {}个顶层Widget", widgets.size());
            return pages;
        }

        // ★ 情况4：layers为单个对象（非数组）— 当作单图层处理
        Object layersObj = root.get("layers");
        if (layersObj instanceof JSONObject) {
            PageWidgetTree page = new PageWidgetTree();
            page.setPageName(safeGetString(root, "name", "default"));
            page.setPageId(safeGetString(root, "id", "page_0"));
            page.setSourceStrategy("lanhu_json:single_layer");
            List<AxureWidgetNode> widgets = new ArrayList<>();
            AxureWidgetNode widget = convertLayer((JSONObject) layersObj);
            if (widget != null) {
                widgets.add(widget);
            }
            page.setWidgets(widgets);
            pages.add(page);
            return pages;
        }

        // ★ 情况5：根对象本身有class字段（当作单个图层处理）
        if (root.containsKey("class")) {
            PageWidgetTree page = new PageWidgetTree();
            page.setPageName(safeGetString(root, "name", "default"));
            page.setPageId(safeGetString(root, "id", "page_0"));
            page.setSourceStrategy("lanhu_json:root_layer");
            List<AxureWidgetNode> widgets = new ArrayList<>();
            AxureWidgetNode widget = convertLayer(root);
            if (widget != null) {
                widgets.add(widget);
            }
            page.setWidgets(widgets);
            pages.add(page);
            return pages;
        }

        log.warn("[LanhuDesignReader] 未识别的JSON结构，返回空页面列表");
        return pages;
    }

    /**
     * 将一个artboard/page对象转换为PageWidgetTree
     *
     * <p>从artboard中提取layers（或children/artboards，自动展开），
     * 递归转换为AxureWidgetNode列表。</p>
     *
     * @param artboard       artboard/page JSON对象
     * @param sourceStrategy 来源策略标识
     * @return PageWidgetTree
     */
    private PageWidgetTree convertArtboardToPage(JSONObject artboard, String sourceStrategy) {
        if (artboard == null) return null;

        String pageName = safeGetString(artboard, "name", "UnnamedArtboard");
        String pageId = safeGetString(artboard, "id", "artboard_" + System.identityHashCode(artboard));

        PageWidgetTree page = new PageWidgetTree();
        page.setPageName(pageName);
        page.setPageId(pageId);
        page.setSourceStrategy(sourceStrategy);

        // 提取图层列表（优先layers > children > 展开artboards）
        JSONArray layers = extractLayersArray(artboard);
        List<AxureWidgetNode> widgets = new ArrayList<>();
        if (layers != null) {
            for (int i = 0; i < layers.size(); i++) {
                JSONObject layer = layers.getJSONObject(i);
                AxureWidgetNode widget = convertLayer(layer);
                if (widget != null) {
                    widgets.add(widget);
                }
            }
        }
        page.setWidgets(widgets);

        log.debug("[LanhuDesignReader] artboard转页面: name={}, id={}, widgets={}",
            pageName, pageId, widgets.size());
        return page;
    }

    /**
     * 从容器对象中提取图层数组
     *
     * <p>优先级：layers > children > artboards（展开合并）</p>
     *
     * @param container 容器JSON对象（artboard/page/root）
     * @return 图层数组，或null
     */
    private JSONArray extractLayersArray(JSONObject container) {
        if (container == null) return null;

        // 优先layers
        JSONArray layers = container.getJSONArray("layers");
        if (layers != null) return layers;

        // 其次children
        JSONArray children = container.getJSONArray("children");
        if (children != null) return children;

        // 最后展开artboards（合并所有artboard的layers）
        JSONArray artboards = container.getJSONArray("artboards");
        if (artboards != null && artboards.size() > 0) {
            JSONArray merged = new JSONArray();
            for (int i = 0; i < artboards.size(); i++) {
                JSONObject artboard = artboards.getJSONObject(i);
                JSONArray artboardLayers = extractLayersArray(artboard);
                if (artboardLayers != null) {
                    merged.addAll(artboardLayers);
                }
            }
            return merged;
        }

        return null;
    }

    // ==================== Layer → AxureWidgetNode 转换 ====================

    /**
     * ★ 递归将蓝湖/Sketch图层转换为AxureWidgetNode
     *
     * <p>图层class映射规则：</p>
     * <ul>
     *   <li>rectangle → "Box"</li>
     *   <li>text → "Label"（提取text字段内容）</li>
     *   <li>group → "Container"（递归children）</li>
     *   <li>symbol / symbolMaster → "Component"</li>
     *   <li>bitmap → "Image"</li>
     *   <li>shapeGroup → "Container"</li>
     *   <li>slice → "Slice"</li>
     * </ul>
     *
     * @param layer 图层JSON对象
     * @return AxureWidgetNode，或null
     */
    private AxureWidgetNode convertLayer(JSONObject layer) {
        if (layer == null) return null;

        String layerClass = safeGetString(layer, "class");
        String layerId = safeGetString(layer, "id");
        String layerName = safeGetString(layer, "name");

        // 映射class → widgetType
        String widgetType = mapLayerClassToWidgetType(layerClass);
        if (widgetType == null) {
            log.debug("[LanhuDesignReader] 未识别的图层class: {}, name={}, 跳过", layerClass, layerName);
            return null;
        }

        // 创建AxureWidgetNode
        AxureWidgetNode widget = new AxureWidgetNode();
        widget.setWidgetType(widgetType);
        widget.setId(layerId);
        widget.setName(layerName);

        // ★ text图层提取文本内容
        if ("text".equals(layerClass)) {
            String text = safeGetString(layer, "text");
            widget.setText(text);
            // 若name为空，用text作为name
            if ((layerName == null || layerName.isEmpty()) && text != null && !text.isEmpty()) {
                widget.setName(text.length() > 30 ? text.substring(0, 30) : text);
            }
        }

        // ★ 提取样式
        AxureStyle style = extractStyle(layer);
        widget.setStyle(style);
        log.debug("[LanhuDesignReader] 样式提取: id={}, class={}, type={}, fillColor={}, size={}x{}",
            layerId, layerClass, widgetType, style.getFillColor(),
            style.getWidth(), style.getHeight());

        // ★ 提取UnoCSS原子类
        extractUnoCss(layer, widget.getMetadata());

        // ★ 递归处理子图层
        JSONArray children = layer.getJSONArray("children");
        if (children != null && children.size() > 0) {
            for (int i = 0; i < children.size(); i++) {
                JSONObject child = children.getJSONObject(i);
                AxureWidgetNode childWidget = convertLayer(child);
                if (childWidget != null) {
                    widget.addChild(childWidget);
                }
            }
        }

        return widget;
    }

    /**
     * Sketch图层class → Axure widgetType 映射
     *
     * @param layerClass 图层class字段
     * @return 对应的widgetType，null表示跳过
     */
    private String mapLayerClassToWidgetType(String layerClass) {
        if (layerClass == null || layerClass.isEmpty()) {
            // 无class字段时，默认为Container
            return "Container";
        }
        switch (layerClass) {
            case "rectangle":
                return "Box";
            case "text":
                return "Label";
            case "group":
                return "Container";
            case "symbol":
            case "symbolMaster":
                return "Component";
            case "bitmap":
                return "Image";
            case "shapeGroup":
                return "Container";
            case "slice":
                return "Slice";
            default:
                // 未识别类型，默认为Container
                log.debug("[LanhuDesignReader] 未识别的图层class默认映射为Container: {}", layerClass);
                return "Container";
        }
    }

    // ==================== 样式提取（Sketch → AxureStyle） ====================

    /**
     * ★ 从蓝湖/Sketch图层提取样式信息
     *
     * <p>提取规则：</p>
     * <ul>
     *   <li>style.fills[0].color → fillColor（已是hex字符串）</li>
     *   <li>style.fills[0].opacity → fillOpacity</li>
     *   <li>style.borders[0].color → borderColor</li>
     *   <li>style.borders[0].thickness → borderWidth</li>
     *   <li>style.cornerRadius → cornerRadius</li>
     *   <li>frame.width/height → width/height</li>
     *   <li>fontFamily → fontFamily（图层层级）</li>
     *   <li>fontSize → fontSize（图层层级）</li>
     *   <li>fontWeight → fontWeight（400→normal, 700→bold）</li>
     *   <li>textAlign → textAlign（图层层级）</li>
     * </ul>
     *
     * @param layer 图层JSON对象
     * @return AxureStyle样式对象
     */
    private AxureStyle extractStyle(JSONObject layer) {
        AxureStyle style = new AxureStyle();

        // ★ style子对象（fills/borders/cornerRadius）
        JSONObject styleObj = layer.getJSONObject("style");
        if (styleObj != null) {
            // 填充色：fills数组第一个
            JSONArray fills = styleObj.getJSONArray("fills");
            if (fills != null && fills.size() > 0) {
                JSONObject fill = fills.getJSONObject(0);
                if (fill != null) {
                    String color = safeGetString(fill, "color");
                    if (color != null) {
                        style.setFillColor(color);
                    }
                    Double opacity = getDoubleOrNull(fill, "opacity");
                    if (opacity != null) {
                        style.setFillOpacity(opacity);
                    }
                }
            }

            // 描边：borders数组第一个
            JSONArray borders = styleObj.getJSONArray("borders");
            if (borders != null && borders.size() > 0) {
                JSONObject border = borders.getJSONObject(0);
                if (border != null) {
                    String color = safeGetString(border, "color");
                    if (color != null) {
                        style.setBorderColor(color);
                    }
                    Integer thickness = getIntegerOrNull(border, "thickness");
                    if (thickness != null) {
                        style.setBorderWidth(thickness);
                        // 默认描边样式为solid
                        style.setBorderStyle("solid");
                    }
                }
            }

            // 圆角
            Integer cornerRadius = getIntegerOrNull(styleObj, "cornerRadius");
            if (cornerRadius != null) {
                style.setCornerRadius(cornerRadius);
            }
        }

        // ★ 尺寸：frame子对象
        JSONObject frame = layer.getJSONObject("frame");
        if (frame != null) {
            Integer width = getIntegerOrNull(frame, "width");
            Integer height = getIntegerOrNull(frame, "height");
            if (width != null) style.setWidth(width);
            if (height != null) style.setHeight(height);
        }

        // ★ 字体样式（在图层层级，不在style内）
        String fontFamily = safeGetString(layer, "fontFamily");
        if (fontFamily != null) {
            style.setFontFamily(fontFamily);
        }

        Integer fontSize = getIntegerOrNull(layer, "fontSize");
        if (fontSize != null) {
            style.setFontSize(fontSize);
        }

        // fontWeight: 数值或字符串，映射 400→normal, 700→bold
        Object fontWeightObj = layer.get("fontWeight");
        if (fontWeightObj != null) {
            String fontWeight = mapFontWeight(fontWeightObj.toString());
            style.setFontWeight(fontWeight);
        }

        // 文本对齐
        String textAlign = safeGetString(layer, "textAlign");
        if (textAlign != null) {
            style.setTextAlign(textAlign);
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

    // ==================== UnoCSS 原子类提取 ====================

    /**
     * ★ 提取UnoCSS原子类到node.metadata
     *
     * <p>蓝湖MCP导出的JSON可能包含以下字段：</p>
     * <ul>
     *   <li>{@code unoCss} — UnoCSS原子类字符串（如 "flex items-center justify-center"）</li>
     *   <li>{@code atomicClasses} — 原子类列表（如 ["flex", "items-center"]）</li>
     * </ul>
     *
     * @param layer    图层JSON对象
     * @param metadata 目标metadata Map
     */
    private void extractUnoCss(JSONObject layer, Map<String, Object> metadata) {
        if (layer == null || metadata == null) return;

        // unoCss字符串
        String unoCss = safeGetString(layer, "unoCss");
        if (unoCss != null && !unoCss.isEmpty()) {
            metadata.put("unoCss", unoCss);
        }

        // atomicClasses列表
        Object atomicClasses = layer.get("atomicClasses");
        if (atomicClasses != null) {
            metadata.put("atomicClasses", atomicClasses);
        }
    }

    // ==================== 辅助方法 ====================

    /**
     * 安全获取字符串字段（返回null表示不存在）
     */
    private String safeGetString(JSONObject obj, String key) {
        if (obj == null || key == null) return null;
        return obj.getString(key);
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
        return obj.getInteger(key);
    }

    /**
     * 安全获取Double字段（返回null表示不存在）
     */
    private Double getDoubleOrNull(JSONObject obj, String key) {
        if (obj == null || key == null) return null;
        return obj.getDouble(key);
    }

    // ==================== 内部类 ====================

    /**
     * 蓝湖URL解析结果
     */
    private static class LanhuUrlParts {
        /** 画板ID（URL中的boardId，用于API的board_id参数） */
        final String boardId;
        /** 项目ID（URL中的pid） */
        final String projectId;

        LanhuUrlParts(String boardId, String projectId) {
            this.boardId = boardId;
            this.projectId = projectId;
        }
    }
}
