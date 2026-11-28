package net.ooder.scene.context.kernel;

/**
 * 上下文内核运行模式（双跑影子比对的开关）。
 *
 * <ul>
 *   <li>{@link #LEGACY} — 默认。legacy 路径为唯一权威，内核完全惰性（零行为变化）；</li>
 *   <li>{@link #SHADOW} — 双跑：legacy 仍为权威，内核**并行**执行并比对，差异只告警不生效；</li>
 *   <li>{@link #KERNEL} — 内核为权威（批 3 起启用，本批不启用）。</li>
 * </ul>
 *
 * <p>未知取值一律回落 {@link #LEGACY}（fail-safe：绝不因配置写错而意外切换权威）。</p>
 */
public enum ContextKernelMode {

    LEGACY("legacy"),
    SHADOW("shadow"),
    KERNEL("kernel");

    private final String code;

    ContextKernelMode(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    /** 内核是否参与（shadow 或 kernel）。 */
    public boolean isEnabled() {
        return this != LEGACY;
    }

    public boolean isShadow() {
        return this == SHADOW;
    }

    public boolean isKernel() {
        return this == KERNEL;
    }

    /** 解析配置值；未知/空值回落 {@link #LEGACY}。 */
    public static ContextKernelMode from(String value) {
        if (value != null) {
            String normalized = value.trim().toLowerCase(java.util.Locale.ROOT);
            for (ContextKernelMode mode : values()) {
                if (mode.code.equals(normalized)) {
                    return mode;
                }
            }
        }
        return LEGACY;
    }
}
