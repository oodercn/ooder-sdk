package net.ooder.domain.spi.authz;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 一次**主体域授权**（★ 2026-10-18 Grant 管理面）。
 *
 * <p>与 B 层 {@code domain.yaml} 的分工：
 * <ul>
 *   <li>{@code domain.yaml} 声明"这个域最多能做什么"（域基线 + 执行体上限）；</li>
 *   <li>{@code Grant} 声明"这个主体实际被允许做什么"——只能收窄，不能越过声明。</li>
 * </ul>
 *
 * <p>主体匹配：{@code subject} 为主键（通常是 personId），{@code aliases} 可放手机号/账号/旧 personId，
 * 以兼容 org 与财务本地账号两套身份口径。</p>
 *
 * @param subject     主体 id（personId / account）
 * @param subjectName 主体展示名
 * @param aliases     主体别名（手机号/账号/其它 personId）
 * @param domain      专业域 id；{@code "*"} 表示全域（仅超级管理员使用）
 * @param agents      允许的执行体 capability；空集或含 {@code "*"} = 该域全部执行体
 * @param dataDomains 允许触达的数据域；空集 = 继承域基线
 * @param operations  允许的操作；空集 = 继承域基线
 * @param scope       行级范围；{@code null} = 继承域基线
 * @param superAdmin  是否超级管理员（可访问所有 agent/域）
 * @param enabled     是否启用
 * @param source      来源（seed/api/nl）
 * @param updatedAt   更新时间（epoch millis）
 * @param entryVisible 是否在域条/入口清单中可见；{@code false} 表示该授权只用于底层取数，不暴露域标签
 */
public record Grant(
        String subject,
        String subjectName,
        Set<String> aliases,
        String domain,
        Set<String> agents,
        Set<String> dataDomains,
        Set<String> operations,
        DataScope scope,
        boolean superAdmin,
        boolean enabled,
        String source,
        long updatedAt,
        Boolean entryVisible) {

    public static final String WILDCARD = "*";

    public Grant {
        subject = subject == null ? null : subject.trim();
        subjectName = subjectName == null ? "" : subjectName.trim();
        aliases = aliases == null ? Collections.emptySet() : Collections.unmodifiableSet(new LinkedHashSet<>(aliases));
        domain = domain == null || domain.trim().isEmpty() ? WILDCARD : domain.trim();
        agents = agents == null ? Collections.emptySet() : Collections.unmodifiableSet(new LinkedHashSet<>(agents));
        dataDomains = dataDomains == null
                ? Collections.emptySet() : Collections.unmodifiableSet(new LinkedHashSet<>(dataDomains));
        operations = operations == null
                ? Collections.emptySet() : Collections.unmodifiableSet(new LinkedHashSet<>(operations));
        source = source == null || source.trim().isEmpty() ? "api" : source.trim();
        updatedAt = updatedAt <= 0 ? System.currentTimeMillis() : updatedAt;
        // 缺省可见：兼容旧 JSON / 旧 org 行（没有该字段时不应误隐藏域标签）
        entryVisible = entryVisible == null ? Boolean.TRUE : entryVisible;
    }

    /** 兼容旧调用（无 entryVisible，默认可见）。 */
    public Grant(String subject, String subjectName, Set<String> aliases, String domain,
                 Set<String> agents, Set<String> dataDomains, Set<String> operations,
                 DataScope scope, boolean superAdmin, boolean enabled, String source, long updatedAt) {
        this(subject, subjectName, aliases, domain, agents, dataDomains, operations,
                scope, superAdmin, enabled, source, updatedAt, Boolean.TRUE);
    }

    /** 兼容旧调用：默认非超级管理员、启用、api 来源。 */
    public Grant(String subject, String subjectName, String domain,
                 Set<String> operations, Set<String> dataDomains, DataScope scope) {
        this(subject, subjectName, Collections.emptySet(), domain, Collections.emptySet(),
                dataDomains, operations, scope, false, true, "api", System.currentTimeMillis());
    }

    /** 超级管理员授权（全域、全部执行体、全部数据域、全部操作）。 */
    public static Grant superAdmin(String subject, String subjectName, Set<String> aliases, String source) {
        return new Grant(subject, subjectName, aliases, WILDCARD,
                Set.of(WILDCARD), Set.of(WILDCARD), Set.of(WILDCARD), DataScope.ALL,
                true, true, source, System.currentTimeMillis());
    }

    /** 主体是否命中本授权（主键或别名）。 */
    public boolean matchesSubject(String id) {
        if (id == null || id.trim().isEmpty()) {
            return false;
        }
        String v = id.trim();
        return v.equals(subject) || aliases.contains(v);
    }

    /** 域是否命中（精确域或通配）。 */
    public boolean matchesDomain(String target) {
        return WILDCARD.equals(domain) || (target != null && domain.equals(target.trim()));
    }

    /** 是否允许某执行体 capability（空集/通配 = 全域执行体）。 */
    public boolean allowsAgent(String capability) {
        if (superAdmin || agents.isEmpty() || agents.contains(WILDCARD)) {
            return true;
        }
        return capability != null && agents.contains(capability.trim());
    }

    /** 是否允许某操作（空集 = 继承域基线）。 */
    public boolean declaresOperation(String op) {
        return operations.isEmpty() || (op != null && operations.contains(op.trim()));
    }

    /** 是否允许某数据域（空集 = 继承域基线）。 */
    public boolean declaresDataDomain(String dd) {
        return dataDomains.isEmpty() || (dd != null && dataDomains.contains(dd.trim()));
    }

    /** 是否在域条/入口清单中可见（null 视为 true）。 */
    public boolean isEntryVisible() {
        return entryVisible == null || entryVisible;
    }

    /** 序列化视图（fastjson2 对 record 的自动序列化不稳定，统一用 Map 出参）。 */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("subject", subject);
        m.put("subjectName", subjectName);
        m.put("aliases", new ArrayList<>(aliases));
        m.put("domain", domain);
        m.put("agents", new ArrayList<>(agents));
        m.put("dataDomains", new ArrayList<>(dataDomains));
        m.put("operations", new ArrayList<>(operations));
        m.put("scope", scope == null ? null : scope.name());
        m.put("superAdmin", superAdmin);
        m.put("enabled", enabled);
        m.put("source", source);
        m.put("updatedAt", updatedAt);
        m.put("entryVisible", isEntryVisible());
        return m;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Grant g)) {
            return false;
        }
        return superAdmin == g.superAdmin && enabled == g.enabled
                && Objects.equals(subject, g.subject) && Objects.equals(domain, g.domain);
    }

    @Override
    public int hashCode() {
        return Objects.hash(subject, domain, superAdmin, enabled);
    }
}
