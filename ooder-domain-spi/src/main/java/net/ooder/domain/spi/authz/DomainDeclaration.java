package net.ooder.domain.spi.authz;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 域声明（★ 2026-10-17 P0）—— B 层 <code>domain.yaml</code> 的内存模型（**单一真源**）。
 *
 * <p>职责：声明一个专业域（财务/人力/销售/开发…）的
 * <b>数据域、可执行操作、调用维度基线、字段策略</b>。
 * 运行期由 PDP 消费；装载时由 {@link DomainDeclarationValidator} 做 fail-fast 校验。</p>
 *
 * <p>字段语义：
 * <ul>
 *   <li>{@code domain}：专业域 id（如 {@code finance}）；</li>
 *   <li>{@code namespace}：执行体 agentId 的命名空间前缀（如 {@code fin}）；
 *       A2A 入站据此把 {@code toAgentId} 解析为目标专业域（P3）。可空（不承载 A2A 执行体的域无须声明）；</li>
 *   <li>{@code kind}：恒为 {@link DomainKind#PROFESSIONAL}（运行域由平台固定，不在此声明）；</li>
 *   <li>{@code dataDomains}：本域可触达的数据域（仍需 Grant 放行）；</li>
 *   <li>{@code operations}：本域对外可声明的操作 → 级别；</li>
 *   <li>{@code baseline}：**调用维度基线**（最小权限），键为 {@code rt:<运行域>} / {@code pd:<专业域>}；
 *       可被 Grant 放宽但不可越过声明范围；</li>
 *   <li>{@code fieldPolicies}：字段级策略（见 {@link FieldPolicy}）。</li>
 * </ul>
 *
 * <p>为什么基线键也用维度串：调用方可能是运行域（决策/维护/助手），也可能是另一个专业域
 * （如 {@code finance} 读 {@code hr} 的工资数据）。用同一套 {@code rt:}/{@code pd:} 维度表达，
 * 避免"运行域 × 专业域"两套键并存造成语义漂移。</p>
 *
 * @param domain        专业域 id
 * @param namespace     执行体命名空间（agentId 前缀，可空）
 * @param kind          域类型（专业域）
 * @param version       声明版本（用于审计/灰度）
 * @param dataDomains   数据域集合
 * @param operations    操作 id → 级别
 * @param baseline      调用维度 → 基线授权
 * @param fieldPolicies 字段策略
 */
public record DomainDeclaration(
        String domain,
        String namespace,
        DomainKind kind,
        String version,
        Set<String> dataDomains,
        Map<String, OperationLevel> operations,
        Map<String, RuntimeBaseline> baseline,
        List<FieldPolicy> fieldPolicies) {

    public DomainDeclaration {
        domain = domain == null ? null : domain.trim();
        namespace = namespace == null ? null : namespace.trim();
        kind = kind == null ? DomainKind.PROFESSIONAL : kind;
        version = version == null ? "1.0" : version.trim();
        dataDomains = dataDomains == null
                ? Collections.emptySet() : Collections.unmodifiableSet(new LinkedHashSet<>(dataDomains));
        operations = operations == null
                ? Collections.emptyMap() : Collections.unmodifiableMap(new LinkedHashMap<>(operations));
        baseline = baseline == null
                ? Collections.emptyMap() : Collections.unmodifiableMap(new LinkedHashMap<>(baseline));
        fieldPolicies = fieldPolicies == null
                ? Collections.emptyList() : List.copyOf(fieldPolicies);
    }

    /**
     * 运行域基线（最小权限）。
     *
     * @param dataDomains 允许触达的数据域（须是 {@link DomainDeclaration#dataDomains} 的子集）
     * @param operations  允许的操作 id（须是 {@link DomainDeclaration#operations} 的键子集）
     * @param scope       行级范围**上限**（主体级 Grant 只能在此范围内收窄，P2 接入）
     */
    public record RuntimeBaseline(Set<String> dataDomains, Set<String> operations, DataScope scope) {

        public RuntimeBaseline {
            dataDomains = dataDomains == null
                    ? Collections.emptySet() : Collections.unmodifiableSet(new LinkedHashSet<>(dataDomains));
            operations = operations == null
                    ? Collections.emptySet() : Collections.unmodifiableSet(new LinkedHashSet<>(operations));
            scope = scope == null ? DataScope.SELF : scope;
        }

        /** 是否允许该操作。 */
        public boolean allowsOperation(String op) {
            return op != null && operations.contains(op.trim());
        }

        /** 是否允许触达该数据域。 */
        public boolean allowsDataDomain(String dd) {
            return dd != null && dataDomains.contains(dd.trim());
        }
    }
}
