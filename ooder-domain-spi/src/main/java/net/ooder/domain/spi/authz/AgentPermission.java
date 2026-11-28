package net.ooder.domain.spi.authz;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 执行体权限（★ 2026-10-17 P0/P2）—— B 层 <code>domain.yaml</code> 的 <code>agents</code> 段。
 *
 * <p>与 {@link DomainDeclaration} 的分工：域声明是**域级基线**；本类是**执行体级收窄**
 * （只能比域基线更严，不能更宽 —— 由校验器强制）。</p>
 *
 * @param callableBy      允许调用本执行体的调用维度（{@code rt:<运行域>} / {@code pd:<专业域>}）；
 *                        空集 = 不可被任何调用方调用（默认拒绝，必须显式声明）
 * @param operations      本执行体允许的操作 id（须在所属域 {@code operations} 内）
 * @param dataDomains     本执行体可触达的数据域（须在所属域 {@code dataDomains} 内）
 * @param fieldPolicyMode 字段策略来源：{@link FieldPolicyMode#INHERIT} 用域声明；
 *                        {@link FieldPolicyMode#OVERRIDE} 由执行体覆盖（P5 再实现覆盖细节）
 */
public record AgentPermission(
        Set<String> callableBy,
        Set<String> operations,
        Set<String> dataDomains,
        FieldPolicyMode fieldPolicyMode) {

    public AgentPermission {
        callableBy = callableBy == null
                ? Collections.emptySet() : Collections.unmodifiableSet(new LinkedHashSet<>(callableBy));
        operations = operations == null
                ? Collections.emptySet() : Collections.unmodifiableSet(new LinkedHashSet<>(operations));
        dataDomains = dataDomains == null
                ? Collections.emptySet() : Collections.unmodifiableSet(new LinkedHashSet<>(dataDomains));
        fieldPolicyMode = fieldPolicyMode == null ? FieldPolicyMode.INHERIT : fieldPolicyMode;
    }

    /** 字段策略来源。 */
    public enum FieldPolicyMode {
        /** 继承域声明（默认）。 */
        INHERIT,
        /** 执行体覆盖（P5 落地）。 */
        OVERRIDE
    }

    /** 某个调用维度是否可调用本执行体。 */
    public boolean callableBy(String dimension) {
        return dimension != null && callableBy.contains(dimension);
    }
}
