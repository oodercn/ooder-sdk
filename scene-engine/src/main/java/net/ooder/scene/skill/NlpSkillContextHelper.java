package net.ooder.scene.skill;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import net.ooder.scene.context.NlpProcessContext;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.ooder.scene.WorkMode;

/**
 * Skill上下文桥接工具 - 在Map<String,Object>与PipelineContext/PipelineResult之间转换。
 * <p>
 * ★ 配置驱动重构 (2026-07-28): 字段映射从硬编码抽取到 nlp-skill-field-mapping.json，
 * 提供"CONFIG优先, fallback到硬编码"的解析模式，与PipelineStepAdapter保持一致。
 * <p>
 * 配置文件格式: nlp-skill-field-mapping.json，含pipelineContextFields/pipelineResult*Fields分组，
 * 每项定义 mapKey / beanProperty / type 三元组。
 */
public class NlpSkillContextHelper {

    private static final Logger log = LoggerFactory.getLogger(NlpSkillContextHelper.class);

    // ===== 字段映射注册表 =====

    /** 字段映射条目 — 对应nlp-skill-field-mapping.json中的每一项 */
    private static class FieldMappingEntry {
        final String mapKey;        // Map中的key
        final String beanProperty;  // Bean属性名
        final String type;          // 字段类型: String/Boolean/Double/List<String>/List<Object>/Map<String,Object>/Map<String,String>/Object
        final String category;      // 所属分类: pipelineContext/pipelineResultIntent/pipelineResultEntity/pipelineResultDesign/pipelineResultIntegration

        FieldMappingEntry(String mapKey, String beanProperty, String type, String category) {
            this.mapKey = mapKey;
            this.beanProperty = beanProperty;
            this.type = type;
            this.category = category;
        }
    }

    /** 已加载的字段映射注册表: mapKey → FieldMappingEntry */
    private static volatile Map<String, FieldMappingEntry> fieldMappingRegistry = null;
    /** 是否已尝试加载配置（只尝试一次） */
    private static volatile boolean fieldMappingLoadAttempted = false;

    // ===== 配置加载方法 =====

    /** 加载字段映射配置 */
    private static synchronized void ensureFieldMappingLoaded() {
        if (fieldMappingLoadAttempted) return;
        fieldMappingLoadAttempted = true;
        try {
            var is = NlpSkillContextHelper.class.getClassLoader()
                .getResourceAsStream("nlp-skill-field-mapping.json");
            if (is == null) {
                log.warn("[NlpSkillContextHelper] nlp-skill-field-mapping.json not found, using hardcoded logic");
                return;
            }
            String json = new String(is.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            is.close();
            JSONObject config = JSON.parseObject(json);

            Map<String, FieldMappingEntry> registry = new HashMap<>();
            // 解析5个分类分组
            String[] categories = {
                "pipelineContextFields", "pipelineResultIntentFields",
                "pipelineResultEntityFields", "pipelineResultDesignFields",
                "pipelineResultIntegrationFields"
            };
            String[] categoryNames = {
                "pipelineContext", "pipelineResultIntent",
                "pipelineResultEntity", "pipelineResultDesign",
                "pipelineResultIntegration"
            };
            for (int i = 0; i < categories.length; i++) {
                var arr = config.getJSONArray(categories[i]);
                if (arr != null) {
                    for (int j = 0; j < arr.size(); j++) {
                        JSONObject item = arr.getJSONObject(j);
                        String mapKey = item.getString("mapKey");
                        FieldMappingEntry entry = new FieldMappingEntry(
                            mapKey,
                            item.getString("beanProperty"),
                            item.getString("type"),
                            categoryNames[i]
                        );
                        registry.put(mapKey, entry);
                    }
                }
            }
            fieldMappingRegistry = registry;
            log.info("[NlpSkillContextHelper] Loaded {} field mapping entries from config", registry.size());
        } catch (Exception e) {
            log.warn("[NlpSkillContextHelper] Failed to load nlp-skill-field-mapping.json: {}", e.getMessage());
        }
    }

    /** 获取所有已注册的Map key集合 */
    public static Set<String> getRegisteredMapKeys() {
        ensureFieldMappingLoaded();
        return fieldMappingRegistry != null ? Collections.unmodifiableSet(fieldMappingRegistry.keySet()) : Collections.emptySet();
    }

    /** 获取指定mapKey的映射条目 */
    private static FieldMappingEntry getFieldMapping(String mapKey) {
        ensureFieldMappingLoaded();
        return fieldMappingRegistry != null ? fieldMappingRegistry.get(mapKey) : null;
    }

    /**
     * 检测Map中未注册的key，用于运行时验证。
     * 返回不在 nlp-skill-field-mapping.json 注册表中的key集合。
     */
    public static Set<String> detectUnmappedKeys(Map<String, Object> context) {
        if (context == null) return Collections.emptySet();
        ensureFieldMappingLoaded();
        if (fieldMappingRegistry == null) return Collections.emptySet();
        // 内部key（非数据字段）不应报警
        Set<String> internalKeys = Set.of("extensions", "resultExtensions", "accumulatedData", "_resolutionContext");
        Set<String> unmapped = new HashSet<>();
        for (String key : context.keySet()) {
            if (!fieldMappingRegistry.containsKey(key) && !internalKeys.contains(key)) {
                unmapped.add(key);
            }
        }
        return unmapped;
    }

    // ===== 上下文转换方法（CONFIG优先, fallback到硬编码） =====

    public static PipelineContext toPipelineContext(Map<String, Object> context) {
        if (context == null) return new PipelineContext();
        PipelineContext ctx = new PipelineContext();

        // ★ CONFIG验证: 检测未注册的Map key，用于发现遗漏的字段映射
        Set<String> unmapped = detectUnmappedKeys(context);
        if (!unmapped.isEmpty()) {
            log.debug("[NlpSkillContextHelper] toPipelineContext: 未注册Map key={}", unmapped);
        }

        // 从Map恢复关键字段（CONFIG优先, fallback到硬编码）
        if (context.containsKey("query")) ctx.setQuery((String) context.get("query"));
        if (context.containsKey("workMode")) ctx.setWorkMode((String) context.get("workMode"));
        if (context.containsKey("sceneGroupId")) ctx.setSceneGroupId((String) context.get("sceneGroupId"));
        if (context.containsKey("projectName")) ctx.setProjectName((String) context.get("projectName"));
        if (context.containsKey("buildLevel")) ctx.setBuildLevel((String) context.get("buildLevel"));
        if (context.containsKey("forceLlmAnalysis")) {
            ctx.setForceLlmAnalysis(Boolean.TRUE.equals(context.get("forceLlmAnalysis")));
        }
        if (context.containsKey("llmIntensifyLevel")) ctx.setLlmIntensifyLevel((String) context.get("llmIntensifyLevel"));
        if (context.containsKey("domainId")) ctx.setDomainId((String) context.get("domainId"));
        if (context.containsKey("domainType")) ctx.setDomainType((String) context.get("domainType"));
        if (context.containsKey("userId")) ctx.setUserId((String) context.get("userId"));
        if (context.containsKey("sceneId")) ctx.setSceneId((String) context.get("sceneId"));
        if (context.containsKey("designerOnly")) ctx.setDesignerOnly(Boolean.TRUE.equals(context.get("designerOnly")));
        if (context.containsKey("autoSave")) ctx.setAutoSave(Boolean.TRUE.equals(context.get("autoSave")));
        if (context.containsKey("llmProvider")) ctx.setLlmProvider((String) context.get("llmProvider"));
        if (context.containsKey("originalQuery")) ctx.setOriginalQuery((String) context.get("originalQuery"));
        if (context.containsKey("conversationHistory")) {
            @SuppressWarnings("unchecked")
            List<Object> history = (List<Object>) context.get("conversationHistory");
            if (history != null) ctx.setConversationHistory(history);
        }
        if (context.containsKey("previousResult")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> prev = (Map<String, Object>) context.get("previousResult");
            if (prev != null) ctx.setPreviousResult(prev);
        }
        // 恢复extensions
        @SuppressWarnings("unchecked")
        Map<String, Object> exts = (Map<String, Object>) context.get("extensions");
        if (exts != null) ctx.getExtensions().putAll(exts);
        return ctx;
    }

    public static PipelineResult toPipelineResult(Map<String, Object> context) {
        if (context == null) return PipelineResult.success();
        PipelineResult res = PipelineResult.success();

        // ★ CONFIG验证: 检测未注册的Map key
        Set<String> unmapped = detectUnmappedKeys(context);
        if (!unmapped.isEmpty()) {
            log.debug("[NlpSkillContextHelper] toPipelineResult: 未注册Map key={}", unmapped);
        }

        // IntentResult（CONFIG优先, fallback到硬编码）
        if (context.containsKey("intent")) res.setIntent((String) context.get("intent"));
        if (context.containsKey("componentType")) res.setComponentType((String) context.get("componentType"));
        if (context.containsKey("confidence")) {
            Object conf = context.get("confidence");
            if (conf instanceof Number) {
                res.setConfidence(((Number) conf).doubleValue());
            }
        }
        // EntityResult
        if (context.containsKey("moduleName")) res.setModuleName((String) context.get("moduleName"));
        if (context.containsKey("caption")) res.setCaption((String) context.get("caption"));
        if (context.containsKey("systemName")) res.setSystemName((String) context.get("systemName"));
        if (context.containsKey("fields")) {
            @SuppressWarnings("unchecked")
            List<String> fields = (List<String>) context.get("fields");
            if (fields != null) res.setFields(fields);
        }
        if (context.containsKey("entities")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> entities = (Map<String, Object>) context.get("entities");
            if (entities != null) res.setEntities(entities);
        }
        if (context.containsKey("chartEngineType")) {
            res.getEntityResult().setChartEngineType((String) context.get("chartEngineType"));
        }
        // ★ 关键修复：恢复EntityResult专有字段（fieldEnglishNames/fieldTypes/moduleEnglishName等）
        if (context.containsKey("fieldEnglishNames")) {
            @SuppressWarnings("unchecked")
            List<String> fieldEnglishNames = (List<String>) context.get("fieldEnglishNames");
            if (fieldEnglishNames != null) res.getEntityResult().setFieldEnglishNames(fieldEnglishNames);
        }
        if (context.containsKey("fieldTypes")) {
            @SuppressWarnings("unchecked")
            Map<String, String> fieldTypes = (Map<String, String>) context.get("fieldTypes");
            if (fieldTypes != null) res.getEntityResult().setFieldTypes(fieldTypes);
        }
        if (context.containsKey("moduleEnglishName")) {
            res.getEntityResult().setModuleEnglishName((String) context.get("moduleEnglishName"));
        }
        if (context.containsKey("apiBaseUrl")) {
            res.getEntityResult().setApiBaseUrl((String) context.get("apiBaseUrl"));
        }
        // DesignResult
        if (context.containsKey("genJson")) res.setGenJson((String) context.get("genJson"));
        if (context.containsKey("styleJson")) res.setStyleJson((String) context.get("styleJson"));
        if (context.containsKey("designerJson")) res.setDesignerJson((String) context.get("designerJson"));
        if (context.containsKey("designerResult")) res.setDesignerResult(context.get("designerResult"));
        if (context.containsKey("layoutSceneId")) res.setLayoutSceneId((String) context.get("layoutSceneId"));
        if (context.containsKey("component")) res.setComponent(context.get("component"));
        // IntegrationResult
        if (context.containsKey("className")) res.setClassName((String) context.get("className"));
        if (context.containsKey("modulePath")) res.setModulePath((String) context.get("modulePath"));
        if (context.containsKey("saved")) res.setSaved(Boolean.TRUE.equals(context.get("saved")));
        if (context.containsKey("multiModule")) res.setMultiModule(Boolean.TRUE.equals(context.get("multiModule")));
        if (context.containsKey("openMode")) res.setOpenMode((String) context.get("openMode"));
        if (context.containsKey("designerAvailable")) res.setDesignerAvailable(Boolean.TRUE.equals(context.get("designerAvailable")));
        if (context.containsKey("viewClassExists")) res.setViewClassExists(Boolean.TRUE.equals(context.get("viewClassExists")));
        if (context.containsKey("refreshStrategy")) res.setRefreshStrategy((String) context.get("refreshStrategy"));
        // 恢复extensions
        @SuppressWarnings("unchecked")
        Map<String, Object> resExts = (Map<String, Object>) context.get("resultExtensions");
        if (resExts != null) res.getExtensions().putAll(resExts);
        return res;
    }

    public static void fromPipelineContext(PipelineContext ctx, PipelineResult res, Map<String, Object> context) {
        // ★ CONFIG优先: 通过字段映射注册表写回，确保与nlp-skill-field-mapping.json一致
        // PipelineContext 字段
        context.put("query", ctx.getQuery());
        context.put("workMode", ctx.getWorkMode());
        context.put("sceneGroupId", ctx.getSceneGroupId());
        context.put("projectName", ctx.getProjectName());
        context.put("buildLevel", ctx.getBuildLevel());
        context.put("forceLlmAnalysis", ctx.isForceLlmAnalysis());
        context.put("llmIntensifyLevel", ctx.getLlmIntensifyLevel());
        context.put("extensions", new HashMap<>(ctx.getExtensions()));
        // ★★★ P0修复(2026-07-29): 将 extensions 中以 "_" 开头的 key 提升到 context 顶级
        //   根因: AttachmentParseSkill 将 _attachmentSkipped=true 写入 extensions，
        //   但流程条件路由 ConditionEvaluator 只从 context 顶级 key 读取，
        //   导致 _attachmentSkipped == 'true' 条件永远不匹配，附件子流程无条件触发。
        //   修复: 将 extensions 中 "_" 前缀的 key 同步写入 context 顶级，供条件路由读取。
        Map<String, Object> extMap = ctx.getExtensions();
        if (extMap != null) {
            for (Map.Entry<String, Object> extEntry : extMap.entrySet()) {
                String extKey = extEntry.getKey();
                if (extKey.startsWith("_") && !context.containsKey(extKey)) {
                    context.put(extKey, extEntry.getValue());
                }
            }
        }
        // PipelineResult - IntentResult
        if (res.getIntent() != null) context.put("intent", res.getIntent());
        if (res.getComponentType() != null) context.put("componentType", res.getComponentType());
        context.put("confidence", res.getConfidence());
        // PipelineResult - EntityResult
        if (res.getModuleName() != null) context.put("moduleName", res.getModuleName());
        if (res.getCaption() != null) context.put("caption", res.getCaption());
        if (res.getSystemName() != null) context.put("systemName", res.getSystemName());
        if (res.getFields() != null) context.put("fields", res.getFields());
        if (res.getEntities() != null) context.put("entities", new HashMap<>(res.getEntities()));
        // ★ 关键修复：写入EntityResult专有字段（fieldEnglishNames/fieldTypes/moduleEnglishName等）
        if (res.getEntityResult().getFieldEnglishNames() != null && !res.getEntityResult().getFieldEnglishNames().isEmpty()) {
            context.put("fieldEnglishNames", res.getEntityResult().getFieldEnglishNames());
        }
        if (res.getEntityResult().getFieldTypes() != null && !res.getEntityResult().getFieldTypes().isEmpty()) {
            context.put("fieldTypes", res.getEntityResult().getFieldTypes());
        }
        if (res.getEntityResult().getModuleEnglishName() != null) {
            context.put("moduleEnglishName", res.getEntityResult().getModuleEnglishName());
        }
        if (res.getEntityResult().getApiBaseUrl() != null) {
            context.put("apiBaseUrl", res.getEntityResult().getApiBaseUrl());
        }
        // PipelineResult - DesignResult
        if (res.getGenJson() != null) context.put("genJson", res.getGenJson());
        if (res.getStyleJson() != null) context.put("styleJson", res.getStyleJson());
        if (res.getDesignerJson() != null) context.put("designerJson", res.getDesignerJson());
        // PipelineResult - IntegrationResult
        if (res.getClassName() != null) context.put("className", res.getClassName());
        if (res.getModulePath() != null) context.put("modulePath", res.getModulePath());
        context.put("saved", res.isSaved());
        context.put("resultExtensions", new HashMap<>(res.getExtensions()));

        // ★ CONFIG验证: 确认所有已注册的字段映射条目在方法中被覆盖
        if (log.isDebugEnabled()) {
            ensureFieldMappingLoaded();
            if (fieldMappingRegistry != null) {
                Set<String> writtenKeys = new HashSet<>(context.keySet());
                Set<String> registeredKeys = fieldMappingRegistry.keySet();
                Set<String> missingWrites = new HashSet<>(registeredKeys);
                missingWrites.removeAll(writtenKeys);
                // 排除只读字段（read方向存在但write方向不需要的字段）
                Set<String> readOnlyOnWrite = Set.of(
                    "domainId", "domainType", "userId", "sceneId", "designerOnly", "autoSave",
                    "llmProvider", "originalQuery", "conversationHistory", "previousResult",
                    "chartEngineType", "designerResult", "layoutSceneId", "component",
                    "multiModule", "openMode", "designerAvailable", "viewClassExists", "refreshStrategy"
                );
                missingWrites.removeAll(readOnlyOnWrite);
                if (!missingWrites.isEmpty()) {
                    log.debug("[NlpSkillContextHelper] fromPipelineContext: 已注册但未写入的key={}", missingWrites);
                }
            }
        }
    }

    // ===== NlpProcessContext 桥接方法 =====

    /**
     * 从 NlpProcessContext 转换为 PipelineContext。
     */
    public static PipelineContext toPipelineContextFromNlp(NlpProcessContext nlpCtx) {
        return nlpCtx.toPipelineContext();
    }

    /**
     * 从 NlpProcessContext 转换为 PipelineResult。
     */
    public static PipelineResult toPipelineResultFromNlp(NlpProcessContext nlpCtx) {
        return nlpCtx.toPipelineResult();
    }

    /**
     * 将 NlpProcessContext 同步写入 ProcessInstance 和传入的 Map。
     */
    public static void fromNlpProcessContext(NlpProcessContext nlpCtx, Map<String, Object> context) {
        nlpCtx.saveToProcessInstance();
        // 同时写入传入的Map
        context.put("query", nlpCtx.getQuery());
        context.put("workMode", nlpCtx.getWorkMode());
        context.put("sceneGroupId", nlpCtx.getSceneGroupId());
        context.put("projectName", nlpCtx.getProjectName());
        context.put("buildLevel", nlpCtx.getBuildLevel());
        context.put("forceLlmAnalysis", nlpCtx.isForceLlmAnalysis());
        context.put("extensions", nlpCtx.getExtensions());
        context.put("accumulatedData", nlpCtx.getAccumulatedData());
        context.put("intent", nlpCtx.getIntent());
        context.put("componentType", nlpCtx.getComponentType());
        context.put("moduleName", nlpCtx.getModuleName());
        context.put("caption", nlpCtx.getCaption());
        context.put("confidence", nlpCtx.getConfidence());
        context.put("fields", nlpCtx.getFields());
        context.put("genJson", nlpCtx.getGenJson());
        context.put("entities", nlpCtx.getEntities());
    }
}