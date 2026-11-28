package net.ooder.domain.spi.form;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * 表单字段访问上下文的只读快照（JDK-only）。
 *
 * <p>由 runtime / display 侧构造，交给 {@link FormAccessResolver} 解析字段级权限覆盖。
 * 表单侧只负责提供上下文与消费结果，不持有权限引擎实现。</p>
 */
public final class FormAccessContext {

    private final String projectId;
    private final String formRef;
    private final String activityDefId;
    private final String humanMode;
    private final String userId;
    private final Set<String> roles;

    public FormAccessContext(String projectId,
                             String formRef,
                             String activityDefId,
                             String humanMode,
                             String userId,
                             Set<String> roles) {
        this.projectId = Objects.requireNonNull(projectId, "projectId 不能为空");
        this.formRef = Objects.requireNonNull(formRef, "formRef 不能为空");
        this.activityDefId = activityDefId == null ? "" : activityDefId;
        this.humanMode = humanMode == null ? "" : humanMode;
        this.userId = userId == null ? "" : userId;
        this.roles = roles == null
                ? Collections.<String>emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<String>(roles));
    }

    public String getProjectId() {
        return projectId;
    }

    public String getFormRef() {
        return formRef;
    }

    public String getActivityDefId() {
        return activityDefId;
    }

    public String getHumanMode() {
        return humanMode;
    }

    public String getUserId() {
        return userId;
    }

    public Set<String> getRoles() {
        return roles;
    }
}
