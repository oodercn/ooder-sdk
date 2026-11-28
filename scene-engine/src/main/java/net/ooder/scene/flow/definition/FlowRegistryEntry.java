package net.ooder.scene.flow.definition;

/**
 * 流程注册表条目 — 强类型BEAN替代Map传递。
 * 对应VFS: process-def/flow-registry.json中每个flow的结构
 */
public class FlowRegistryEntry {

    private String flowId;
    private String name;
    private String description;
    private String classification;
    private String workMode;
    private String sceneId;
    private String parentFlowId;
    private boolean isDispatchFlow;
    private String definitionPath;
    // ★ T10-6 B7c(2026-09-16): 删除 toolsPath 字段 —— 全仓无 getToolsPath()/toolsPath 运行时消费者，
    //   注册表 56 条 toolsPath 声明与 36 个孤儿 tools.json 已一并删除（死声明清理，不改语义）。

    // ===== Getters & Setters =====
    public String getFlowId() { return flowId; }
    public void setFlowId(String flowId) { this.flowId = flowId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getClassification() { return classification; }
    public void setClassification(String classification) { this.classification = classification; }
    public String getWorkMode() { return workMode; }
    public void setWorkMode(String workMode) { this.workMode = workMode; }
    public String getSceneId() { return sceneId; }
    public void setSceneId(String sceneId) { this.sceneId = sceneId; }
    public String getParentFlowId() { return parentFlowId; }
    public void setParentFlowId(String parentFlowId) { this.parentFlowId = parentFlowId; }
    public boolean isDispatchFlow() { return isDispatchFlow; }
    public void setDispatchFlow(boolean dispatchFlow) { isDispatchFlow = dispatchFlow; }
    public String getDefinitionPath() { return definitionPath; }
    public void setDefinitionPath(String definitionPath) { this.definitionPath = definitionPath; }
}
