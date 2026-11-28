package net.ooder.sdk.nlp.context;

import java.io.Serializable;

/**
 * 对话-页面 N:N 绑定关系
 * 替代 Conversation.pageId 的 1:1 限制
 *
 * <p>同一对话中用户可能操作多个页面（如"在供应商页面加字段，再创建订单页面"），
 * 1:1 绑定无法表达这种 N:N 关系。
 *
 * @since v2.0
 */
public class PageBinding implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 页面角色 */
    public enum Role {
        /** 主页面 — 当前对话的主要操作目标 */
        PRIMARY,
        /** 次要页面 — 对话中临时打开或引用的页面 */
        SECONDARY
    }

    private String convoId;
    private String pageId;
    private String className;
    private Role role;
    private long createdAt;
    private long lastAccessedAt;

    public PageBinding() {
        this.createdAt = System.currentTimeMillis();
        this.lastAccessedAt = this.createdAt;
    }

    public PageBinding(String convoId, String pageId, String className, Role role) {
        this.convoId = convoId;
        this.pageId = pageId;
        this.className = className;
        this.role = role;
        this.createdAt = System.currentTimeMillis();
        this.lastAccessedAt = this.createdAt;
    }

    /** 便捷工厂 — 创建主页面绑定 */
    public static PageBinding primary(String convoId, String pageId, String className) {
        return new PageBinding(convoId, pageId, className, Role.PRIMARY);
    }

    /** 便捷工厂 — 创建次要页面绑定 */
    public static PageBinding secondary(String convoId, String pageId, String className) {
        return new PageBinding(convoId, pageId, className, Role.SECONDARY);
    }

    /** 更新最后访问时间 */
    public void touch() {
        this.lastAccessedAt = System.currentTimeMillis();
    }

    // ===== Getters & Setters =====

    public String getConvoId() { return convoId; }
    public void setConvoId(String convoId) { this.convoId = convoId; }

    public String getPageId() { return pageId; }
    public void setPageId(String pageId) { this.pageId = pageId; }

    public String getClassName() { return className; }
    public void setClassName(String className) { this.className = className; }

    public Role getRole() { return role; }
    public void setRole(Role role) { this.role = role; }

    public long getCreatedAt() { return createdAt; }
    public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }

    public long getLastAccessedAt() { return lastAccessedAt; }
    public void setLastAccessedAt(long lastAccessedAt) { this.lastAccessedAt = lastAccessedAt; }

    @Override
    public String toString() {
        return "PageBinding{convoId=" + convoId + ", pageId=" + pageId +
               ", className=" + className + ", role=" + role + "}";
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        PageBinding that = (PageBinding) o;
        return java.util.Objects.equals(convoId, that.convoId) &&
               java.util.Objects.equals(pageId, that.pageId);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(convoId, pageId);
    }
}
