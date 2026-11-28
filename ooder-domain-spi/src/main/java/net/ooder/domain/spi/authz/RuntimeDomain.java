package net.ooder.domain.spi.authz;

import java.util.Locale;

/**
 * 固定运行域（★ 2026-10-17 P0）—— 平台内置、**不可被领域包扩展**。
 *
 * <p>与"专业域"（财务/人力/销售/开发…，可平行扩展）正交：
 * 运行域决定**能做什么（操作门阀）**，专业域决定**能看哪类数据（数据边界）**。</p>
 *
 * <p>产品口径（2026-10-17 已锁定）：
 * <ul>
 *   <li>{@link #DECISION}：可查看部署/运行/业务汇总，<b>禁止</b>重启、改配置、改代码；</li>
 *   <li>{@link #MAINTAIN}：可生成/编译/部署/诊断开发制品，<b>禁止</b>读取财务/人事明细；</li>
 *   <li>{@link #ASSISTANT}：面向个人（local 数据 + 技能共享等 P2P 应用），<b>不直读业务库</b>。</li>
 * </ul>
 */
public enum RuntimeDomain {

    /** 数据决策域。 */
    DECISION("decision", "数据决策域"),

    /** 开发维护域。 */
    MAINTAIN("maintain", "开发维护域"),

    /** 助手域（个人向：本地数据 + 技能共享/P2P）。 */
    ASSISTANT("assistant", "助手域");

    private final String id;
    private final String label;

    RuntimeDomain(String id, String label) {
        this.id = id;
        this.label = label;
    }

    public String id() {
        return id;
    }

    public String label() {
        return label;
    }

    /**
     * 按 id 反查（大小写不敏感）。
     *
     * @return 命中返回枚举；未登记返回 {@code null}（调用方据此 fail-fast 或走 observe）
     */
    public static RuntimeDomain of(String id) {
        if (id == null) {
            return null;
        }
        String v = id.trim().toLowerCase(Locale.ROOT);
        if (v.isEmpty()) {
            return null;
        }
        for (RuntimeDomain d : values()) {
            if (d.id.equals(v)) {
                return d;
            }
        }
        return null;
    }
}
