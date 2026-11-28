package net.ooder.scene.skill.knowledge;

/**
 * 知识库绑定信息
 *
 * <p>表示场景组与知识库的绑定关系，包含绑定状态、优先级和配置信息。</p>
 *
 * <p><b>版本历史：</b></p>
 * <ul>
 *   <li>3.1.0 - 合并自 net.ooder.scene.knowledge.KnowledgeBindingInfo</li>
 *   <li>新增字段：bindingId, boundBy, layer (替换 scope)</li>
 * </ul>
 *
 * <h3>状态说明：</h3>
 * <ul>
 *   <li><b>ACTIVE</b>: 激活状态，可用于检索</li>
 *   <li><b>INACTIVE</b>: 停用状态，不可用于检索</li>
 *   <li><b>ERROR</b>: 错误状态，绑定异常</li>
 * </ul>
 *
 * <h3>优先级说明：</h3>
 * <ul>
 *   <li>数值越高优先级越高</li>
 *   <li>默认优先级为 0</li>
 *   <li>范围：-100 到 100</li>
 * </ul>
 *
 * @author ooder
 * @version 3.2.0
 * @since 2.3.2
 */
public class KnowledgeBinding {

    /**
     * 绑定状态枚举
     */
    public enum Status {
        /** 激活状态 */
        ACTIVE,
        /** 停用状态 */
        INACTIVE,
        /** 错误状态 */
        ERROR
    }

    // ===== 合并自 KnowledgeBindingInfo 的字段 =====
    private String bindingId;
    private String sceneGroupId;
    private String knowledgeBaseId;
    private String knowledgeBaseName;
    private String boundBy;
    private int priority;
    private long bindTime;

    // ===== 来自原 KnowledgeBinding 的字段 =====
    private String kbId;
    private String kbName;
    private String layer;
    private Status status;
    private KnowledgeConfig config;

    // ===== ★ 2026-09-07 W2-3 接线（spec）：领域/流程分类 中间层绑定维度 =====
    /** 关联的流程领域（ProcessDefinition.domain），用于"领域→分类→场景组→活动"递进绑定；null=不参与领域匹配 */
    private String domain;
    /** 关联的流程分类（ProcessDefinition.classification）；null=不参与分类匹配 */
    private String classification;

    public KnowledgeBinding() {
        this.bindingId = java.util.UUID.randomUUID().toString().replace("-", "");
        this.priority = 0;
        this.status = Status.ACTIVE;
        this.config = new KnowledgeConfig();
        this.bindTime = System.currentTimeMillis();
    }

    // ===== 合并字段的 Getter/Setter =====

    public String getBindingId() {
        return bindingId;
    }

    public void setBindingId(String bindingId) {
        this.bindingId = bindingId;
    }

    public String getSceneGroupId() {
        return sceneGroupId;
    }

    public void setSceneGroupId(String sceneGroupId) {
        this.sceneGroupId = sceneGroupId;
    }

    public String getKnowledgeBaseId() {
        return knowledgeBaseId != null ? knowledgeBaseId : kbId;
    }

    public void setKnowledgeBaseId(String knowledgeBaseId) {
        this.knowledgeBaseId = knowledgeBaseId;
        if (this.kbId == null) {
            this.kbId = knowledgeBaseId;
        }
    }

    public String getKnowledgeBaseName() {
        return knowledgeBaseName != null ? knowledgeBaseName : kbName;
    }

    public void setKnowledgeBaseName(String knowledgeBaseName) {
        this.knowledgeBaseName = knowledgeBaseName;
        if (this.kbName == null) {
            this.kbName = knowledgeBaseName;
        }
    }

    public String getBoundBy() {
        return boundBy;
    }

    public void setBoundBy(String boundBy) {
        this.boundBy = boundBy;
    }

    public int getPriority() {
        return priority;
    }

    public void setPriority(int priority) {
        if (priority < -100 || priority > 100) {
            throw new IllegalArgumentException("priority must be between -100 and 100");
        }
        this.priority = priority;
    }

    public long getBindTime() {
        return bindTime;
    }

    public void setBindTime(long bindTime) {
        this.bindTime = bindTime;
    }

    // ===== 原 KnowledgeBinding 字段的 Getter/Setter =====

    // ===== SkillFlow Activity 维度字段 =====
    /** 关联的Activity定义ID(设计时)，标识知识所属的编排步骤定义 */
    private String activityDefId;
    /** 关联的Activity实例ID(运行时)，标识知识绑定的特定执行实例 */
    private String activityInstId;
    /** 关联的Activity历史ID(审核时)，标识知识的历史参考记录 */
    private String activityHistoryId;

    public String getActivityDefId() {
        return activityDefId;
    }

    public void setActivityDefId(String activityDefId) {
        this.activityDefId = activityDefId;
    }

    public String getActivityInstId() {
        return activityInstId;
    }

    public void setActivityInstId(String activityInstId) {
        this.activityInstId = activityInstId;
    }

    public String getActivityHistoryId() {
        return activityHistoryId;
    }

    public void setActivityHistoryId(String activityHistoryId) {
        this.activityHistoryId = activityHistoryId;
    }

    public String getLayer() {
        return layer;
    }

    public void setLayer(String layer) {
        this.layer = layer;
    }

    // ===== W2-3 领域/分类 getter/setter =====

    public String getDomain() {
        return domain;
    }

    public void setDomain(String domain) {
        this.domain = domain;
    }

    public String getClassification() {
        return classification;
    }

    public void setClassification(String classification) {
        this.classification = classification;
    }

    public Status getStatus() {
        return status != null ? status : Status.ACTIVE;
    }

    public void setStatus(Status status) {
        this.status = status;
    }

    public KnowledgeConfig getConfig() {
        return config != null ? config : new KnowledgeConfig();
    }

    public void setConfig(KnowledgeConfig config) {
        this.config = config;
    }

    // ===== 便捷方法 =====

    public boolean isActive() {
        return getStatus() == Status.ACTIVE;
    }

    public void activate() {
        this.status = Status.ACTIVE;
    }

    public void deactivate() {
        this.status = Status.INACTIVE;
    }

    public void markError() {
        this.status = Status.ERROR;
    }

    @Override
    public String toString() {
        return "KnowledgeBinding{" +
            "bindingId='" + bindingId + '\'' +
            ", sceneGroupId='" + sceneGroupId + '\'' +
            ", knowledgeBaseId='" + getKnowledgeBaseId() + '\'' +
            ", knowledgeBaseName='" + getKnowledgeBaseName() + '\'' +
            ", layer='" + layer + '\'' +
            ", activityDefId='" + activityDefId + '\'' +
            ", activityInstId='" + activityInstId + '\'' +
            ", activityHistoryId='" + activityHistoryId + '\'' +
            ", domain='" + domain + '\'' +
            ", classification='" + classification + '\'' +
            ", boundBy='" + boundBy + '\'' +
            ", priority=" + priority +
            ", bindTime=" + bindTime +
            ", status=" + status +
            '}';
    }
}
