package net.ooder.scene.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import net.ooder.scene.knowledge.IntentKnowledgeConfig;
import net.ooder.scene.knowledge.SgKnowledgeBridge;

/**
 * 意图知识库配置加载器 — 从JSON配置文件加载所有意图分发相关的关键词、映射和分发规则
 *
 * <p>知识化处理目标：将硬编码的关键词集合、映射关系、分发规则外部化为可配置的知识数据，
 * 支持运行时热更新和知识库RAG增强。</p>
 *
 * <p>配置文件路径：classpath:knowledge/intent-knowledge-config.json</p>
 */
public class IntentKnowledgeConfig {

    private static final Logger log = LoggerFactory.getLogger(IntentKnowledgeConfig.class);
    private static final String CONFIG_PATH = "knowledge/intent-knowledge-config.json";
    private static volatile IntentKnowledgeConfig INSTANCE;

    private final Map<String, Set<String>> buildLevelKeywords = new ConcurrentHashMap<>();
    private final Set<String> currentPageKeywords = new HashSet<>();
    private final Set<String> injectActionPrefixes = new HashSet<>();
    private final Set<String> newModuleSignals = new HashSet<>();
    private final Set<String> bpmKeywords = new HashSet<>();
    private final Set<String> bpmProcessPatterns = new HashSet<>();
    private final Set<String> bpmBizActions = new HashSet<>();
    private final Map<String, Object> crudDetection = new ConcurrentHashMap<>();
    private final Map<String, IntentDef> intentKeywords = new ConcurrentHashMap<>();
    private final Map<String, String> intentTypeMap = new ConcurrentHashMap<>();
    private final Map<String, String> keywordTypeMap = new ConcurrentHashMap<>();
    private final Map<String, String> configGeneratorTypeMap = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Object>> sceneDispatch = new ConcurrentHashMap<>();
    private final Set<String> fullOnlyViewTypes = new HashSet<>();
    private final Set<String> simpleViewTypes = new HashSet<>();
    private final Map<String, String> viewTypeInference = new ConcurrentHashMap<>();
    private final Map<String, String> componentInjectionMapping = new ConcurrentHashMap<>();
    // ★ 组件级关键词：这些词出现时更可能是"在当前页面添加组件"而非"创建新页面"
    private final Set<String> componentLikeKeywords = new HashSet<>();
    // ★ 模糊组件建议：当用户输入的组件名不精确时，提供相近建议
    private final Map<String, Map<String, String>> fuzzyComponentSuggestions = new ConcurrentHashMap<>();
    // ★ 新建页面人工确认配置
    private final Map<String, Object> newPageHumanConfirm = new ConcurrentHashMap<>();
    private final Map<String, List<String>> textPatterns = new ConcurrentHashMap<>();
    private final Map<String, Object> ambiguousLevelDetection = new ConcurrentHashMap<>();
    private final List<String> componentHints = new ArrayList<>();
    private final Set<String> fourSeparationActions = new HashSet<>();
    // ★ 变更动作词：Rule 2b/2c/2d中使用的通用变更动作词（添加/增加/修改/调整等），替代4处硬编码
    private final Set<String> mutationActions = new HashSet<>();
    // ★ 添加类动作词：Rule 2f中使用的添加类动作词（添加/增加/加个/新增等），替代硬编码
    private final Set<String> additionActions = new HashSet<>();
    // ★ 作用域介词：Rule 2b中的[为给在对帮]模式字符，替代正则硬编码
    private final Set<String> scopedPrepositions = new HashSet<>();
    // ★ 布局优化动作词：Rule 2e中使用的布局优化动词（优化/增强/改善/重排）
    private final Set<String> layoutOptimizationActions = new HashSet<>();
    // ★ 布局优化目标词：Rule 2e中使用的布局目标名词（布局/表单布局/排版）
    private final Set<String> layoutOptimizationTargets = new HashSet<>();
    // ★ 表单信号词：Level 1校验时排除ToolBar注入的表单信号（单/表/申请/录入等）
    private final Set<String> formSignals = new HashSet<>();
    // ★ 降级意图关键词规则：替代 inferFallbackIntent 硬编码
    private final List<FallbackIntentRule> fallbackIntentRules = new ArrayList<>();
    // ★ 系统级信号词：替代 hasSystemLevelSignal 硬编码
    private final Set<String> systemLevelSignals = new HashSet<>();
    // ★ 疑问/投诉模式：替代 isQuestionOrComplaint 硬编码
    private final Set<String> questionWords = new HashSet<>();
    private final Set<String> negationActionPatterns = new HashSet<>();
    private final Set<String> contrastPatterns = new HashSet<>();
    private final Set<String> checkKeywords = new HashSet<>();
    private final Map<String, Object> ragConfig = new ConcurrentHashMap<>();
    // ★ 新增：场景路由配置（替代 RadChatScene 硬编码）
    private final Map<String, Object> sceneRouting = new ConcurrentHashMap<>();
    // ★ 新增：意图提示配置（替代 StudioChatController 硬编码）
    private final Map<String, Object> intentHint = new ConcurrentHashMap<>();
    // ★ 新增：意图解析配置（LLM降级流程）
    private final Map<String, Object> intentResolution = new ConcurrentHashMap<>();
    // ★ 新增：首轮意图分发守卫配置
    private final Map<String, Object> firstRoundGuard = new ConcurrentHashMap<>();
    // ★ 新增：设计推理配置（替代 buildDesignReasoning 硬编码）
    private final Map<String, Object> designReasoning = new ConcurrentHashMap<>();
    // ★ 四分离降级配置（替代 FourSeparationStage 硬编码）
    private final Map<String, Object> fallbackConfig = new ConcurrentHashMap<>();
    // ★ 新增：字段语义推断配置（替代各Step硬编码的字段类型推断）
    private final Map<String, String> fieldTypeMap = new ConcurrentHashMap<>();
    private final Map<String, String> comboInputTypeMap = new ConcurrentHashMap<>();
    private final Map<String, String> columnWidthMap = new ConcurrentHashMap<>();
    private final Map<String, String> fieldKeywordTypeMap = new ConcurrentHashMap<>();
    private String defaultFieldType = "INPUT";
    private String defaultColumnWidth = "200px";
    // ★ 校验白名单（替代各Step硬编码）
    private final Set<String> validFieldTypes = new HashSet<>();
    private final Set<String> validComponentTypes = new HashSet<>();
    public List<String> excludeFromLayoutUpgrade = new ArrayList<>();
    // ★ 编译前校验配置（替代NlpPreBuildValidator硬编码）
    private final Map<String, Object> preBuildValidation = new ConcurrentHashMap<>();
    // ★ workMode步骤映射（单一数据源，替代NlpPipeline硬编码）
    private final Map<String, Object> workModeStepMapping = new ConcurrentHashMap<>();

    // ★ SG知识桥接（逐步替代本地JSON直接读取）
    private volatile SgKnowledgeBridge sgBridge;

    // 内部类：意图定义
    public static class IntentDef {
        private final List<String> examples;
        private final Map<String, Integer> keywords;

        public IntentDef(List<String> examples, Map<String, Integer> keywords) {
            this.examples = examples != null ? examples : Collections.emptyList();
            this.keywords = keywords != null ? keywords : Collections.emptyMap();
        }

        public List<String> getExamples() {
            return examples;
        }

        public Map<String, Integer> getKeywords() {
            return keywords;
        }
    }

    /** 降级意图规则：关键词组→意图映射 */
    public static class FallbackIntentRule {
        private final List<String> keywords;
        private final String intent;
        private final int priority;
        private final String description;

        public FallbackIntentRule(List<String> keywords, String intent, int priority, String description) {
            this.keywords = keywords != null ? keywords : Collections.emptyList();
            this.intent = intent;
            this.priority = priority;
            this.description = description;
        }

        public List<String> getKeywords() { return keywords; }
        public String getIntent() { return intent; }
        public int getPriority() { return priority; }
        public String getDescription() { return description; }
    }

    private IntentKnowledgeConfig() {
        loadConfig();
    }

    public static IntentKnowledgeConfig getInstance() {
        if (INSTANCE == null) {
            synchronized (IntentKnowledgeConfig.class) {
                if (INSTANCE == null) {
                    INSTANCE = new IntentKnowledgeConfig();
                }
            }
        }
        return INSTANCE;
    }

    /**
     * 重新加载配置（支持热更新）
     */
    public static void reload() {
        synchronized (IntentKnowledgeConfig.class) {
            SgKnowledgeBridge oldBridge = INSTANCE != null ? INSTANCE.sgBridge : null;
            IntentKnowledgeConfig newInstance = new IntentKnowledgeConfig();
            if (oldBridge != null) {
                newInstance.sgBridge = oldBridge;
            }
            INSTANCE = newInstance;
        }
        log.info("[IntentKnowledgeConfig] 配置已重新加载");
    }

    @SuppressWarnings("unchecked")
    private void loadConfig() {
        try {
            ObjectMapper mapper = new ObjectMapper();
            InputStream is = getClass().getClassLoader().getResourceAsStream(CONFIG_PATH);
            if (is == null) {
                log.warn("[IntentKnowledgeConfig] 配置文件未找到: {}, 使用空配置", CONFIG_PATH);
                return;
            }
            Map<String, Object> config = mapper.readValue(is, Map.class);

            // 加载 buildLevelKeywords
            Map<String, List<String>> blk = (Map<String, List<String>>) config.get("buildLevelKeywords");
            if (blk != null) {
                blk.forEach((k, v) -> buildLevelKeywords.put(k, new HashSet<>(v)));
            }

            // 加载简单集合
            loadStringSet(config, "currentPageKeywords", currentPageKeywords);
            loadStringSet(config, "injectActionPrefixes", injectActionPrefixes);
            loadStringSet(config, "newModuleSignals", newModuleSignals);
            loadStringSet(config, "bpmKeywords", bpmKeywords);
            loadStringSet(config, "bpmProcessPatterns", bpmProcessPatterns);
            loadStringSet(config, "bpmBizActions", bpmBizActions);
            loadStringSet(config, "componentHints", componentHints);
            loadStringSet(config, "fourSeparationActions", fourSeparationActions);
            loadStringSet(config, "mutationActions", mutationActions);
            loadStringSet(config, "additionActions", additionActions);
            loadStringSet(config, "scopedPrepositions", scopedPrepositions);
            loadStringSet(config, "layoutOptimizationActions", layoutOptimizationActions);
            loadStringSet(config, "layoutOptimizationTargets", layoutOptimizationTargets);
            loadStringSet(config, "formSignals", formSignals);

            // ★ 加载降级意图关键词规则（替代 inferFallbackIntent 硬编码）
            Object fik = config.get("fallbackIntentKeywords");
            if (fik instanceof Map) {
                Map<String, Object> fikm = (Map<String, Object>) fik;
                Object rules = fikm.get("rules");
                if (rules instanceof List) {
                    for (Object r : (List<?>) rules) {
                        if (r instanceof Map) {
                            Map<String, Object> rm = (Map<String, Object>) r;
                            List<String> kws = (List<String>) rm.get("keywords");
                            String intent = rm.get("intent") != null ? rm.get("intent").toString() : null;
                            int pri = rm.get("priority") instanceof Number ? ((Number) rm.get("priority")).intValue() : 99;
                            String desc = rm.get("description") != null ? rm.get("description").toString() : "";
                            if (intent != null && kws != null) {
                                fallbackIntentRules.add(new FallbackIntentRule(kws, intent, pri, desc));
                            }
                        }
                    }
                    fallbackIntentRules.sort(Comparator.comparingInt(FallbackIntentRule::getPriority));
                }
            }

            // ★ 加载系统级信号词（替代 hasSystemLevelSignal 硬编码）
            loadStringSet(config, "systemLevelSignals", systemLevelSignals);

            // ★ 加载疑问/投诉模式（替代 isQuestionOrComplaint 硬编码）
            Object qcp = config.get("questionComplaintPatterns");
            if (qcp instanceof Map) {
                Map<String, Object> qcpm = (Map<String, Object>) qcp;
                loadStringSetFromMap(qcpm, "questionWords", questionWords);
                loadStringSetFromMap(qcpm, "negationActionPatterns", negationActionPatterns);
                loadStringSetFromMap(qcpm, "contrastPatterns", contrastPatterns);
                loadStringSetFromMap(qcpm, "checkKeywords", checkKeywords);
            }

            // 加载 crudDetection
            Object cd = config.get("crudDetection");
            if (cd instanceof Map) crudDetection.putAll((Map<String, Object>) cd);

            // 加载 intentKeywords
            Map<String, Map<String, Object>> ik = (Map<String, Map<String, Object>>) config.get("intentKeywords");
            if (ik != null) {
                ik.forEach((intentId, def) -> {
                    List<String> examples = (List<String>) def.get("examples");
                    Map<String, Number> kwMap = (Map<String, Number>) def.get("keywords");
                    Map<String, Integer> keywords = new HashMap<>();
                    if (kwMap != null) {
                        kwMap.forEach((k, v) -> keywords.put(k, v.intValue()));
                    }
                    intentKeywords.put(intentId, new IntentDef(examples, keywords));
                });
            }

            // 加载 componentTypeMapping
            Map<String, Map<String, String>> ctm = (Map<String, Map<String, String>>) config.get("componentTypeMapping");
            if (ctm != null) {
                Map<String, String> itm = ctm.get("intentTypeMap");
                if (itm != null) intentTypeMap.putAll(itm);
                Map<String, String> ktm = ctm.get("keywordTypeMap");
                if (ktm != null) keywordTypeMap.putAll(ktm);
                Map<String, String> cgtm = ctm.get("configGeneratorTypeMap");
                if (cgtm != null) configGeneratorTypeMap.putAll(cgtm);
            }

            // 加载 sceneDispatch
            Map<String, Map<String, Object>> sd = (Map<String, Map<String, Object>>) config.get("sceneDispatch");
            if (sd != null) sceneDispatch.putAll(sd);

            // 加载 viewTypeMappings
            Map<String, Object> vtm = (Map<String, Object>) config.get("viewTypeMappings");
            if (vtm != null) {
                List<String> fovt = (List<String>) vtm.get("fullOnlyViewTypes");
                if (fovt != null) fullOnlyViewTypes.addAll(fovt);
                List<String> svt = (List<String>) vtm.get("simpleViewTypes");
                if (svt != null) simpleViewTypes.addAll(svt);
                Map<String, String> vti = (Map<String, String>) vtm.get("viewTypeInference");
                if (vti != null) viewTypeInference.putAll(vti);
            }

            // 加载 componentInjectionMapping
            Map<String, String> cim = (Map<String, String>) config.get("componentInjectionMapping");
            if (cim != null) componentInjectionMapping.putAll(cim);

            // ★ 加载 componentLikeKeywords
            loadStringSet(config, "componentLikeKeywords", componentLikeKeywords);

            // ★ 加载 fuzzyComponentSuggestions
            Map<String, Map<String, String>> fcs = (Map<String, Map<String, String>>) config.get("fuzzyComponentSuggestions");
            if (fcs != null) fuzzyComponentSuggestions.putAll(fcs);

            // ★ 加载 newPageHumanConfirm
            Object npc = config.get("newPageHumanConfirm");
            if (npc instanceof Map) newPageHumanConfirm.putAll((Map<String, Object>) npc);

            // 加载 textPatterns
            Map<String, List<String>> tp = (Map<String, List<String>>) config.get("textPatterns");
            if (tp != null) textPatterns.putAll(tp);

            // 加载 ambiguousLevelDetection
            Object ald = config.get("ambiguousLevelDetection");
            if (ald instanceof Map) ambiguousLevelDetection.putAll((Map<String, Object>) ald);

            // 加载 ragConfig
            Object rc = config.get("ragConfig");
            if (rc instanceof Map) ragConfig.putAll((Map<String, Object>) rc);

            // ★ 加载 sceneRouting
            Object sr = config.get("sceneRouting");
            if (sr instanceof Map) sceneRouting.putAll((Map<String, Object>) sr);

            // ★ 加载 intentHint
            Object ih = config.get("intentHint");
            if (ih instanceof Map) intentHint.putAll((Map<String, Object>) ih);

            // ★ 加载 intentResolution
            Object irs = config.get("intentResolution");
            if (irs instanceof Map) intentResolution.putAll((Map<String, Object>) irs);

            // ★ 加载 firstRoundGuard
            Object frg = config.get("firstRoundGuard");
            if (frg instanceof Map) firstRoundGuard.putAll((Map<String, Object>) frg);

            // 加载 designReasoning 配置
            Object dr = config.get("designReasoning");
            if (dr instanceof Map) designReasoning.putAll((Map<String, Object>) dr);

            // ★ 加载四分离降级配置
            Object fc = config.get("fallbackConfig");
            if (fc instanceof Map) fallbackConfig.putAll((Map<String, Object>) fc);

            // ★ 加载 fieldSemantic 配置（替代各Step硬编码）
            Object fs = config.get("fieldSemantic");
            if (fs instanceof Map) {
                Map<String, Object> fsm = (Map<String, Object>) fs;
                Map<String, String> ftm = (Map<String, String>) fsm.get("fieldTypeMap");
                if (ftm != null) fieldTypeMap.putAll(ftm);
                Map<String, String> citm = (Map<String, String>) fsm.get("comboInputTypeMap");
                if (citm != null) comboInputTypeMap.putAll(citm);
                Map<String, String> cwm = (Map<String, String>) fsm.get("columnWidthMap");
                if (cwm != null) columnWidthMap.putAll(cwm);
                Map<String, String> fktm = (Map<String, String>) fsm.get("fieldKeywordTypeMap");
                if (fktm != null) fieldKeywordTypeMap.putAll(fktm);
                Object dft = fsm.get("defaultFieldType");
                if (dft != null) defaultFieldType = dft.toString();
                Object dcw = fsm.get("defaultColumnWidth");
                if (dcw != null) defaultColumnWidth = dcw.toString();
            }

            // ★ 加载校验白名单
            Object vt = config.get("validation");
            if (vt instanceof Map) {
                Map<String, Object> vm = (Map<String, Object>) vt;
                Object vft = vm.get("validFieldTypes");
                if (vft instanceof List) ((List<String>) vft).forEach(validFieldTypes::add);
                Object vct = vm.get("validComponentTypes");
                if (vct instanceof List) ((List<String>) vct).forEach(validComponentTypes::add);
                // ★ 加载编译前校验配置
                Object pbv = vm.get("preBuildValidation");
                if (pbv instanceof Map) preBuildValidation.putAll((Map<String, Object>) pbv);
            }

            // ★ 加载 workModeStepMapping（单一数据源）
            Object wmsm = config.get("workModeStepMapping");
            if (wmsm instanceof Map) workModeStepMapping.putAll((Map<String, Object>) wmsm);

            // ★ 加载 excludeFromLayoutUpgrade（替代ConfigGenerationStep硬编码排除列表）
            loadStringList(config, "excludeFromLayoutUpgrade", excludeFromLayoutUpgrade);

            log.info("[IntentKnowledgeConfig] 配置加载完成: buildLevelKeywords={}, intentKeywords={}, sceneDispatch={}, componentInjectionMapping={}, sceneRouting={}, intentHint={}, intentResolution={}, firstRoundGuard={}, designReasoning={}",
                    buildLevelKeywords.size(), intentKeywords.size(), sceneDispatch.size(), componentInjectionMapping.size(),
                    sceneRouting.size(), intentHint.size(), intentResolution.size(), firstRoundGuard.size(), designReasoning.size());

        } catch (Exception e) {
            log.error("[IntentKnowledgeConfig] 配置加载失败: {}", e.getMessage(), e);
        }
    }

    private void loadStringSet(Map<String, Object> config, String key, Collection<String> target) {
        Object val = config.get(key);
        if (val instanceof List) {
            ((List<String>) val).forEach(v -> target.add(v));
        }
    }

    @SuppressWarnings("unchecked")
    private void loadStringSetFromMap(Map<String, Object> config, String key, Collection<String> target) {
        Object val = config.get(key);
        if (val instanceof List) {
            ((List<String>) val).forEach(v -> target.add(v));
        }
    }

    private void loadStringList(Map<String, Object> config, String key, List<String> target) {
        Object val = config.get(key);
        if (val instanceof List) {
            target.addAll((List<String>) val);
        }
    }

    // ========== Getter 方法 ==========

    public Set<String> getBuildLevelKeywords(String level) {
        return buildLevelKeywords.getOrDefault(level, Collections.emptySet());
    }

    public Set<String> getCurrentPageKeywords() {
        return currentPageKeywords;
    }

    public Set<String> getInjectActionPrefixes() {
        return injectActionPrefixes;
    }

    public Set<String> getNewModuleSignals() {
        return newModuleSignals;
    }

    public Set<String> getBpmKeywords() {
        return bpmKeywords;
    }

    public Set<String> getBpmProcessPatterns() {
        return bpmProcessPatterns;
    }

    public Set<String> getBpmBizActions() {
        return bpmBizActions;
    }

    public Map<String, Object> getCrudDetection() {
        return crudDetection;
    }

    public Map<String, IntentDef> getIntentKeywords() {
        return intentKeywords;
    }

    public Map<String, String> getIntentTypeMap() {
        return intentTypeMap;
    }

    public Map<String, String> getKeywordTypeMap() {
        return keywordTypeMap;
    }

    public Map<String, String> getConfigGeneratorTypeMap() {
        return configGeneratorTypeMap;
    }

    public Map<String, Map<String, Object>> getSceneDispatch() {
        return sceneDispatch;
    }

    public Set<String> getFullOnlyViewTypes() {
        return fullOnlyViewTypes;
    }

    public Set<String> getSimpleViewTypes() {
        return simpleViewTypes;
    }

    public Map<String, String> getViewTypeInference() {
        return viewTypeInference;
    }

    public Map<String, String> getComponentInjectionMapping() {
        return componentInjectionMapping;
    }

    public Set<String> getComponentLikeKeywords() {
        return componentLikeKeywords;
    }

    public Map<String, Map<String, String>> getFuzzyComponentSuggestions() {
        return fuzzyComponentSuggestions;
    }

    public Map<String, Object> getNewPageHumanConfirm() {
        return newPageHumanConfirm;
    }

    /**
     * ★ 组件级关键词检测：查询是否包含组件级关键词（分页栏/搜索框/工具栏等）
     * 返回匹配到的组件级关键词，用于增强 detectCurrentPageIntent 判定
     */
    public String detectComponentLikeKeyword(String query) {
        if (query == null || query.isEmpty()) return null;
        String lower = query.toLowerCase();
        // 优先匹配长关键词（如"分页栏"优先于"分页"）
        String bestMatch = null;
        int bestLen = 0;
        for (String keyword : componentLikeKeywords) {
            if (lower.contains(keyword.toLowerCase()) && keyword.length() > bestLen) {
                bestMatch = keyword;
                bestLen = keyword.length();
            }
        }
        return bestMatch;
    }

    /**
     * ★ 从 componentInjectionMapping 推断组件类型（支持模糊匹配）
     */
    public String inferComponentFromMapping(String query) {
        if (query == null || query.isEmpty()) return null;
        String lower = query.toLowerCase();
        String bestKey = null;
        int bestLen = 0;
        for (Map.Entry<String, String> entry : componentInjectionMapping.entrySet()) {
            if (lower.contains(entry.getKey().toLowerCase()) && entry.getKey().length() > bestLen) {
                bestKey = entry.getKey();
                bestLen = entry.getKey().length();
            }
        }
        return bestKey != null ? componentInjectionMapping.get(bestKey) : null;
    }

    /**
     * ★ 模糊组件建议：当用户输入的组件名不精确时，查找最相近的建议
     */
    public String getFuzzySuggestionMessage(String keyword) {
        if (keyword == null) return null;
        Map<String, String> suggestion = fuzzyComponentSuggestions.get(keyword);
        if (suggestion != null) {
            return suggestion.getOrDefault("message", null);
        }
        return null;
    }

    /**
     * ★ 获取新建页面确认配置值
     */
    public boolean isNewPageHumanConfirmEnabled() {
        Object val = newPageHumanConfirm.get("enabled");
        return val instanceof Boolean ? (Boolean) val : false;
    }

    public boolean isNewPageHumanConfirmTriggerWhenComponentLike() {
        Object val = newPageHumanConfirm.get("triggerWhenComponentLike");
        return val instanceof Boolean ? (Boolean) val : true;
    }

    public String getNewPageConfirmMessage() {
        Object val = newPageHumanConfirm.get("confirmMessage");
        return val instanceof String ? (String) val :
                "检测到您输入的\"{keyword}\"更像是页面组件。{suggestion}\n您是要：\nA. 在当前页面添加{componentName}\nB. 创建一个新的{keyword}页面\n请选择 A 或 B，或描述您的具体需求。";
    }

    public int getNewPageConfirmTimeoutSeconds() {
        Object val = newPageHumanConfirm.get("timeoutSeconds");
        return val instanceof Number ? ((Number) val).intValue() : 120;
    }

    public String getNewPageConfirmDefaultChoice() {
        Object val = newPageHumanConfirm.get("defaultChoiceOnTimeout");
        return val instanceof String ? (String) val : "A";
    }

    public Map<String, List<String>> getTextPatterns() {
        return textPatterns;
    }

    public Map<String, Object> getAmbiguousLevelDetection() {
        return ambiguousLevelDetection;
    }

    public List<String> getComponentHints() {
        return componentHints;
    }

    public Set<String> getFourSeparationActions() {
        return fourSeparationActions;
    }

    /** 变更动作词：Rule 2b/2c/2d通用变更动作词（添加/增加/修改/调整/优化/补/设置/关联/触发/绑定等） */
    public Set<String> getMutationActions() {
        return mutationActions;
    }

    /** 添加类动作词：Rule 2f专用的添加类动作词（添加/增加/加个/加一/新增/插入） */
    public Set<String> getAdditionActions() {
        return additionActions;
    }

    /** 作用域介词：Rule 2b中[为给在对帮]模式字符 */
    public Set<String> getScopedPrepositions() {
        return scopedPrepositions;
    }

    /** 布局优化动作词：Rule 2e中使用的布局优化动词（优化/增强/改善/重排） */
    public Set<String> getLayoutOptimizationActions() {
        return layoutOptimizationActions;
    }

    /** 布局优化目标词：Rule 2e中使用的布局目标名词（布局/表单布局/排版） */
    public Set<String> getLayoutOptimizationTargets() {
        return layoutOptimizationTargets;
    }

    /** 表单信号词：Level 1校验时排除ToolBar注入的表单信号（单/表/申请/录入等） */
    public Set<String> getFormSignals() {
        return formSignals;
    }

    /** 降级意图规则列表（按priority排序） */
    public List<FallbackIntentRule> getFallbackIntentRules() {
        return fallbackIntentRules;
    }

    /** 系统级信号词集合 */
    public Set<String> getSystemLevelSignals() {
        return systemLevelSignals;
    }

    /** 疑问词集合 */
    public Set<String> getQuestionWords() {
        return questionWords;
    }

    /** 否定动作模式集合 */
    public Set<String> getNegationActionPatterns() {
        return negationActionPatterns;
    }

    /** 转折模式集合 */
    public Set<String> getContrastPatterns() {
        return contrastPatterns;
    }

    /** 检查/排查关键词集合 */
    public Set<String> getCheckKeywords() {
        return checkKeywords;
    }

    public Map<String, Object> getRagConfig() {
        return ragConfig;
    }

    public List<String> getExcludeFromLayoutUpgrade() {
        return excludeFromLayoutUpgrade;
    }

    public String getRagConfigString(String key, String defaultValue) {
        Object val = ragConfig.get(key);
        return val != null ? val.toString() : defaultValue;
    }

    public double getRagConfigDouble(String key, double defaultValue) {
        Object val = ragConfig.get(key);
        return val instanceof Number ? ((Number) val).doubleValue() : defaultValue;
    }

    public int getRagConfigInt(String key, int defaultValue) {
        Object val = ragConfig.get(key);
        return val instanceof Number ? ((Number) val).intValue() : defaultValue;
    }

    public Map<String, Object> getSceneRouting() {
        return sceneRouting;
    }

    public Map<String, Object> getIntentHint() {
        return intentHint;
    }

    public Map<String, Object> getIntentResolution() {
        return intentResolution;
    }

    public Map<String, Object> getFirstRoundGuard() {
        return firstRoundGuard;
    }

    /**
     * 获取场景路由子配置
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> getSceneRoutingSection(String section) {
        Object sec = sceneRouting.get(section);
        return sec instanceof Map ? (Map<String, Object>) sec : Collections.emptyMap();
    }

    /**
     * 获取场景路由字符串列表
     */
    @SuppressWarnings("unchecked")
    public List<String> getSceneRoutingStringList(String section, String key) {
        Object sec = sceneRouting.get(section);
        if (!(sec instanceof Map)) return Collections.emptyList();
        Object val = ((Map<String, Object>) sec).get(key);
        return val instanceof List ? (List<String>) val : Collections.emptyList();
    }

    /**
     * 获取场景路由中的Map列表（用于exclusionRules/combinationPatterns等结构化配置）
     */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> getSceneRoutingMapList(String section, String key) {
        Object sec = sceneRouting.get(section);
        if (!(sec instanceof Map)) return Collections.emptyList();
        Object val = ((Map<String, Object>) sec).get(key);
        return val instanceof List ? (List<Map<String, Object>>) val : Collections.emptyList();
    }

    /**
     * 获取意图提示字符串列表
     */
    @SuppressWarnings("unchecked")
    public List<String> getIntentHintStringList(String key) {
        Object val = intentHint.get(key);
        return val instanceof List ? (List<String>) val : Collections.emptyList();
    }

    /**
     * 获取意图提示标签映射
     */
    @SuppressWarnings("unchecked")
    public Map<String, String> getIntentHintLabels() {
        Object val = intentHint.get("intentLabels");
        return val instanceof Map ? (Map<String, String>) val : Collections.emptyMap();
    }

    /**
     * 获取意图解析配置值
     */
    public String getIntentResolutionString(String key, String defaultValue) {
        Object val = intentResolution.get(key);
        return val != null ? val.toString() : defaultValue;
    }

    public double getIntentResolutionDouble(String key, double defaultValue) {
        Object val = intentResolution.get(key);
        return val instanceof Number ? ((Number) val).doubleValue() : defaultValue;
    }

    public int getIntentResolutionInt(String key, int defaultValue) {
        Object val = intentResolution.get(key);
        return val instanceof Number ? ((Number) val).intValue() : defaultValue;
    }

    /**
     * 获取首轮守卫配置值
     */
    public boolean getFirstRoundGuardBool(String key, boolean defaultValue) {
        Object val = firstRoundGuard.get(key);
        return val instanceof Boolean ? (Boolean) val : defaultValue;
    }

    public int getFirstRoundGuardInt(String key, int defaultValue) {
        Object val = firstRoundGuard.get(key);
        return val instanceof Number ? ((Number) val).intValue() : defaultValue;
    }

    @SuppressWarnings("unchecked")
    public List<String> getFirstRoundGuardStringList(String key) {
        Object val = firstRoundGuard.get(key);
        return val instanceof List ? (List<String>) val : Collections.emptyList();
    }

    /**
     * 获取意图解析前端状态事件映射
     */
    @SuppressWarnings("unchecked")
    public Map<String, String> getIntentResolutionStatusEvents() {
        Object val = intentResolution.get("frontendStatusEvents");
        return val instanceof Map ? (Map<String, String>) val : Collections.emptyMap();
    }

    // ==================== 设计推理配置 ====================

    public Map<String, Object> getDesignReasoning() {
        return designReasoning;
    }

    // ==================== 四分离降级配置 ====================

    @SuppressWarnings("unchecked")
    public Map<String, Object> getFallbackConfig() {
        return fallbackConfig;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> getFallbackStyles(String componentType) {
        Object styles = fallbackConfig.get("styles");
        if (styles instanceof Map) {
            Object val = ((Map<String, Object>) styles).get(componentType);
            return val instanceof Map ? (Map<String, Object>) val : null;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public Map<String, String> getFallbackEvents(String componentType) {
        Object events = fallbackConfig.get("events");
        if (events instanceof Map) {
            Object val = ((Map<String, Object>) events).get(componentType);
            return val instanceof Map ? (Map<String, String>) val : null;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public List<String> getFallbackCrudOperations(String componentType) {
        Object behaviors = fallbackConfig.get("behaviors");
        if (behaviors instanceof Map) {
            Object compBeh = ((Map<String, Object>) behaviors).get(componentType);
            if (compBeh instanceof Map) {
                Object ops = ((Map<String, Object>) compBeh).get("crudOperations");
                return ops instanceof List ? (List<String>) ops : null;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, String>> getFallbackApiCallers(String componentType) {
        Object behaviors = fallbackConfig.get("behaviors");
        if (behaviors instanceof Map) {
            Object compBeh = ((Map<String, Object>) behaviors).get(componentType);
            if (compBeh instanceof Map) {
                Object ac = ((Map<String, Object>) compBeh).get("apiCallers");
                return ac instanceof List ? (List<Map<String, String>>) ac : null;
            }
        }
        return null;
    }

    /**
     * 获取组件描述
     */
    @SuppressWarnings("unchecked")
    public String getComponentDescription(String componentType) {
        Object desc = designReasoning.get("componentDescriptions");
        if (desc instanceof Map) {
            Object val = ((Map<String, Object>) desc).get(componentType);
            return val instanceof String ? (String) val : null;
        }
        return null;
    }

    /**
     * 获取四分离规划
     */
    @SuppressWarnings("unchecked")
    public List<String> getFourSeparationPlan(String componentType) {
        Object plans = designReasoning.get("fourSeparationPlans");
        if (plans instanceof Map) {
            Object val = ((Map<String, Object>) plans).get(componentType);
            if (val instanceof List) return (List<String>) val;
            // 降级到 _default
            Object def = ((Map<String, Object>) plans).get("_default");
            return def instanceof List ? (List<String>) def : Collections.emptyList();
        }
        return Collections.emptyList();
    }

    /**
     * 获取交互事件描述
     */
    @SuppressWarnings("unchecked")
    public String getInteractionEvents(String componentType) {
        Object events = designReasoning.get("interactionEvents");
        if (events instanceof Map) {
            Object val = ((Map<String, Object>) events).get(componentType);
            if (val instanceof String) return (String) val;
            Object def = ((Map<String, Object>) events).get("_default");
            return def instanceof String ? (String) def : "标准交互事件";
        }
        return "标准交互事件";
    }

    /**
     * 获取语义字段推断
     */
    @SuppressWarnings("unchecked")
    public Map<String, String> getSemanticFieldInference() {
        Object inf = designReasoning.get("semanticFieldInference");
        return inf instanceof Map ? (Map<String, String>) inf : Collections.emptyMap();
    }

    // ==================== 字段语义推断（替代各Step硬编码） ====================

    /**
     * 从字段名推断组件类型（如 COMBOINPUT/RICHEDITOR/CHECKBOX/INPUT）
     * ★ 修复: 支持长关键词优先+精确匹配优先，避免 contains 误判
     */
    public String inferFieldType(String fieldName) {
        if (fieldName == null) return defaultFieldType;
        String lower = fieldName.toLowerCase();
        
        // ★ Step 1: 精确匹配优先（完全相等）
        for (Map.Entry<String, String> entry : fieldTypeMap.entrySet()) {
            if (lower.equals(entry.getKey().toLowerCase())) {
                return entry.getValue();
            }
        }
        
        // ★ Step 2: 长关键词优先（按长度降序匹配，避免短关键词误判）
        List<Map.Entry<String, String>> sortedEntries = new ArrayList<>(fieldTypeMap.entrySet());
        sortedEntries.sort((a, b) -> b.getKey().length() - a.getKey().length());
        
        for (Map.Entry<String, String> entry : sortedEntries) {
            if (lower.contains(entry.getKey().toLowerCase())) {
                return entry.getValue();
            }
        }
        
        return defaultFieldType;
    }

    /**
     * 从字段名推断 ComboInputType 子类型（如 date/time/number/combobox/text）
     * ★ 修复: 支持长关键词优先+精确匹配优先
     */
    public String inferComboInputType(String fieldName) {
        if (fieldName == null) return null;
        String lower = fieldName.toLowerCase();
        
        // ★ Step 1: 精确匹配优先
        for (Map.Entry<String, String> entry : comboInputTypeMap.entrySet()) {
            if (lower.equals(entry.getKey().toLowerCase())) {
                return entry.getValue();
            }
        }
        
        // ★ Step 2: 长关键词优先
        List<Map.Entry<String, String>> sortedEntries = new ArrayList<>(comboInputTypeMap.entrySet());
        sortedEntries.sort((a, b) -> b.getKey().length() - a.getKey().length());
        
        for (Map.Entry<String, String> entry : sortedEntries) {
            if (lower.contains(entry.getKey().toLowerCase())) {
                return entry.getValue();
            }
        }
        
        return null;
    }

    /**
     * 从字段名推断列宽（如 "80px"/"120px"/"300px"）
     */
    public String inferColumnWidth(String caption) {
        if (caption == null) return defaultColumnWidth;
        for (Map.Entry<String, String> entry : columnWidthMap.entrySet()) {
            if (caption.contains(entry.getKey())) return entry.getValue();
        }
        return defaultColumnWidth;
    }

    /**
     * 从英文字段关键词推断 comboInputType（如 date→date, number→number, status→combobox）
     */
    public String inferFieldKeywordType(String keyword) {
        if (keyword == null) return null;
        String lower = keyword.toLowerCase();
        for (Map.Entry<String, String> entry : fieldKeywordTypeMap.entrySet()) {
            if (lower.contains(entry.getKey().toLowerCase())) return entry.getValue();
        }
        return null;
    }

    public Map<String, String> getFieldTypeMap() {
        return Collections.unmodifiableMap(fieldTypeMap);
    }

    public Map<String, String> getComboInputTypeMap() {
        return Collections.unmodifiableMap(comboInputTypeMap);
    }

    public Map<String, String> getColumnWidthMap() {
        return Collections.unmodifiableMap(columnWidthMap);
    }

    public Map<String, String> getFieldKeywordTypeMap() {
        return Collections.unmodifiableMap(fieldKeywordTypeMap);
    }

    public String getDefaultFieldType() {
        return defaultFieldType;
    }

    public String getDefaultColumnWidth() {
        return defaultColumnWidth;
    }

    public Set<String> getValidFieldTypes() {
        return validFieldTypes.isEmpty() ? Set.of("String", "Double", "Integer", "Long", "Date", "LocalDate", "BigDecimal", "Boolean") : validFieldTypes;
    }

    public Set<String> getValidComponentTypes() {
        return validComponentTypes.isEmpty() ? Set.of("INPUT", "COMBOINPUT", "RICHEDITOR", "CHECKBOX", "FILEUPLOAD") : validComponentTypes;
    }

    // ==================== 编译前校验配置（替代NlpPreBuildValidator硬编码） ====================

    public Map<String, Object> getPreBuildValidation() {
        return preBuildValidation;
    }

    /**
     * ★ 获取workMode步骤映射（单一数据源，供NlpPipeline使用）
     */
    public Map<String, Object> getWorkModeStepMapping() {
        return workModeStepMapping;
    }

    /**
     * ★ 从workModeStepMapping解析出指定workMode的步骤order集合
     */
    public Set<Integer> getWorkModeStepOrders(String workMode) {
        Object modeConfig = workModeStepMapping.get(workMode);
        if (modeConfig instanceof Map) {
            Object steps = ((Map<String, Object>) modeConfig).get("steps");
            if (steps instanceof List) {
                Set<Integer> orders = new HashSet<>();
                for (Object s : (List<?>) steps) {
                    if (s instanceof Number) orders.add(((Number) s).intValue());
                }
                return orders;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public Set<String> getActionRequiredTypes() {
        Object val = preBuildValidation.get("actionRequiredTypes");
        if (val instanceof List) return new HashSet<>((List<String>) val);
        return Set.of("FormLayout", "TreeGrid", "NavTree", "Gallery", "NavGroup");
    }

    @SuppressWarnings("unchecked")
    public Set<String> getPreBuildFieldTypes() {
        Object val = preBuildValidation.get("fieldTypes");
        if (val instanceof List) return new HashSet<>((List<String>) val);
        return Set.of("TextInput", "NumberInput", "DatePicker", "ComboInput", "TextArea",
                "EmailInput", "CheckBox", "RadioGroup", "Switch", "Label", "PasswordInput", "TimePicker");
    }

    @SuppressWarnings("unchecked")
    public List<String> getTemplateClassNamePatterns() {
        Object val = preBuildValidation.get("templateClassNamePatterns");
        return val instanceof List ? (List<String>) val : List.of("^net\\.ooder\\..*template.*$", "^Template.*$");
    }

    public double getConfidenceThreshold() {
        Object val = preBuildValidation.get("confidenceThreshold");
        return val instanceof Number ? ((Number) val).doubleValue() : 0.3;
    }

    public int getUndoRedoStackThreshold() {
        Object val = preBuildValidation.get("undoRedoStackThreshold");
        return val instanceof Number ? ((Number) val).intValue() : 50;
    }

    @SuppressWarnings("unchecked")
    public Map<String, List<String>> getRequiredUrlsByViewType() {
        Object val = preBuildValidation.get("requiredUrlsByViewType");
        if (val instanceof Map) {
            Map<String, List<String>> result = new LinkedHashMap<>();
            ((Map<String, List<String>>) val).forEach((k, v) -> result.put(k, v));
            return result;
        }
        return Collections.emptyMap();
    }

    // ==================== SG知识桥接（逐步替代本地JSON直接读取） ====================

    /**
     * ★ 设置SG知识桥接适配器
     */
    public void setSgBridge(SgKnowledgeBridge bridge) {
        this.sgBridge = bridge;
        if (bridge != null) {
            bridge.initialize();
            log.info("[IntentKnowledgeConfig] SG知识桥接已设置，已桥接字段数={}，触发reload以应用SG配置", bridge.getBridgedKeys().size());
        }
        reload();
    }

    /**
     * ★ 从SG获取知识配置（优先SG，降级本地）
     */
    @SuppressWarnings("unchecked")
    public <T> T getFromSg(String groupId, String field, T localValue) {
        if (sgBridge != null && sgBridge.isSgAvailable()) {
            try {
                T sgValue = sgBridge.getFromSg(groupId, field, (Class<T>) (localValue != null ? localValue.getClass() : Object.class));
                if (sgValue != null) {
                    return sgValue;
                }
            } catch (Exception e) {
                log.debug("[IntentKnowledgeConfig] SG获取失败: {}.{}, 使用本地值", groupId, field);
            }
        }
        return localValue;
    }

    /**
     * ★ 获取SG知识桥接适配器
     */
    public SgKnowledgeBridge getSgBridge() {
        return sgBridge;
    }

    /**
     * ★ 刷新SG知识（调用方在SG配置变更后调用）
     */
    public void refreshSgKnowledge() {
        if (sgBridge != null) {
            sgBridge.refreshAll();
        }
    }
}
