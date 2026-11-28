package net.ooder.scene.flow.definition;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import net.ooder.bpm.metadata.annotation.BpmField;
import net.ooder.bpm.metadata.annotation.BpmPanel;

/**
 * 子流程配置 — 对齐 bpm-property-spec-manual 第二章 2.5 SUBPROCESS/CALL_ACTIVITY 配置。
 *
 * <p>位置统一（缺口#6）：subFlowDefId 统一到 config.subFlowDefId，
 * 顶层值由 VfsFlowDefinitionLoader 提升到 config。</p>
 *
 * <p>L3 消费：{@code _extractSubFlowDefId} / {@code executeSubProcess}</p>
 */
@BpmPanel(id = "subprocess", name = "子流程配置", icon = "📦", targetEntity = "activity",
          applicableTypes = {"SUBPROCESS", "CALL_ACTIVITY"}, order = 10)
public class SubProcessConfig {

    /** 子流程定义ID */
    // ★ 2026-09-08 修复: 补 path → config.subFlowDefId（此前无 path 写顶层，而 fromConfig/toConfig 与运行时
    //   _extractSubFlowDefId 均读 config.subFlowDefId → 面板配置不生效）；并接上流程定义选择器
    //   （pickerType=tree + dataSource=processDefs → 前端 _openPickerDialog 拉 /api/process-defs）。
    @BpmField(label = "子流程定义ID", type = "text", section = "子流程", order = 1,
              path = "config.subFlowDefId",
              pickerType = "tree", dataSource = "processDefs",
              required = true, placeholder = "如: architect-pipeline",
              description = "引用的流程定义ID，运行时通过此ID加载子流程")
    private String subFlowDefId;

    /** 上下文继承配置 */
    @BpmField(label = "上下文继承", type = "keyvalue", section = "子流程", order = 2,
              path = "config.contextInherit",
              description = "子流程从父流程继承的上下文变量映射")
    private Map<String, Object> contextInherit = new HashMap<>();

    // ===== fromConfig / toConfig =====

    @SuppressWarnings("unchecked")
    public static SubProcessConfig fromConfig(Map<String, Object> config) {
        if (config == null) return new SubProcessConfig();
        SubProcessConfig c = new SubProcessConfig();
        c.subFlowDefId = getStr(config, "subFlowDefId");
        Object ctxInherit = config.get("contextInherit");
        if (ctxInherit instanceof Map) {
            c.contextInherit = new HashMap<>((Map<String, Object>) ctxInherit);
        }
        return c;
    }

    public Map<String, Object> toConfig() {
        Map<String, Object> config = new LinkedHashMap<>();
        if (subFlowDefId != null) config.put("subFlowDefId", subFlowDefId);
        if (contextInherit != null && !contextInherit.isEmpty()) config.put("contextInherit", contextInherit);
        return config;
    }

    // ===== Getters & Setters =====

    public String getSubFlowDefId() { return subFlowDefId; }
    public void setSubFlowDefId(String subFlowDefId) { this.subFlowDefId = subFlowDefId; }
    public Map<String, Object> getContextInherit() { return contextInherit; }
    public void setContextInherit(Map<String, Object> contextInherit) {
        this.contextInherit = contextInherit != null ? contextInherit : new HashMap<>();
    }

    // ===== 工具方法 =====
    private static String getStr(Map<String, Object> m, String k) {
        Object v = m.get(k); return v != null ? v.toString() : null;
    }
}
