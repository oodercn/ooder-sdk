package net.ooder.domain.spi.modeling;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ★ 2026-11-16（formAgent × DSM 重构 M0）：**统一模型规格**。
 *
 * <p>三条正向路线（视图优先 / 表优先 / 模型优先）与四类逆向来源（{@code .cls} / DDL /
 * 表元数据 / Java 实体）最终都归一为本结构，再由同一生成链产出 {@code .cls} + Java 工程。
 * {@link #source} 只记录"从哪来"，下游生成不按来源分支。</p>
 */
public class ModelSpec {

    public static final String SOURCE_TABLE_FIRST = "table-first";
    public static final String SOURCE_VIEW_FIRST = "view-first";
    public static final String SOURCE_MODEL_FIRST = "model-first";
    public static final String SOURCE_REVERSE = "reverse";

    private String project;
    /** 领域 id（如 {@code form}/{@code dsm}），空则用 {@code form}。 */
    private String domainId;
    /** 实体类名（PascalCase，如 {@code LeaveApply}）。 */
    private String entityName;
    private String entityCaption;
    private String tableName;
    /** 主键字段名。 */
    private String primaryKey;
    private String source;
    private List<ModelField> fields = new ArrayList<>();
    /** 来源证据（如 {@code {"table":"leave_apply","ddl":"sha256:..."}}）。 */
    private Map<String, String> evidence = new LinkedHashMap<>();

    public String getProject() {
        return project;
    }

    public void setProject(String project) {
        this.project = project;
    }

    public String getDomainId() {
        return domainId;
    }

    public void setDomainId(String domainId) {
        this.domainId = domainId;
    }

    public String getEntityName() {
        return entityName;
    }

    public void setEntityName(String entityName) {
        this.entityName = entityName;
    }

    public String getEntityCaption() {
        return entityCaption;
    }

    public void setEntityCaption(String entityCaption) {
        this.entityCaption = entityCaption;
    }

    public String getTableName() {
        return tableName;
    }

    public void setTableName(String tableName) {
        this.tableName = tableName;
    }

    public String getPrimaryKey() {
        return primaryKey;
    }

    public void setPrimaryKey(String primaryKey) {
        this.primaryKey = primaryKey;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public List<ModelField> getFields() {
        return fields;
    }

    public void setFields(List<ModelField> fields) {
        this.fields = fields == null ? new ArrayList<>() : fields;
    }

    public Map<String, String> getEvidence() {
        return evidence;
    }

    public void setEvidence(Map<String, String> evidence) {
        this.evidence = evidence == null ? new LinkedHashMap<>() : evidence;
    }
}
