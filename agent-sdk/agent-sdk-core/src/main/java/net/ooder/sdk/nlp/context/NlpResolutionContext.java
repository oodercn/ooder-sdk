package net.ooder.sdk.nlp.context;

import net.ooder.sdk.nlp.context.skill.EntityResult;

import java.io.Serializable;
import java.util.*;

/**
 * NLP解析上下文 — EntityResolutionStep产出的完整实体信息封装。
 *
 * <p>设计原则：</p>
 * <ul>
 *   <li><b>唯一真源</b>：EntityResolutionStep是唯一生产者，传播链路不修改内容</li>
 *   <li><b>不可变传播</b>：一旦构建完成，字段不可被传播链路修改（defensive copy）</li>
 *   <li><b>VFS持久化</b>：通过vfsPath引用原始数据，支持懒加载</li>
 *   <li><b>完整性校验</b>：isComplete()方法供消费端验证数据完整性</li>
 *   <li><b>安全合并</b>：mergeFrom()仅补充null字段，不覆盖已有值</li>
 * </ul>
 *
 * <p>替代原先散列的 {@code Map<String,Object>} 传播：</p>
 * <pre>
 * 旧: context.put("fieldEnglishNames", result.getEntityResult().getFieldEnglishNames());
 *     context.put("fieldTypes", result.getEntityResult().getFieldTypes());
 *     context.put("moduleEnglishName", result.getEntityResult().getModuleEnglishName());
 *     ... (6+个散列put)
 *
 * 新: NlpResolutionContext ctx = NlpResolutionContext.fromPipelineResult(result, query);
 *     ctx.applyTo(pipelineResult);  // 一次性应用
 * </pre>
 *
 * @since 2.5.0
 * @see EntityResult
 * @see PipelineResult
 */
public class NlpResolutionContext implements Serializable {
    private static final long serialVersionUID = 1L;

    // ===== 实体解析结果（EntityResolutionStep产出） =====
    private String moduleEnglishName;
    private List<String> fieldEnglishNames;
    private Map<String, String> fieldTypes;
    private String apiBaseUrl;
    private List<String> fieldsAsChinese;
    private List<Map<String, Object>> subModules;

    // ===== 意图解析结果（IntentClassificationStep产出） =====
    private String intent;
    private String componentType;
    private double confidence;

    // ===== 查询上下文（用户输入） =====
    private String query;
    private String caption;
    private String moduleName;

    // ===== VFS同源引用 =====
    private String vfsPath;
    private String processInstanceId;
    private long timestamp;

    public NlpResolutionContext() {
        this.timestamp = System.currentTimeMillis();
    }

    // ===== 完整性校验 =====

    /**
     * 校验上下文是否包含构建UI组件所需的最小字段集。
     * <p>消费端（ConfigGenerationStep/NlpMetaBuilder）应先检查isComplete()，
     * 若不完整则触发降级逻辑而非静默生成空壳。</p>
     *
     * @return true 如果包含moduleEnglishName + fieldEnglishNames + componentType + query
     */
    public boolean isComplete() {
        return moduleEnglishName != null && !moduleEnglishName.isEmpty()
            && fieldEnglishNames != null && !fieldEnglishNames.isEmpty()
            && componentType != null && !componentType.isEmpty()
            && query != null && !query.isEmpty();
    }

    /**
     * 校验是否包含TreeGrid构建所需的最小字段集。
     */
    public boolean hasGridFields() {
        return fieldEnglishNames != null && !fieldEnglishNames.isEmpty();
    }

    /**
     * 校验是否包含Chart意图识别所需的最小字段集。
     */
    public boolean hasChartContext() {
        return query != null && !query.isEmpty()
            && intent != null && !intent.isEmpty();
    }

    /**
     * 校验是否包含CRUD复合组件所需的最小字段集。
     */
    public boolean hasCrudContext() {
        return componentType != null && !componentType.isEmpty()
            && hasGridFields();
    }

    // ===== 合并方法 =====

    /**
     * 合并另一个NlpResolutionContext的非null字段到本对象。
     * <p>用于子流程结果合并：子流程产出的字段补充父流程缺失的字段。
     * 仅补充本对象中为null的字段，不覆盖已有值（安全合并原则）。</p>
     *
     * @param other 另一个上下文（通常是子流程产出）
     */
    public void mergeFrom(NlpResolutionContext other) {
        if (other == null) return;
        if (this.moduleEnglishName == null && other.moduleEnglishName != null)
            this.moduleEnglishName = other.moduleEnglishName;
        if (this.fieldEnglishNames == null && other.fieldEnglishNames != null)
            this.fieldEnglishNames = new ArrayList<>(other.fieldEnglishNames);
        if (this.fieldTypes == null && other.fieldTypes != null)
            this.fieldTypes = new LinkedHashMap<>(other.fieldTypes);
        if (this.apiBaseUrl == null && other.apiBaseUrl != null)
            this.apiBaseUrl = other.apiBaseUrl;
        if (this.fieldsAsChinese == null && other.fieldsAsChinese != null)
            this.fieldsAsChinese = new ArrayList<>(other.fieldsAsChinese);
        if (this.intent == null && other.intent != null)
            this.intent = other.intent;
        if (this.componentType == null && other.componentType != null)
            this.componentType = other.componentType;
        if (this.confidence == 0.0 && other.confidence > 0.0)
            this.confidence = other.confidence;
        if (this.query == null && other.query != null)
            this.query = other.query;
        if (this.caption == null && other.caption != null)
            this.caption = other.caption;
        if (this.moduleName == null && other.moduleName != null)
            this.moduleName = other.moduleName;
    }

    // ===== 工厂方法 =====

    /**
     * 从PipelineResult构建NlpResolutionContext。
     * <p>替代散列的 {@code Map<String,Object>} 传播。</p>
     *
     * @param result PipelineResult（含IntentResult/EntityResult/DesignResult）
     * @param query  用户查询（可能从ScenarioContext.getQuery()获取）
     * @return 完整的NlpResolutionContext
     */
    public static NlpResolutionContext fromPipelineResult(PipelineResult result, String query) {
        NlpResolutionContext ctx = new NlpResolutionContext();
        if (result == null) return ctx;

        ctx.query = query;
        ctx.intent = result.getIntent();
        ctx.componentType = result.getComponentType();
        ctx.confidence = result.getConfidence();
        ctx.moduleName = result.getModuleName();
        ctx.caption = result.getCaption();

        EntityResult er = result.getEntityResult();
        if (er != null) {
            ctx.moduleEnglishName = er.getModuleEnglishName();
            ctx.fieldEnglishNames = er.getFieldEnglishNames() != null
                ? new ArrayList<>(er.getFieldEnglishNames()) : null;
            ctx.fieldTypes = er.getFieldTypes() != null
                ? new LinkedHashMap<>(er.getFieldTypes()) : null;
            ctx.apiBaseUrl = er.getApiBaseUrl();
            ctx.fieldsAsChinese = er.getFieldsAsString() != null
                ? new ArrayList<>(er.getFieldsAsString()) : null;
            ctx.subModules = er.getSubModules();
        }

        ctx.timestamp = System.currentTimeMillis();
        return ctx;
    }

    /**
     * 从Map&lt;String,Object&gt;构建NlpResolutionContext（兼容旧路径）。
     * <p>用于从ProcessInstance.context或ScenarioContext.accumulatedData恢复。</p>
     */
    @SuppressWarnings("unchecked")
    public static NlpResolutionContext fromMap(Map<String, Object> map) {
        NlpResolutionContext ctx = new NlpResolutionContext();
        if (map == null) return ctx;

        ctx.query = asStr(map.get("query"));
        ctx.intent = asStr(map.get("intent"));
        ctx.componentType = asStr(map.get("componentType"));
        ctx.moduleName = asStr(map.get("moduleName"));
        ctx.caption = asStr(map.get("caption"));
        ctx.moduleEnglishName = asStr(map.get("moduleEnglishName"));
        ctx.apiBaseUrl = asStr(map.get("apiBaseUrl"));

        Object conf = map.get("confidence");
        if (conf instanceof Number) ctx.confidence = ((Number) conf).doubleValue();

        Object fen = map.get("fieldEnglishNames");
        if (fen instanceof List) ctx.fieldEnglishNames = new ArrayList<>((List<String>) fen);

        Object ft = map.get("fieldTypes");
        if (ft instanceof Map) ctx.fieldTypes = new LinkedHashMap<>((Map<String, String>) ft);

        Object fch = map.get("fields");
        if (fch instanceof List) ctx.fieldsAsChinese = new ArrayList<>((List<String>) fch);

        Object sm = map.get("subModules");
        if (sm instanceof List) ctx.subModules = (List<Map<String, Object>>) sm;

        return ctx;
    }

    // ===== 应用方法 =====

    /**
     * 写入PipelineResult的EntityResult字段。
     * <p>替代散列的 {@code context.put("fieldEnglishNames", ...)} 传播。</p>
     * <p>仅补充PipelineResult中缺失的字段（不覆盖已有非null值）。</p>
     *
     * @param result 目标PipelineResult
     */
    public void applyTo(PipelineResult result) {
        if (result == null) return;

        if (intent != null && result.getIntent() == null) result.setIntent(intent);
        if (componentType != null && result.getComponentType() == null) result.setComponentType(componentType);
        if (moduleName != null && result.getModuleName() == null) result.setModuleName(moduleName);
        if (caption != null && result.getCaption() == null) result.setCaption(caption);
        if (confidence > 0.0 && result.getConfidence() == 0.0) result.setConfidence(confidence);

        EntityResult er = result.getEntityResult();
        if (er != null) {
            if (moduleEnglishName != null && er.getModuleEnglishName() == null)
                er.setModuleEnglishName(moduleEnglishName);
            if (fieldEnglishNames != null && er.getFieldEnglishNames() == null)
                er.setFieldEnglishNames(new ArrayList<>(fieldEnglishNames));
            if (fieldTypes != null && er.getFieldTypes() == null)
                er.setFieldTypes(new LinkedHashMap<>(fieldTypes));
            if (apiBaseUrl != null && er.getApiBaseUrl() == null)
                er.setApiBaseUrl(apiBaseUrl);
            if (fieldsAsChinese != null && er.getFieldsAsString() == null)
                er.setFieldsAsString(new ArrayList<>(fieldsAsChinese));
            if (subModules != null && er.getSubModules() == null)
                er.setSubModules(subModules);
        }
    }

    /**
     * 将本对象的字段写入Map&lt;String,Object&gt;（兼容旧路径）。
     * <p>用于写入ProcessInstance.context或ScenarioContext.accumulatedData。</p>
     * <p>仅写入非null字段（安全合并原则）。</p>
     */
    public void writeToMap(Map<String, Object> map) {
        if (map == null) return;
        if (query != null) map.put("query", query);
        if (intent != null) map.put("intent", intent);
        if (componentType != null) map.put("componentType", componentType);
        if (moduleName != null) map.put("moduleName", moduleName);
        if (caption != null) map.put("caption", caption);
        if (moduleEnglishName != null) map.put("moduleEnglishName", moduleEnglishName);
        if (apiBaseUrl != null) map.put("apiBaseUrl", apiBaseUrl);
        if (confidence > 0.0) map.put("confidence", confidence);
        if (fieldEnglishNames != null && !fieldEnglishNames.isEmpty())
            map.put("fieldEnglishNames", new ArrayList<>(fieldEnglishNames));
        if (fieldTypes != null && !fieldTypes.isEmpty())
            map.put("fieldTypes", new LinkedHashMap<>(fieldTypes));
        if (fieldsAsChinese != null && !fieldsAsChinese.isEmpty())
            map.put("fields", new ArrayList<>(fieldsAsChinese));
        if (subModules != null && !subModules.isEmpty())
            map.put("subModules", subModules);
    }

    /**
     * 安全合并写入Map：不覆盖已有非null值。
     * <p>替代 {@code map.putAll(accumulatedData)} 的无条件覆盖。</p>
     */
    public void safeMergeToMap(Map<String, Object> map) {
        if (map == null) return;
        safePut(map, "query", query);
        safePut(map, "intent", intent);
        safePut(map, "componentType", componentType);
        safePut(map, "moduleName", moduleName);
        safePut(map, "caption", caption);
        safePut(map, "moduleEnglishName", moduleEnglishName);
        safePut(map, "apiBaseUrl", apiBaseUrl);
        if (confidence > 0.0 && !map.containsKey("confidence")) {
            map.put("confidence", confidence);
        }
        safePutList(map, "fieldEnglishNames", fieldEnglishNames);
        safePutMap(map, "fieldTypes", fieldTypes);
        safePutList(map, "fields", fieldsAsChinese);
    }

    private static void safePut(Map<String, Object> map, String key, Object value) {
        if (value != null && (!map.containsKey(key) || map.get(key) == null)) {
            map.put(key, value);
        }
    }

    private static void safePutList(Map<String, Object> map, String key, List<?> value) {
        if (value != null && !value.isEmpty() && (!map.containsKey(key) || map.get(key) == null)) {
            map.put(key, new ArrayList<>(value));
        }
    }

    private static void safePutMap(Map<String, Object> map, String key, Map<?, ?> value) {
        if (value != null && !value.isEmpty() && (!map.containsKey(key) || map.get(key) == null)) {
            map.put(key, new LinkedHashMap<>(value));
        }
    }

    private static String asStr(Object obj) {
        return obj != null ? obj.toString() : null;
    }

    // ===== Getters & Setters =====

    public String getModuleEnglishName() { return moduleEnglishName; }
    public void setModuleEnglishName(String v) { this.moduleEnglishName = v; }

    public List<String> getFieldEnglishNames() { return fieldEnglishNames; }
    public void setFieldEnglishNames(List<String> v) { this.fieldEnglishNames = v; }

    public Map<String, String> getFieldTypes() { return fieldTypes; }
    public void setFieldTypes(Map<String, String> v) { this.fieldTypes = v; }

    public String getApiBaseUrl() { return apiBaseUrl; }
    public void setApiBaseUrl(String v) { this.apiBaseUrl = v; }

    public List<String> getFieldsAsChinese() { return fieldsAsChinese; }
    public void setFieldsAsChinese(List<String> v) { this.fieldsAsChinese = v; }

    public List<Map<String, Object>> getSubModules() { return subModules; }
    public void setSubModules(List<Map<String, Object>> v) { this.subModules = v; }

    public String getIntent() { return intent; }
    public void setIntent(String v) { this.intent = v; }

    public String getComponentType() { return componentType; }
    public void setComponentType(String v) { this.componentType = v; }

    public double getConfidence() { return confidence; }
    public void setConfidence(double v) { this.confidence = v; }

    public String getQuery() { return query; }
    public void setQuery(String v) { this.query = v; }

    public String getCaption() { return caption; }
    public void setCaption(String v) { this.caption = v; }

    public String getModuleName() { return moduleName; }
    public void setModuleName(String v) { this.moduleName = v; }

    public String getVfsPath() { return vfsPath; }
    public void setVfsPath(String v) { this.vfsPath = v; }

    public String getProcessInstanceId() { return processInstanceId; }
    public void setProcessInstanceId(String v) { this.processInstanceId = v; }

    public long getTimestamp() { return timestamp; }
    public void setTimestamp(long v) { this.timestamp = v; }

    @Override
    public String toString() {
        return "NlpResolutionContext{moduleEnglishName=" + moduleEnglishName
            + ", fieldEnglishNames=" + (fieldEnglishNames != null ? fieldEnglishNames.size() : 0)
            + ", componentType=" + componentType
            + ", query=" + (query != null ? ("len=" + query.length()) : "null")
            + ", isComplete=" + isComplete()
            + ", vfsPath=" + vfsPath
            + "}";
    }
}
