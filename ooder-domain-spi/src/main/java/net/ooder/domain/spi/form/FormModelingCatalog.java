package net.ooder.domain.spi.form;

import java.util.List;

/**
 * ★ 2026-10-11（formAgent 泛化）：**表单建模模式目录端口（SPI）**。
 *
 * <p>声明表单中心支持的三条正向建模管线：{@code dbfirst}（数据库优先）/ {@code viewfirst}
 * （视图优先）/ {@code module}（元字段直建）。宿主只按本端口枚举可用模式并按
 * {@link #flowIdFor(String)} 路由到对应流程定义；<b>模式语义与流程绑定由实现方（领域包）声明</b>，
 * 宿主不硬编码任何模式名。</p>
 *
 * <h3>契约口径</h3>
 * <ul>
 *   <li>宿主只依赖本接口；能力缺席 → 空列表（调用方降级为通用问答）；</li>
 *   <li>实现方：{@code ooder-biz-form} 的 {@code FormModelingCatalogImpl}。</li>
 * </ul>
 *
 * <p>本接口零依赖（仅 JDK），由 {@code ooder-domain-spi} 模块承载。</p>
 */
public interface FormModelingCatalog {

    /**
     * 支持的建模模式键清单（如 {@code ["dbfirst","viewfirst","module"]}）。
     *
     * @return 模式键集合；能力缺席 → 空列表
     */
    List<String> modelingModes();

    /**
     * 建模模式 → 流程定义 ID。
     *
     * @return 未知模式 → {@code null}
     */
    String flowIdFor(String mode);

    /**
     * 默认建模模式（用户未显式指定时使用）。
     *
     * @return 默认模式键；能力缺席 → {@code null}
     */
    default String defaultMode() {
        return null;
    }
}
