package net.ooder.domain.spi.form;

/**
 * `.cls` 组装端口（契约）。
 *
 * <p><b>为什么需要这个端口</b>：`.cls` 有两条生产入口 ——
 * 注解构建（{@code C2UBuildController.buildView}）与 DSM 驱动构建（{@code ViewBuildPortAdapter}）。
 * 两条入口各自拼 JSON/写盘，导致"同一页面、不同入口、产物不同"（尺寸缺失、下拉映射丢失）。
 * 本端口把「模块组件 → `.cls` 文本」的归一逻辑收口为一份实现，两个入口都调它。</p>
 *
 * <p><b>实现方</b>：{@code ooder-biz-form} 的 {@code ClsComposer}
 * （通过 {@code META-INF/services} 注册），消费方用 {@link java.util.ServiceLoader} 惰性解析；
 * 解析不到时消费方按"原样序列化 + 告警"降级，不阻断构建。</p>
 *
 * <p><b>约束</b>：本接口只用 JDK 类型（本模块零依赖），不得引入 fastjson/ouc 等实现依赖。</p>
 */
public interface ClsComposePort {

    /**
     * 把模块组件 JSON 组装为可落盘的 `.cls` 文本。
     *
     * @param componentJson      {@code JSON.toJSONString(module.getComponent())}
     * @param annotationCarriers 注解载体类（视图接口 / Impl），可为空
     * @return 归一后的 `.cls` 文本；任何异常都应降级返回入参原文
     */
    String compose(String componentJson, Class<?>[] annotationCarriers);
}
