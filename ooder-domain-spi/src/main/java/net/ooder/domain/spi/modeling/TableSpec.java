package net.ooder.domain.spi.modeling;

import java.util.ArrayList;
import java.util.List;

/**
 * ★ 2026-11-16（formAgent × DSM 重构 M0/M2）：**数据库表规格**。
 *
 * <p>表优先路线的唯一中间结构：{@code CREATE TABLE} 文本 ↔ {@link TableSpec} ↔ 表单规格。
 * 让"贴 DDL 建表""表结构维护""一键生成表单""表单改字段回吐 ALTER SQL"共用同一份数据模型。</p>
 *
 * <p>零依赖（仅 JDK），由 {@code ooder-domain-spi} 承载；实现方为 {@code ooder-biz-form}
 * 的 {@code DdlParser}/{@code DdlEmitter}。</p>
 */
public class TableSpec {

    /** 所属工程（formAgent project，如 {@code workflow}）。 */
    private String project;
    /** 物理表名（如 {@code leave_apply}）。 */
    private String tableName;
    /** 表中文名/标题（优先表 COMMENT）。 */
    private String caption;
    /** 表注释原文。 */
    private String comment;
    /** 目标实体类名（可空，生成时按 caption/表名推导）。 */
    private String entityClassName;
    /** 主键列名（复合主键按顺序）。 */
    private List<String> primaryKeys = new ArrayList<>();
    private List<TableColumn> columns = new ArrayList<>();

    /** 按列名取列（忽略大小写）；未命中返回 {@code null}。 */
    public TableColumn column(String name) {
        if (name == null) {
            return null;
        }
        for (TableColumn c : columns) {
            if (c != null && name.equalsIgnoreCase(c.getName())) {
                return c;
            }
        }
        return null;
    }

    public String getProject() {
        return project;
    }

    public void setProject(String project) {
        this.project = project;
    }

    public String getTableName() {
        return tableName;
    }

    public void setTableName(String tableName) {
        this.tableName = tableName;
    }

    public String getCaption() {
        return caption;
    }

    public void setCaption(String caption) {
        this.caption = caption;
    }

    public String getComment() {
        return comment;
    }

    public void setComment(String comment) {
        this.comment = comment;
    }

    public String getEntityClassName() {
        return entityClassName;
    }

    public void setEntityClassName(String entityClassName) {
        this.entityClassName = entityClassName;
    }

    public List<String> getPrimaryKeys() {
        return primaryKeys;
    }

    public void setPrimaryKeys(List<String> primaryKeys) {
        this.primaryKeys = primaryKeys == null ? new ArrayList<>() : primaryKeys;
    }

    public List<TableColumn> getColumns() {
        return columns;
    }

    public void setColumns(List<TableColumn> columns) {
        this.columns = columns == null ? new ArrayList<>() : columns;
    }
}
