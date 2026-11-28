package net.ooder.domain.spi.authz;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * 字段级策略（★ 2026-10-17 P0/P2）。
 *
 * <p>为什么需要**两个维度**：同一字段对"运行域调用"和"专业域调用"的可读性不同。
 * 例：{@code hr.employee.salary} 对调用方专业域 {@code finance} 可读，但
 * {@code hr.employee.idCard} 对 {@code finance} 不可读（财务能看工资、看不到完整员工信息）。</p>
 *
 * <p><b>维度格式（强制）</b>：
 * <ul>
 *   <li>{@code rt:<id>} —— 调用方是运行域（decision / maintain / assistant）；</li>
 *   <li>{@code pd:<id>} —— 调用方是专业域（finance / hr / sales / dev…）。</li>
 * </ul>
 * 不带前缀的条目由校验器判为非法（避免"看起来生效、实际维度不明"）。</p>
 *
 * <p>语义：
 * <ol>
 *   <li>{@code deny} 优先：命中即不返回该字段；</li>
 *   <li>{@code allow} 非空时，仅命中的维度可读；未命中按 deny 处理；</li>
 *   <li>{@code maskKeep > 0} 时，对可读方做掩码（保留末尾 N 位）。</li>
 * </ol>
 *
 * @param field    字段路径（点分，如 {@code hr.employee.salary}）
 * @param allow    允许维度（{@code rt:} / {@code pd:} 前缀）
 * @param deny     拒绝维度（与 allow 不得有交集）
 * @param maskKeep 掩码保留位数；{@code 0} = 不掩码
 */
public record FieldPolicy(String field, Set<String> allow, Set<String> deny, int maskKeep) {

    /** 运行域维度前缀。 */
    public static final String RT = "rt:";

    /** 专业域维度前缀。 */
    public static final String PD = "pd:";

    private static final java.util.regex.Pattern ID_PATTERN =
            java.util.regex.Pattern.compile("[a-z][a-z0-9_-]*");

    public FieldPolicy {
        field = field == null ? null : field.trim();
        allow = normalize(allow);
        deny = normalize(deny);
    }

    private static Set<String> normalize(Set<String> in) {
        if (in == null) {
            return Collections.emptySet();
        }
        Set<String> out = new LinkedHashSet<>();
        for (String s : in) {
            if (s != null && !s.trim().isEmpty()) {
                out.add(s.trim());
            }
        }
        return Collections.unmodifiableSet(out);
    }

    /**
     * 该调用维度是否可读（不含掩码判定）。
     *
     * @param dimension 调用维度：{@code rt:<运行域>} 或 {@code pd:<专业域>}；可为 null（按未命中处理）
     */
    public boolean readableBy(String dimension) {
        if (dimension != null && deny.contains(dimension)) {
            return false;
        }
        return allow.isEmpty() || (dimension != null && allow.contains(dimension));
    }

    /** 该调用维度读取时是否需要掩码。 */
    public boolean maskedFor(String dimension) {
        return readableBy(dimension) && maskKeep > 0;
    }

    /** 维度是否合法（{@code rt:<id>} / {@code pd:<id>}）。 */
    public static boolean isDimension(String dimension) {
        if (dimension == null) {
            return false;
        }
        String v = dimension.trim();
        if (v.startsWith(RT)) {
            return ID_PATTERN.matcher(v.substring(RT.length())).matches();
        }
        if (v.startsWith(PD)) {
            return ID_PATTERN.matcher(v.substring(PD.length())).matches();
        }
        return false;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof FieldPolicy other)) {
            return false;
        }
        return maskKeep == other.maskKeep
                && Objects.equals(field, other.field)
                && Objects.equals(allow, other.allow)
                && Objects.equals(deny, other.deny);
    }

    @Override
    public int hashCode() {
        return Objects.hash(field, allow, deny, maskKeep);
    }

    @Override
    public String toString() {
        return "FieldPolicy{" + field + ", allow=" + allow + ", deny=" + deny + ", maskKeep=" + maskKeep + '}';
    }
}
