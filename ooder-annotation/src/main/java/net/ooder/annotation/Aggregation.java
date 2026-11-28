package net.ooder.annotation;


import net.ooder.annotation.CustomAction;

import java.lang.annotation.*;

@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.FIELD, ElementType.TYPE})
public @interface Aggregation {

    String domainId() default "default";

    String moduleName() default "";

    UserSpace[] userSpace() default {};

    AggregationType type() default AggregationType.VIEW;

    Class<? extends CustomAction>[] implActions() default {};

    Class entityClass() default Void.class;

    Class sourceClass() default Void.class;

    /**
     * ★ 2026-10-27（N1 · 语义拆分）：**实现锚点** —— 契约对应的服务端口/实现类型。
     *
     * <p>唯一语义：C 层实现类 {@code implements} 它，平台据此定位实现实例
     * （{@code EsbUtil.parExpression(rootClass)}）。org 蓝本 21/21 全部指向
     * {@code net.ooder.org.domain.**XxxService} 端口，且端口零注解。</p>
     *
     * <p><b>不要再用它表达"视图类 / 菜单根"</b> —— 分别用 {@link #viewEntityClass()}
     * 与 {@link #menuRootClass()}。两者未设置时由 {@link AggregationSupport} 回落到本属性，
     * 以保证零行为变化（逐级迁移）。</p>
     */
    Class rootClass() default Void.class;

    /**
     * ★ 2026-10-27（N1）：**页面视图实体**类（表单/网格/页签等视图接口），
     * 供 {@code C2UBuildController} 纠正 {@code viewClassName}。
     *
     * <p>未设置 → 回落 {@link #rootClass()}（旧行为）。</p>
     */
    Class viewEntityClass() default Void.class;

    /**
     * ★ 2026-10-27（N1）：**菜单根**类（菜单挂载点 / 端点类），
     * 供 {@code AbstractHandler} / {@code RequestMethodBean} / {@code BaseInterceptor} /
     * {@code CustomViewMeta} / {@code AggregationManager} 解析 handler 与 domain。
     *
     * <p>未设置 → 回落 {@link #rootClass()}（旧行为）。</p>
     */
    Class menuRootClass() default Void.class;

}
