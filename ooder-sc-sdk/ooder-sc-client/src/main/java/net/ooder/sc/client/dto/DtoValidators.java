package net.ooder.sc.client.dto;

import java.util.List;

/**
 * ★ 2026-10-10（标准北向协议 v1.0 §1 序列化契约）：DTO 校验公共支撑。
 *
 * <p>供 {@code net.ooder.sc.client.dto} 下各请求 DTO 的 {@code validate()} 复用，
 * 统一落实四条约定：</p>
 * <ul>
 *   <li><b>D5</b> 收全错误（返回 {@code List<String>}，不 fail-fast）；</li>
 *   <li><b>D6</b> 枚举值域校验（{@link #oneOf}）；</li>
 *   <li><b>D8</b> 长度上限与 DDL 的 {@code VARCHAR(n)} 逐字对齐，越界即拒；</li>
 *   <li>§1.4 可空性：请求侧「字段缺失 ≡ 字段为 null ≡ 不修改」，可选字段不强制。</li>
 * </ul>
 */
final class DtoValidators {

    private DtoValidators() {
    }

    /** 空串与 null 等价（§1.4）。 */
    static boolean blank(String s) {
        return s == null || s.trim().isEmpty();
    }

    /** D5 + D8：**必填** + 长度上限（越界即拒，不靠 DB 截断）。 */
    static void required(List<String> errs, String field, String value, int maxLen) {
        if (blank(value)) {
            errs.add(field + " 必填");
        } else if (value.length() > maxLen) {
            errs.add(field + " 超长(>" + maxLen + ")");
        }
    }

    /** D8：**可选** + 长度上限（null / 缺失不校验）。 */
    static void optional(List<String> errs, String field, String value, int maxLen) {
        if (value != null && value.length() > maxLen) {
            errs.add(field + " 超长(>" + maxLen + ")");
        }
    }

    /** D6：枚举值域校验（null / 空跳过；**大小写不敏感**——入参与允许值各自规整后逐项比对）。
     *
     * <p>★ 修复（2026-10-11，O-7 运行态验收发现）：原实现把入参 {@code toUpperCase()} 后与**原样**允许值比对，
     * 对**小写值域**枚举（如 {@code deployment: local|remote}、{@code delegateMode: forced|normal}）恒不相等 ⇒
     * 一旦提供该字段即被误判「非法」（kb 上报实测 400）。改为 {@link String#equalsIgnoreCase} 逐项比对。</p> */
    static void oneOf(List<String> errs, String field, String value, List<String> allowed) {
        if (value == null || value.trim().isEmpty()) {
            return;
        }
        String v = value.trim();
        for (String a : allowed) {
            if (a != null && a.equalsIgnoreCase(v)) {
                return;
            }
        }
        errs.add(field + " 非法(仅 " + allowed + ")");
    }
}
