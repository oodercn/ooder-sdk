package net.ooder.scene.flow.definition;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.ooder.bpm.metadata.annotation.BpmField;

/**
 * 知识绑定定义 - 将流程/泳道/活动与知识层关联。
 *
 * <p>v3 架构：5级绑定粒度 × 5层知识 × 多源声明 × 读写分离。</p>
 *
 * <h3>5级绑定粒度：</h3>
 * <ul>
 *   <li>Level 1: processDefinitionId非空, swimLaneId=null, activityId=null → 流程级</li>
 *   <li>Level 2: swimLaneId非空, activityId=null → 泳道级</li>
 *   <li>Level 3: activityId非空 → 活动级</li>
 *   <li>Level 4: config中含 inputBinding → 输入参数级</li>
 *   <li>Level 5: config中含 outputTransform → 输出转换级</li>
 * </ul>
 *
 * <h3>5层知识层：</h3>
 * <ul>
 *   <li>INTENT - 意图知识：关键词映射、RAG配置、分发规则</li>
 *   <li>ENTITY - 实体知识：组件类型注册、字段推断规则</li>
 *   <li>DESIGN - 设计知识：布局识别、组件管线映射</li>
 *   <li>QUALITY - 质量知识：检查清单、场景映射、审计规则</li>
 *   <li>PROMPT - 提示词知识：SystemPrompt模板、领域知识</li>
 * </ul>
 */
public class KnowledgeBinding {

    /** 绑定唯一ID */
    @BpmField(label = "绑定ID", type = "text", section = "知识绑定", order = 1, required = true,
              description = "知识绑定唯一标识")
    private String bindingId;

    /** 流程定义ID */
    @BpmField(label = "流程定义ID", type = "text", section = "知识绑定", order = 2,
              description = "关联的流程定义ID")
    private String processDefinitionId;

    /** 泳道ID（可选，null=流程级绑定） */
    @BpmField(label = "泳道ID", type = "text", section = "知识绑定", order = 3,
              description = "泳道级绑定ID（可选，null=流程级绑定）")
    private String swimLaneId;

    /** 活动ID（可选，null=泳道级或流程级绑定） */
    @BpmField(label = "活动ID", type = "text", section = "知识绑定", order = 4,
              description = "活动级绑定ID（可选，null=泳道级或流程级绑定）")
    private String activityId;

    /** 知识层 */
    @BpmField(label = "知识层", type = "select", section = "知识绑定", order = 5,
              enumClass = "net.ooder.scene.knowledge.KnowledgeLayerAccessor$KnowledgeLayer",
              description = "INTENT/ENTITY/DESIGN/QUALITY/PROMPT")
    private String layer;

    /** 知识源类型 */
    @BpmField(label = "源类型", type = "select", section = "知识绑定", order = 6,
              enumClass = "net.ooder.scene.flow.definition.KnowledgeBinding$SourceType",
              description = "STATIC_JSON/DYNAMIC_QUERY/LLM_GENERATED/FILE/API")
    private SourceType sourceType = SourceType.STATIC_JSON;

    /** 知识源引用（文件路径/API地址/Config key/RAG地址） */
    @BpmField(label = "源引用", type = "text", section = "知识绑定", order = 7,
              description = "文件路径/API地址/Config key/RAG地址")
    private String sourceRef;

    /** 作用域键列表 */
    @BpmField(label = "作用域键", type = "grid", section = "知识绑定", order = 8,
              description = "知识配置作用域键列表")
    private List<String> scopeKeys = new ArrayList<>();

    /** 读写模式 */
    @BpmField(label = "访问模式", type = "select", section = "知识绑定", order = 9,
              enumClass = "net.ooder.scene.flow.definition.KnowledgeBinding$AccessMode",
              description = "READ/WRITE/READ_WRITE")
    private AccessMode accessMode = AccessMode.READ;

    /** 是否懒加载（默认true，首次使用时才加载） */
    private boolean lazyLoad = true;

    /** 覆盖策略 */
    private OverridePolicy overridePolicy = OverridePolicy.OVERRIDE;

    /** 默认值 */
    private Map<String, Object> defaults = new HashMap<>();

    /** 扩展配置（含 inputBinding/outputTransform） */
    private Map<String, Object> config = new HashMap<>();

    public KnowledgeBinding() {}

    // ===== Getters & Setters =====

    public String getBindingId() { return bindingId; }
    public void setBindingId(String bindingId) { this.bindingId = bindingId; }

    public String getProcessDefinitionId() { return processDefinitionId; }
    public void setProcessDefinitionId(String processDefinitionId) { this.processDefinitionId = processDefinitionId; }

    public String getSwimLaneId() { return swimLaneId; }
    public void setSwimLaneId(String swimLaneId) { this.swimLaneId = swimLaneId; }

    public String getActivityId() { return activityId; }
    public void setActivityId(String activityId) { this.activityId = activityId; }

    public String getLayer() { return layer; }
    public void setLayer(String layer) { this.layer = layer; }

    public SourceType getSourceType() { return sourceType; }
    public void setSourceType(SourceType sourceType) { this.sourceType = sourceType != null ? sourceType : SourceType.STATIC_JSON; }

    public String getSourceRef() { return sourceRef; }
    public void setSourceRef(String sourceRef) { this.sourceRef = sourceRef; }

    public List<String> getScopeKeys() { return scopeKeys; }
    public void setScopeKeys(List<String> scopeKeys) { this.scopeKeys = scopeKeys != null ? scopeKeys : new ArrayList<>(); }

    public AccessMode getAccessMode() { return accessMode; }
    public void setAccessMode(AccessMode accessMode) { this.accessMode = accessMode != null ? accessMode : AccessMode.READ; }

    public boolean isLazyLoad() { return lazyLoad; }
    public void setLazyLoad(boolean lazyLoad) { this.lazyLoad = lazyLoad; }

    public OverridePolicy getOverridePolicy() { return overridePolicy; }
    public void setOverridePolicy(OverridePolicy overridePolicy) { this.overridePolicy = overridePolicy != null ? overridePolicy : OverridePolicy.OVERRIDE; }

    public Map<String, Object> getDefaults() { return defaults; }
    public void setDefaults(Map<String, Object> defaults) { this.defaults = defaults != null ? defaults : new HashMap<>(); }

    public Map<String, Object> getConfig() { return config; }
    public void setConfig(Map<String, Object> config) { this.config = config != null ? config : new HashMap<>(); }

    // ===== 枚举 =====

    /** 知识源类型 */
    public enum SourceType {
        /** 静态JSON配置文件 */
        STATIC_JSON,
        /** 运行时动态查询（如RAG检索） */
        DYNAMIC_QUERY,
        /** LLM生成（如意图分类结果） */
        LLM_GENERATED,
        /** 文件（如system-prompt.md） */
        FILE,
        /** 外部API */
        API
    }

    /** 读写模式 */
    public enum AccessMode {
        READ, WRITE, READ_WRITE
    }

    /** 覆盖策略 */
    public enum OverridePolicy {
        /** 子级覆盖父级 */
        OVERRIDE,
        /** 子级合并到父级 */
        MERGE,
        /** 子级追加到父级列表 */
        APPEND
    }

    // ===== Builder =====

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final KnowledgeBinding instance = new KnowledgeBinding();

        public Builder bindingId(String bindingId) { instance.bindingId = bindingId; return this; }
        public Builder processDefinitionId(String processDefinitionId) { instance.processDefinitionId = processDefinitionId; return this; }
        public Builder swimLaneId(String swimLaneId) { instance.swimLaneId = swimLaneId; return this; }
        public Builder activityId(String activityId) { instance.activityId = activityId; return this; }
        public Builder layer(String layer) { instance.layer = layer; return this; }
        public Builder sourceType(SourceType sourceType) { instance.sourceType = sourceType; return this; }
        public Builder sourceRef(String sourceRef) { instance.sourceRef = sourceRef; return this; }
        public Builder scopeKeys(List<String> scopeKeys) { instance.scopeKeys = scopeKeys != null ? scopeKeys : new ArrayList<>(); return this; }
        public Builder accessMode(AccessMode accessMode) { instance.accessMode = accessMode; return this; }
        public Builder lazyLoad(boolean lazyLoad) { instance.lazyLoad = lazyLoad; return this; }
        public Builder overridePolicy(OverridePolicy overridePolicy) { instance.overridePolicy = overridePolicy; return this; }
        public Builder defaults(Map<String, Object> defaults) { instance.defaults = defaults != null ? defaults : new HashMap<>(); return this; }
        public Builder config(Map<String, Object> config) { instance.config = config != null ? config : new HashMap<>(); return this; }

        public KnowledgeBinding build() { return instance; }
    }

    @Override
    public String toString() {
        return "KnowledgeBinding{" +
                "bindingId='" + bindingId + '\'' +
                ", layer='" + layer + '\'' +
                ", sourceType=" + sourceType +
                ", swimLaneId='" + swimLaneId + '\'' +
                ", activityId='" + activityId + '\'' +
                '}';
    }
}
