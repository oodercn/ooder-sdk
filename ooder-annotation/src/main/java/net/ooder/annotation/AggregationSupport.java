package net.ooder.annotation;

/**
 * ★ 2026-10-27（N1 · {@link Aggregation} 语义拆分）读取辅助。
 *
 * <p>背景：{@code @Aggregation.rootClass} 历史上同时承担 4 种含义
 * （聚合配置 / buildView 采集 / 分类注册键 / 视图实体或菜单根）。N1 把后两者拆成
 * {@link Aggregation#viewEntityClass()} 与 {@link Aggregation#menuRootClass()}，
 * 但**存量契约不迁移也不会变行为**：两个新属性未设置时，本类按旧语义回落到 {@code rootClass}。</p>
 *
 * <p>因此调用方只应通过本类取值，不要直接读 {@code rootClass()} 去表达视图/菜单语义；
 * {@code rootClass()} 的剩余唯一语义是"实现锚点"（{@code EsbUtil.parExpression} 的目标类型）。</p>
 *
 * @author ooder
 */
public final class AggregationSupport {

    private AggregationSupport() {
    }

    /**
     * 实现锚点：{@code rootClass}（唯一语义，不做回落）。
     *
     * @return 未设置（null / {@code Void.class}）时返回 {@code null}
     */
    public static Class<?> servicePort(Aggregation agg) {
        return agg == null ? null : nullable(agg.rootClass());
    }

    /**
     * 页面视图实体类：{@code viewEntityClass} → {@code rootClass}（旧行为回落）。
     */
    public static Class<?> viewEntityClass(Aggregation agg) {
        if (agg == null) {
            return null;
        }
        Class<?> v = nullable(agg.viewEntityClass());
        return v != null ? v : nullable(agg.rootClass());
    }

    /**
     * 菜单根类：{@code menuRootClass} → {@code rootClass}（旧行为回落）。
     */
    public static Class<?> menuRootClass(Aggregation agg) {
        if (agg == null) {
            return null;
        }
        Class<?> m = nullable(agg.menuRootClass());
        return m != null ? m : nullable(agg.rootClass());
    }

    private static Class<?> nullable(Class<?> clazz) {
        return (clazz == null || Void.class.equals(clazz)) ? null : clazz;
    }
}
