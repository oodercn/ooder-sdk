package net.ooder.domain.spi.authz;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 域声明校验器（★ 2026-10-17 P0）—— B 层装载期的**质量门**（fail-fast）。
 *
 * <p>为什么需要：域/权限是安全边界，**声明写错不能"尽力而为"**。与
 * {@code BizNamespacePreflight} 同风格——校验失败即拒绝装载并输出可定位的错误清单。</p>
 *
 * <p>校验项：
 * <ol>
 *   <li>域 id / 命名空间 / 数据域 id / 操作 id 的格式；</li>
 *   <li>{@code kind} 必须为专业域（运行域由平台固定，禁止在领域包声明）；</li>
 *   <li>专业域至少声明一个数据域；操作表非空；</li>
 *   <li>基线键必须是合法调用维度（{@code rt:<运行域>} / {@code pd:<专业域>}）；
 *       其数据域/操作必须**是域声明的子集**；</li>
 *   <li>字段策略：字段非空、allow/deny 不交、maskKeep ≥ 0、同字段不得重复声明；</li>
 *   <li>执行体权限（若提供）：callableBy 非空、操作/数据域必须是域声明的**子集**（只收窄不放宽）。</li>
 * </ol>
 */
public final class DomainDeclarationValidator {

    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_-]*");
    private static final Pattern OP_ID = Pattern.compile("[a-z][a-z0-9._-]*");

    private DomainDeclarationValidator() {
    }

    /**
     * 校验域声明（不校验执行体权限）。
     *
     * @return 错误清单；空列表 = 通过
     */
    public static List<String> validate(DomainDeclaration d) {
        return validate(d, null);
    }

    /**
     * 校验域声明 + 执行体权限。
     *
     * @param d      域声明（null ⇒ 直接报错）
     * @param agents 执行体 → 权限（可为 null；键为 agent capability，如 {@code reimburse}）
     * @return 错误清单；空列表 = 通过
     */
    public static List<String> validate(DomainDeclaration d, Map<String, AgentPermission> agents) {
        List<String> errs = new ArrayList<>();
        if (d == null) {
            errs.add("domain.yaml: 声明为空");
            return errs;
        }
        if (isBlank(d.domain()) || !ID.matcher(d.domain()).matches()) {
            errs.add("domain: 非法 id '" + d.domain() + "'（须匹配 " + ID.pattern() + "）");
        }
        if (!isBlank(d.namespace()) && !ID.matcher(d.namespace()).matches()) {
            errs.add("namespace: 非法 id '" + d.namespace() + "'（须匹配 " + ID.pattern() + "）");
        }
        if (d.kind() != DomainKind.PROFESSIONAL) {
            errs.add("kind: 领域包只能声明 PROFESSIONAL 域（当前=" + d.kind()
                    + "）；运行域由平台固定");
        }
        if (d.dataDomains().isEmpty()) {
            errs.add("dataDomains: 专业域至少声明一个数据域");
        }
        for (String dd : d.dataDomains()) {
            if (isBlank(dd) || !ID.matcher(dd).matches()) {
                errs.add("dataDomains: 非法 id '" + dd + "'");
            }
        }
        if (d.operations().isEmpty()) {
            errs.add("operations: 不能为空（至少声明一个操作）");
        }
        for (Map.Entry<String, OperationLevel> e : d.operations().entrySet()) {
            if (isBlank(e.getKey()) || !OP_ID.matcher(e.getKey()).matches()) {
                errs.add("operations: 非法 id '" + e.getKey() + "'（须匹配 " + OP_ID.pattern() + "）");
            }
            if (e.getValue() == null) {
                errs.add("operations['" + e.getKey() + "']: 缺少 level（READ/WRITE/CONTROL）");
            }
        }
        // 基线：键必须是合法调用维度（rt:/pd:）；范围必须是域声明的子集
        for (Map.Entry<String, DomainDeclaration.RuntimeBaseline> e : d.baseline().entrySet()) {
            String dim = e.getKey();
            if (!FieldPolicy.isDimension(dim)) {
                errs.add("baseline: 非法调用维度 '" + dim + "'（须为 rt:<运行域> 或 pd:<专业域>）");
                continue;
            }
            DomainDeclaration.RuntimeBaseline b = e.getValue();
            if (b == null) {
                errs.add("baseline[" + dim + "]: 基线为空");
                continue;
            }
            for (String dd : b.dataDomains()) {
                if (!d.dataDomains().contains(dd)) {
                    errs.add("baseline[" + dim + "].dataDomains: '" + dd
                            + "' 不在域声明 dataDomains 内（基线只能收窄，不能放宽）");
                }
            }
            for (String op : b.operations()) {
                if (!d.operations().containsKey(op)) {
                    errs.add("baseline[" + dim + "].operations: '" + op
                            + "' 不在域声明 operations 内（基线只能收窄，不能放宽）");
                }
            }
        }
        // 字段策略：唯一字段、allow/deny 不交、maskKeep ≥ 0
        Set<String> seenFields = new HashSet<>();
        for (FieldPolicy fp : d.fieldPolicies()) {
            if (fp == null) {
                errs.add("fieldPolicies: 存在空项");
                continue;
            }
            if (isBlank(fp.field())) {
                errs.add("fieldPolicies: field 为空");
                continue;
            }
            if (!seenFields.add(fp.field())) {
                errs.add("fieldPolicies: 字段 '" + fp.field() + "' 重复声明（单一真源，禁止冲突）");
            }
            Set<String> both = new HashSet<>(fp.allow());
            both.retainAll(fp.deny());
            if (!both.isEmpty()) {
                errs.add("fieldPolicies['" + fp.field() + "']: allow 与 deny 交集非空 " + both);
            }
            for (String dim : fp.allow()) {
                if (!FieldPolicy.isDimension(dim)) {
                    errs.add("fieldPolicies['" + fp.field() + "'].allow: 非法维度 '" + dim
                            + "'（须为 rt:<运行域> 或 pd:<专业域>）");
                }
            }
            for (String dim : fp.deny()) {
                if (!FieldPolicy.isDimension(dim)) {
                    errs.add("fieldPolicies['" + fp.field() + "'].deny: 非法维度 '" + dim
                            + "'（须为 rt:<运行域> 或 pd:<专业域>）");
                }
            }
            if (fp.maskKeep() < 0) {
                errs.add("fieldPolicies['" + fp.field() + "']: maskKeep 不能为负");
            }
        }
        // 执行体权限：只收窄不放宽
        if (agents != null) {
            for (Map.Entry<String, AgentPermission> e : agents.entrySet()) {
                String cap = e.getKey();
                AgentPermission p = e.getValue();
                if (p == null) {
                    errs.add("agents['" + cap + "].permissions: 为空");
                    continue;
                }
                if (p.callableBy().isEmpty()) {
                    errs.add("agents['" + cap + "].permissions.callableBy: 不能为空（默认拒绝，需显式声明）");
                }
                for (String dim : p.callableBy()) {
                    if (!FieldPolicy.isDimension(dim)) {
                        errs.add("agents['" + cap + "].permissions.callableBy: 非法维度 '" + dim
                                + "'（须为 rt:<运行域> 或 pd:<专业域>）");
                    }
                }
                for (String op : p.operations()) {
                    if (!d.operations().containsKey(op)) {
                        errs.add("agents['" + cap + "].permissions.operations: '" + op
                                + "' 不在域声明内");
                    }
                }
                for (String dd : p.dataDomains()) {
                    if (!d.dataDomains().contains(dd)) {
                        errs.add("agents['" + cap + "].permissions.dataDomains: '" + dd
                                + "' 不在域声明内");
                    }
                }
            }
        }
        return errs;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
