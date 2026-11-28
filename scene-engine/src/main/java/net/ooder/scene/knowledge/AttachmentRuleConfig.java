package net.ooder.scene.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import net.ooder.scene.knowledge.AttachmentRuleConfig;

/**
 * 附件解析规则配置加载器 — 从JSON配置文件加载附件解析相关的字段甄别规则、格式检测、组件类型建议等
 *
 * <p>知识化处理目标：将AttachmentParseSkill.java中的87+硬编码项外部化为可配置的知识数据，
 * 支持运行时热更新，无需重新编译即可调整字段甄别规则。</p>
 *
 * <p>配置文件路径：classpath:knowledge/attachment-parsing/attachment-discrimination-rules.json</p>
 *
 * <p>关键配置项：</p>
 * <ul>
 *   <li>discrimination — 字段甄别关键词和阈值（替代COMMON_FIELD_NAMES/TITLE_KEYWORDS/INSTRUCTION_KEYWORDS）</li>
 *   <li>scanLimits — 各格式扫描上限（替代硬编码的50行/30字符等魔法数字）</li>
 *   <li>formatDetection — 格式检测映射（替代硬编码的扩展名和内容特征）</li>
 *   <li>componentTypeSuggestion — 组件类型建议（替代硬编码的html→TreeGrid等映射）</li>
 *   <li>eventNameMapping — SSE事件名映射（替代硬编码的事件名字符串）</li>
 *   <li>humanConfirmConfig — HUMAN确认节点标准配置（confirmType/timeout/fallbackStrategy）</li>
 * </ul>
 */
public class AttachmentRuleConfig {

    private static final Logger log = LoggerFactory.getLogger(AttachmentRuleConfig.class);
    private static final String CONFIG_PATH = "knowledge/attachment-parsing/attachment-discrimination-rules.json";
    private static volatile AttachmentRuleConfig INSTANCE;

    // ========== 字段甄别配置 ==========
    private Set<String> commonFieldNames = new HashSet<>();
    private List<String> titleKeywords = new ArrayList<>();
    private List<String> instructionKeywords = new ArrayList<>();
    private String decorationPattern = "^[\\s\\-=_*#•·、，,.。/\\\\|+]+$";
    private String pureNumberPattern = "^\\d+$";

    // 甄别阈值
    private int minFieldLength = 1;
    private int pureNumberMaxLength = 4;
    private int titleDetectionRows = 3;
    private int descriptionMaxLength = 15;
    private int maxFieldLength = 30;
    private int maxFieldLengthCsv = 20;
    private boolean deduplicationEnabled = true;

    // ========== 扫描上限 ==========
    private int excelMaxRows = 50;
    private String excelEncoding = "ISO-8859-1";
    private int csvMaxFieldsPerRow = 100;
    private int figmaMaxDepth = 10;
    private int wordMaxLines = 200;
    private int pdfMaxLines = 200;
    private int textMaxLines = 200;

    // ========== 格式检测 ==========
    private Map<String, String> extensionMapping = new ConcurrentHashMap<>();
    private List<Map<String, Object>> contentFeatures = new ArrayList<>();
    private String defaultFormat = "txt";

    // ========== 组件类型建议 ==========
    private Map<String, Map<String, String>> componentTypeSuggestion = new ConcurrentHashMap<>();

    // ========== CSV解析配置 ==========
    private List<String> csvDelimiters = Arrays.asList("\t", ",", ";");
    private boolean csvFirstRowAsHeader = true;
    private boolean csvExtractFromDataRows = true;

    // ========== HTML解析配置 ==========
    private Map<String, String> htmlSelectors = new ConcurrentHashMap<>();
    private boolean htmlExtractWidth = true;
    private String htmlDefaultAlign = "left";

    // ========== 事件名映射 ==========
    private Map<String, String> eventNameMapping = new ConcurrentHashMap<>();

    // ========== SSE事件Schema ==========
    private Map<String, Map<String, Object>> sseEventSchema = new ConcurrentHashMap<>();

    // ========== HUMAN确认配置 ==========
    private String confirmType = "FIELD_SUGGESTION";
    private long timeoutMs = 180000;
    private String fallbackStrategy = "auto_accept";
    private String confirmMessage = "附件解析完成，请确认是否使用甄别后的字段";
    private List<Map<String, Object>> confirmActions = new ArrayList<>();

    // ========== ContextId前缀 ==========
    private String contextIdPrefix = "attachment-";

    private AttachmentRuleConfig() {
        loadConfig();
    }

    public static AttachmentRuleConfig getInstance() {
        if (INSTANCE == null) {
            synchronized (AttachmentRuleConfig.class) {
                if (INSTANCE == null) {
                    INSTANCE = new AttachmentRuleConfig();
                }
            }
        }
        return INSTANCE;
    }

    /** 重新加载配置（支持热更新） */
    public static void reload() {
        synchronized (AttachmentRuleConfig.class) {
            INSTANCE = new AttachmentRuleConfig();
        }
        log.info("[AttachmentRuleConfig] 配置已重新加载");
    }

    @SuppressWarnings("unchecked")
    private void loadConfig() {
        try {
            ObjectMapper mapper = new ObjectMapper();
            InputStream is = getClass().getClassLoader().getResourceAsStream(CONFIG_PATH);
            if (is == null) {
                log.warn("[AttachmentRuleConfig] 配置文件未找到: {}, 使用默认配置", CONFIG_PATH);
                return;
            }
            Map<String, Object> config = mapper.readValue(is, Map.class);

            // ★ 加载字段甄别配置
            Object disc = config.get("discrimination");
            if (disc instanceof Map) {
                Map<String, Object> dm = (Map<String, Object>) disc;
                commonFieldNames = new HashSet<>((List<String>) dm.getOrDefault("commonFieldNames", Collections.emptyList()));
                titleKeywords = (List<String>) dm.getOrDefault("titleKeywords", Collections.emptyList());
                instructionKeywords = (List<String>) dm.getOrDefault("instructionKeywords", Collections.emptyList());
                decorationPattern = (String) dm.getOrDefault("decorationPattern", decorationPattern);
                pureNumberPattern = (String) dm.getOrDefault("pureNumberPattern", pureNumberPattern);

                Object thresholds = dm.get("thresholds");
                if (thresholds instanceof Map) {
                    Map<String, Object> th = (Map<String, Object>) thresholds;
                    minFieldLength = getInt(th, "minFieldLength", minFieldLength);
                    pureNumberMaxLength = getInt(th, "pureNumberMaxLength", pureNumberMaxLength);
                    titleDetectionRows = getInt(th, "titleDetectionRows", titleDetectionRows);
                    descriptionMaxLength = getInt(th, "descriptionMaxLength", descriptionMaxLength);
                    maxFieldLength = getInt(th, "maxFieldLength", maxFieldLength);
                    maxFieldLengthCsv = getInt(th, "maxFieldLengthCsv", maxFieldLengthCsv);
                    deduplicationEnabled = getBool(th, "deduplicationEnabled", deduplicationEnabled);
                }
            }

            // ★ 加载扫描上限
            Object sl = config.get("scanLimits");
            if (sl instanceof Map) {
                Map<String, Object> slm = (Map<String, Object>) sl;
                excelMaxRows = getInt(slm, "excelMaxRows", excelMaxRows);
                excelEncoding = (String) slm.getOrDefault("excelEncoding", excelEncoding);
                csvMaxFieldsPerRow = getInt(slm, "csvMaxFieldsPerRow", csvMaxFieldsPerRow);
                figmaMaxDepth = getInt(slm, "figmaMaxDepth", figmaMaxDepth);
                wordMaxLines = getInt(slm, "wordMaxLines", wordMaxLines);
                pdfMaxLines = getInt(slm, "pdfMaxLines", pdfMaxLines);
                textMaxLines = getInt(slm, "textMaxLines", textMaxLines);
            }

            // ★ 加载格式检测
            Object fd = config.get("formatDetection");
            if (fd instanceof Map) {
                Map<String, Object> fdm = (Map<String, Object>) fd;
                Object em = fdm.get("extensionMapping");
                if (em instanceof Map) extensionMapping.putAll((Map<String, String>) em);
                Object cf = fdm.get("contentFeatures");
                if (cf instanceof List) contentFeatures = (List<Map<String, Object>>) cf;
                defaultFormat = (String) fdm.getOrDefault("defaultFormat", defaultFormat);
            }

            // ★ 加载组件类型建议
            Object cts = config.get("componentTypeSuggestion");
            if (cts instanceof Map) {
                for (Map.Entry<String, Object> e : ((Map<String, Object>) cts).entrySet()) {
                    if (e.getValue() instanceof Map) {
                        componentTypeSuggestion.put(e.getKey(), (Map<String, String>) e.getValue());
                    }
                }
            }

            // ★ 加载CSV解析配置
            Object csvp = config.get("csvParsing");
            if (csvp instanceof Map) {
                Map<String, Object> cm = (Map<String, Object>) csvp;
                csvDelimiters = (List<String>) cm.getOrDefault("delimiters", csvDelimiters);
                csvFirstRowAsHeader = getBool(cm, "firstRowAsHeader", csvFirstRowAsHeader);
                csvExtractFromDataRows = getBool(cm, "extractFromDataRows", csvExtractFromDataRows);
            }

            // ★ 加载HTML解析配置
            Object hp = config.get("htmlParsing");
            if (hp instanceof Map) {
                Map<String, Object> hm = (Map<String, Object>) hp;
                Object sel = hm.get("selectors");
                if (sel instanceof Map) htmlSelectors.putAll((Map<String, String>) sel);
                Object se = hm.get("styleExtraction");
                if (se instanceof Map) {
                    Map<String, Object> sem = (Map<String, Object>) se;
                    htmlExtractWidth = getBool(sem, "width", htmlExtractWidth);
                    htmlDefaultAlign = (String) sem.getOrDefault("defaultAlign", htmlDefaultAlign);
                }
            }

            // ★ 加载事件名映射
            Object enm = config.get("eventNameMapping");
            if (enm instanceof Map) eventNameMapping.putAll((Map<String, String>) enm);

            // ★ 加载SSE事件Schema
            Object ses = config.get("sseEventSchema");
            if (ses instanceof Map) {
                for (Map.Entry<String, Object> e : ((Map<String, Object>) ses).entrySet()) {
                    if (e.getValue() instanceof Map) {
                        sseEventSchema.put(e.getKey(), (Map<String, Object>) e.getValue());
                    }
                }
            }

            // ★ 加载HUMAN确认配置
            Object hcc = config.get("humanConfirmConfig");
            if (hcc instanceof Map) {
                Map<String, Object> hc = (Map<String, Object>) hcc;
                confirmType = (String) hc.getOrDefault("confirmType", confirmType);
                timeoutMs = getLong(hc, "timeoutMs", timeoutMs);
                fallbackStrategy = (String) hc.getOrDefault("fallbackStrategy", fallbackStrategy);
                confirmMessage = (String) hc.getOrDefault("message", confirmMessage);
                Object actions = hc.get("actions");
                if (actions instanceof List) confirmActions = (List<Map<String, Object>>) actions;
            }

            // ★ 加载ContextId前缀
            contextIdPrefix = (String) config.getOrDefault("contextIdPrefix", contextIdPrefix);

            log.info("[AttachmentRuleConfig] 配置加载完成: commonFields={}, titleKws={}, instructionKws={}, " +
                            "formatExts={}, componentTypes={}, eventNames={}",
                    commonFieldNames.size(), titleKeywords.size(), instructionKeywords.size(),
                    extensionMapping.size(), componentTypeSuggestion.size(), eventNameMapping.size());

        } catch (Exception e) {
            log.error("[AttachmentRuleConfig] 配置加载失败: {}", e.getMessage(), e);
        }
    }

    private int getInt(Map<String, Object> map, String key, int defaultValue) {
        Object val = map.get(key);
        return val instanceof Number ? ((Number) val).intValue() : defaultValue;
    }

    private long getLong(Map<String, Object> map, String key, long defaultValue) {
        Object val = map.get(key);
        return val instanceof Number ? ((Number) val).longValue() : defaultValue;
    }

    private boolean getBool(Map<String, Object> map, String key, boolean defaultValue) {
        Object val = map.get(key);
        return val instanceof Boolean ? (Boolean) val : defaultValue;
    }

    // ========== Getter 方法 ==========

    public Set<String> getCommonFieldNames() { return commonFieldNames; }
    public List<String> getTitleKeywords() { return titleKeywords; }
    public List<String> getInstructionKeywords() { return instructionKeywords; }
    public String getDecorationPattern() { return decorationPattern; }
    public String getPureNumberPattern() { return pureNumberPattern; }

    public int getMinFieldLength() { return minFieldLength; }
    public int getPureNumberMaxLength() { return pureNumberMaxLength; }
    public int getTitleDetectionRows() { return titleDetectionRows; }
    public int getDescriptionMaxLength() { return descriptionMaxLength; }
    public int getMaxFieldLength() { return maxFieldLength; }
    public int getMaxFieldLengthCsv() { return maxFieldLengthCsv; }
    public boolean isDeduplicationEnabled() { return deduplicationEnabled; }

    public int getExcelMaxRows() { return excelMaxRows; }
    public String getExcelEncoding() { return excelEncoding; }
    public int getCsvMaxFieldsPerRow() { return csvMaxFieldsPerRow; }
    public int getFigmaMaxDepth() { return figmaMaxDepth; }
    public int getWordMaxLines() { return wordMaxLines; }
    public int getPdfMaxLines() { return pdfMaxLines; }
    public int getTextMaxLines() { return textMaxLines; }

    public Map<String, String> getExtensionMapping() { return extensionMapping; }
    public List<Map<String, Object>> getContentFeatures() { return contentFeatures; }
    public String getDefaultFormat() { return defaultFormat; }

    public Map<String, String> getComponentTypeSuggestion(String format) {
        Map<String, String> suggestion = componentTypeSuggestion.get(format);
        return suggestion != null ? suggestion : Collections.emptyMap();
    }

    public List<String> getCsvDelimiters() { return csvDelimiters; }
    public boolean isCsvFirstRowAsHeader() { return csvFirstRowAsHeader; }
    public boolean isCsvExtractFromDataRows() { return csvExtractFromDataRows; }

    public Map<String, String> getHtmlSelectors() { return htmlSelectors; }
    public boolean isHtmlExtractWidth() { return htmlExtractWidth; }
    public String getHtmlDefaultAlign() { return htmlDefaultAlign; }

    public String getEventName(String key) {
        return eventNameMapping.getOrDefault(key, key);
    }

    public Map<String, Object> getSseEventSchema(String eventName) {
        return sseEventSchema.getOrDefault(eventName, Collections.emptyMap());
    }

    public String getConfirmType() { return confirmType; }
    public long getTimeoutMs() { return timeoutMs; }
    public String getFallbackStrategy() { return fallbackStrategy; }
    public String getConfirmMessage() { return confirmMessage; }
    public List<Map<String, Object>> getConfirmActions() { return confirmActions; }

    public String getContextIdPrefix() { return contextIdPrefix; }

    /**
     * 根据格式和布局特征获取建议的组件类型
     */
    public String suggestComponentType(String format, String layoutType) {
        Map<String, String> suggestion = getComponentTypeSuggestion(format);
        if (suggestion.isEmpty()) return "FormLayout";
        if (layoutType != null && suggestion.containsKey(layoutType)) {
            return suggestion.get(layoutType);
        }
        return suggestion.getOrDefault("default", "FormLayout");
    }

    /**
     * 根据文件扩展名检测格式
     */
    public String detectFormatByExtension(String fileName) {
        if (fileName == null) return null;
        String name = fileName.toLowerCase();
        for (Map.Entry<String, String> entry : extensionMapping.entrySet()) {
            if (name.endsWith(entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
    }
}
