package net.ooder.scene.context;

import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.scene.flow.instance.ProcessInstance;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.ooder.scene.WorkMode;

/**
 * NLP统一流程上下文 - 桥接 PipelineContext/ScenarioContext 与 ProcessInstance。
 *
 * <p>设计目标：</p>
 * <ol>
 *   <li>PipelineContext + ScenarioContext 字段合并到统一对象</li>
 *   <li>与 ProcessInstance.context 同步（双向绑定）</li>
 *   <li>支持从 ProcessInstance 恢复上下文（checkpoint恢复）</li>
 * </ol>
 */
public class NlpProcessContext {

    // ===== 核心字段（合并自PipelineContext和ScenarioContext） =====
    private String query;
    private String workMode;
    private String sceneGroupId;
    private String projectName;
    private String buildLevel;
    private boolean forceLlmAnalysis;
    private Map<String, Object> extensions = new HashMap<>();
    private Map<String, Object> accumulatedData = new HashMap<>();

    // ===== PipelineResult 字段 =====
    private String intent;
    private String componentType;
    private String moduleName;
    private String caption;
    private double confidence;
    private List<String> fields;
    private String genJson;
    private Map<String, Object> entities;

    // ===== ProcessInstance 绑定 =====
    private ProcessInstance processInstance;
    private String instanceId;

    // ===== 双向同步 =====

    /** 从 ProcessInstance.context 加载 */
    public void loadFromProcessInstance(ProcessInstance instance) {
        this.processInstance = instance;
        this.instanceId = instance.getInstanceId();
        Map<String, Object> ctx = instance.getContext();
        if (ctx != null) {
            this.query = (String) ctx.get("query");
            this.workMode = (String) ctx.get("workMode");
            this.sceneGroupId = (String) ctx.get("sceneGroupId");
            this.projectName = (String) ctx.get("projectName");
            this.buildLevel = (String) ctx.get("buildLevel");
            this.forceLlmAnalysis = Boolean.TRUE.equals(ctx.get("forceLlmAnalysis"));
            @SuppressWarnings("unchecked")
            Map<String, Object> exts = (Map<String, Object>) ctx.get("extensions");
            if (exts != null) this.extensions = exts;
            @SuppressWarnings("unchecked")
            Map<String, Object> acc = (Map<String, Object>) ctx.get("accumulatedData");
            if (acc != null) this.accumulatedData = acc;
            // PipelineResult字段
            this.intent = (String) ctx.get("intent");
            this.componentType = (String) ctx.get("componentType");
            this.moduleName = (String) ctx.get("moduleName");
            this.caption = (String) ctx.get("caption");
            if (ctx.get("confidence") != null) this.confidence = ((Number) ctx.get("confidence")).doubleValue();
            @SuppressWarnings("unchecked")
            List<String> flds = (List<String>) ctx.get("fields");
            if (flds != null) this.fields = flds;
            this.genJson = (String) ctx.get("genJson");
            @SuppressWarnings("unchecked")
            Map<String, Object> ents = (Map<String, Object>) ctx.get("entities");
            if (ents != null) this.entities = ents;
        }
    }

    /** 从 Map 加载（兼容 NlpSkillAdapter 传入的 context Map） */
    public void loadFromMap(Map<String, Object> ctx) {
        if (ctx == null) return;
        this.query = (String) ctx.get("query");
        this.workMode = (String) ctx.get("workMode");
        this.sceneGroupId = (String) ctx.get("sceneGroupId");
        this.projectName = (String) ctx.get("projectName");
        this.buildLevel = (String) ctx.get("buildLevel");
        this.forceLlmAnalysis = Boolean.TRUE.equals(ctx.get("forceLlmAnalysis"));
        @SuppressWarnings("unchecked")
        Map<String, Object> exts = (Map<String, Object>) ctx.get("extensions");
        if (exts != null) this.extensions = exts;
        @SuppressWarnings("unchecked")
        Map<String, Object> acc = (Map<String, Object>) ctx.get("accumulatedData");
        if (acc != null) this.accumulatedData = acc;
        this.intent = (String) ctx.get("intent");
        this.componentType = (String) ctx.get("componentType");
        this.moduleName = (String) ctx.get("moduleName");
        this.caption = (String) ctx.get("caption");
        if (ctx.get("confidence") != null) this.confidence = ((Number) ctx.get("confidence")).doubleValue();
        @SuppressWarnings("unchecked")
        List<String> flds = (List<String>) ctx.get("fields");
        if (flds != null) this.fields = flds;
        this.genJson = (String) ctx.get("genJson");
        @SuppressWarnings("unchecked")
        Map<String, Object> ents = (Map<String, Object>) ctx.get("entities");
        if (ents != null) this.entities = ents;
    }

    /** 保存到 ProcessInstance.context */
    public void saveToProcessInstance() {
        if (processInstance == null) return;
        Map<String, Object> ctx = processInstance.getContext();
        ctx.put("query", query);
        ctx.put("workMode", workMode);
        ctx.put("sceneGroupId", sceneGroupId);
        ctx.put("projectName", projectName);
        ctx.put("buildLevel", buildLevel);
        ctx.put("forceLlmAnalysis", forceLlmAnalysis);
        ctx.put("extensions", extensions);
        ctx.put("accumulatedData", accumulatedData);
        ctx.put("intent", intent);
        ctx.put("componentType", componentType);
        ctx.put("moduleName", moduleName);
        ctx.put("caption", caption);
        ctx.put("confidence", confidence);
        ctx.put("fields", fields);
        ctx.put("genJson", genJson);
        ctx.put("entities", entities);
    }

    /** 保存到 Map（兼容 NlpSkillAdapter 的输出 context） */
    public void saveToMap(Map<String, Object> ctx) {
        if (ctx == null) return;
        ctx.put("query", query);
        ctx.put("workMode", workMode);
        ctx.put("sceneGroupId", sceneGroupId);
        ctx.put("projectName", projectName);
        ctx.put("buildLevel", buildLevel);
        ctx.put("forceLlmAnalysis", forceLlmAnalysis);
        ctx.put("extensions", extensions);
        ctx.put("accumulatedData", accumulatedData);
        ctx.put("intent", intent);
        ctx.put("componentType", componentType);
        ctx.put("moduleName", moduleName);
        ctx.put("caption", caption);
        ctx.put("confidence", confidence);
        ctx.put("fields", fields);
        ctx.put("genJson", genJson);
        ctx.put("entities", entities);
    }

    // ===== 桥接方法 =====

    public PipelineContext toPipelineContext() {
        PipelineContext ctx = new PipelineContext();
        ctx.setQuery(query);
        ctx.setWorkMode(workMode);
        ctx.setSceneGroupId(sceneGroupId);
        ctx.setProjectName(projectName);
        ctx.setBuildLevel(buildLevel);
        ctx.setForceLlmAnalysis(forceLlmAnalysis);
        ctx.getExtensions().putAll(extensions);
        return ctx;
    }

    public void fromPipelineContext(PipelineContext ctx) {
        this.query = ctx.getQuery();
        this.workMode = ctx.getWorkMode();
        this.sceneGroupId = ctx.getSceneGroupId();
        this.projectName = ctx.getProjectName();
        this.buildLevel = ctx.getBuildLevel();
        this.forceLlmAnalysis = ctx.isForceLlmAnalysis();
        this.extensions.putAll(ctx.getExtensions());
    }

    public PipelineResult toPipelineResult() {
        PipelineResult res = PipelineResult.success();
        res.setIntent(intent);
        res.setComponentType(componentType);
        res.setModuleName(moduleName);
        res.setCaption(caption);
        res.setConfidence(confidence);
        res.setFields(fields);
        res.setGenJson(genJson);
        res.setEntities(entities);
        return res;
    }

    public void fromPipelineResult(PipelineResult res) {
        if (res.getIntent() != null) this.intent = res.getIntent();
        if (res.getComponentType() != null) this.componentType = res.getComponentType();
        if (res.getModuleName() != null) this.moduleName = res.getModuleName();
        if (res.getCaption() != null) this.caption = res.getCaption();
        this.confidence = res.getConfidence();
        if (res.getFields() != null) this.fields = res.getFields();
        if (res.getGenJson() != null) this.genJson = res.getGenJson();
        if (res.getEntities() != null) this.entities = res.getEntities();
    }

    // ===== Getters & Setters =====

    public String getQuery() { return query; }
    public void setQuery(String query) { this.query = query; saveToProcessInstance(); }
    public String getWorkMode() { return workMode; }
    public void setWorkMode(String workMode) { this.workMode = workMode; saveToProcessInstance(); }
    public String getSceneGroupId() { return sceneGroupId; }
    public void setSceneGroupId(String sceneGroupId) { this.sceneGroupId = sceneGroupId; saveToProcessInstance(); }
    public String getProjectName() { return projectName; }
    public void setProjectName(String projectName) { this.projectName = projectName; saveToProcessInstance(); }
    public String getBuildLevel() { return buildLevel; }
    public void setBuildLevel(String buildLevel) { this.buildLevel = buildLevel; saveToProcessInstance(); }
    public boolean isForceLlmAnalysis() { return forceLlmAnalysis; }
    public void setForceLlmAnalysis(boolean forceLlmAnalysis) { this.forceLlmAnalysis = forceLlmAnalysis; saveToProcessInstance(); }
    public Map<String, Object> getExtensions() { return extensions; }
    public void setExtensions(Map<String, Object> extensions) { this.extensions = extensions; saveToProcessInstance(); }
    public Map<String, Object> getAccumulatedData() { return accumulatedData; }
    public void setAccumulatedData(Map<String, Object> accumulatedData) { this.accumulatedData = accumulatedData; saveToProcessInstance(); }
    public String getIntent() { return intent; }
    public void setIntent(String intent) { this.intent = intent; saveToProcessInstance(); }
    public String getComponentType() { return componentType; }
    public void setComponentType(String componentType) { this.componentType = componentType; saveToProcessInstance(); }
    public String getModuleName() { return moduleName; }
    public void setModuleName(String moduleName) { this.moduleName = moduleName; saveToProcessInstance(); }
    public String getCaption() { return caption; }
    public void setCaption(String caption) { this.caption = caption; saveToProcessInstance(); }
    public double getConfidence() { return confidence; }
    public void setConfidence(double confidence) { this.confidence = confidence; saveToProcessInstance(); }
    public List<String> getFields() { return fields; }
    public void setFields(List<String> fields) { this.fields = fields; saveToProcessInstance(); }
    public String getGenJson() { return genJson; }
    public void setGenJson(String genJson) { this.genJson = genJson; saveToProcessInstance(); }
    public Map<String, Object> getEntities() { return entities; }
    public void setEntities(Map<String, Object> entities) { this.entities = entities; saveToProcessInstance(); }
    public ProcessInstance getProcessInstance() { return processInstance; }
    public void setProcessInstance(ProcessInstance processInstance) {
        this.processInstance = processInstance;
        loadFromProcessInstance(processInstance);
    }
    public String getInstanceId() { return instanceId; }
    public void setInstanceId(String instanceId) { this.instanceId = instanceId; }
    public void putExtension(String key, Object value) {
        extensions.put(key, value);
        saveToProcessInstance();
    }
}
