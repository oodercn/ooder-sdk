package net.ooder.domain.spi.form;

import java.util.Map;

/**
 * ★ 2026-10-11（formAgent 泛化）：**外部表单导入端口（SPI）—— 对外转接入口之一**。
 *
 * <p>声明"从外部系统导入表单定义"的适配器（第三方 SaaS / OpenAPI / 自定义）。
 * 宿主或表单中心按 {@link #supports(String)} 选择适配器，调用 {@link #importForm(Map)}
 * 得到统一的 {@code formSchema} 结构（{@code {title, fields:[{key,label,type,role}]}}），
 * 再喂给建模管线。</p>
 *
 * <h3>契约口径</h3>
 * <ul>
 *   <li>一个来源一个实现，可并存；宿主/表单中心按 {@code sourceType} 路由；</li>
 *   <li>返回结构统一为 {@code formSchema}，不含来源专有字段（来源信息可放 {@code _source}）；</li>
 *   <li>实现方：{@code ooder-biz-form} 的 {@code *FormImportProvider}。</li>
 * </ul>
 *
 * <p>本接口零依赖（仅 JDK），由 {@code ooder-domain-spi} 模块承载。</p>
 */
public interface FormImportProvider {

    /** 来源标识（如 {@code dingtalk} / {@code youcheng}）。 */
    String providerId();

    /** 展示名。 */
    String displayName();

    /** 是否支持该来源类型。 */
    boolean supports(String sourceType);

    /**
     * 导入一次外部表单。
     *
     * @param request 导入请求（来源相关，至少含 {@code sourceType} 与来源标识）
     * @return 统一 {@code formSchema}；失败 → 含 {@code error} 键的 Map（不抛异常）
     */
    Map<String, Object> importForm(Map<String, Object> request);
}
