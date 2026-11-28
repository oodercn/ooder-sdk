package net.ooder.skills.executor;

/**
 * ★ S3-二期 三-2(2026-10-07)：**技能调用结果**（能力族门面 {@link SkillExecutor} 的返回）。
 *
 * <p>★ 本类由 {@code scene-engine} 的 {@code net.ooder.scene.skill.SkillResult} **原样上移**至
 * L0 技能契约模块（{@code skills-framework}）。</p>
 *
 * <p>约定：门面**不抛异常**给调用方 —— 载体内部异常一律折成 {@link #fail(String)}，
 * 便于上层统一呈现与埋点（与既有工具的"失败即数据"口径一致）。</p>
 */
public final class SkillResult {

    private final boolean ok;
    private final Object data;
    private final String error;

    private SkillResult(boolean ok, Object data, String error) {
        this.ok = ok;
        this.data = data;
        this.error = error;
    }

    public static SkillResult ok(Object data) {
        return new SkillResult(true, data, null);
    }

    public static SkillResult fail(String error) {
        return new SkillResult(false, null, error);
    }

    public boolean isOk() {
        return ok;
    }

    public Object data() {
        return data;
    }

    public String error() {
        return error;
    }

    @Override
    public String toString() {
        return ok ? ("SkillResult{ok, data=" + data + "}") : ("SkillResult{fail, error=" + error + "}");
    }
}
