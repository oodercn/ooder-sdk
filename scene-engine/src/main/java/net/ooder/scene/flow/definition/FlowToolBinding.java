package net.ooder.scene.flow.definition;

import java.util.ArrayList;
import java.util.List;

/**
 * 流程工具绑定 — 强类型BEAN替代Map传递。
 * 对应VFS: process-def/{flowId}/tools.json的结构
 */
public class FlowToolBinding {

    /** 所属流程定义ID */
    private String flowDefId;

    /** 工具列表 */
    private List<ToolDef> tools = new ArrayList<>();

    // ===== 内部类: 工具定义 =====
    public static class ToolDef {
        private String name;
        private String displayName;
        private String description;
        private String category;
        private String disclosureLevel; // ALWAYS / ON_FLOW_SELECTED / ON_ACTIVITY_START
        private List<ParamDef> params = new ArrayList<>();

        // Getters & Setters
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getDisplayName() { return displayName; }
        public void setDisplayName(String displayName) { this.displayName = displayName; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public String getCategory() { return category; }
        public void setCategory(String category) { this.category = category; }
        public String getDisclosureLevel() { return disclosureLevel; }
        public void setDisclosureLevel(String disclosureLevel) { this.disclosureLevel = disclosureLevel; }
        public List<ParamDef> getParams() { return params; }
        public void setParams(List<ParamDef> params) { this.params = params != null ? params : new ArrayList<>(); }
    }

    // ===== 内部类: 参数定义 =====
    public static class ParamDef {
        private String name;
        private String type;
        private boolean required;
        private String description;

        public ParamDef() {}
        public ParamDef(String name, String type, boolean required, String description) {
            this.name = name; this.type = type; this.required = required; this.description = description;
        }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public boolean isRequired() { return required; }
        public void setRequired(boolean required) { this.required = required; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
    }

    // ===== Getters & Setters =====
    public String getFlowDefId() { return flowDefId; }
    public void setFlowDefId(String flowDefId) { this.flowDefId = flowDefId; }
    public List<ToolDef> getTools() { return tools; }
    public void setTools(List<ToolDef> tools) { this.tools = tools != null ? tools : new ArrayList<>(); }
}
