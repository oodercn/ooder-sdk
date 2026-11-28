package net.ooder.domain.spi.form;

import java.util.List;
import java.util.Map;

/**
 * 工程作用域表单定义只读端口（JDK-only）。
 *
 * <p><b>唯一来源</b>：pageDesigner 工程页面 {@code .cls}。{@code formRef} 即页面
 * {@code className}（如 {@code view.ExpenseClaim}）；解析必须携带 {@code projectId}，
 * 不允许退回全局 classpath 命名空间。</p>
 *
 * <p><b>错误</b>：工程不存在、页面不存在、页面结构不合法、select 缺选项，一律抛出异常，
 * 由上层带上下文报出；禁止返回 null 后静默回退。</p>
 */
public interface ProjectFormDefinitionPort {

    String API_VERSION = "ooder.form/v1";

    /**
     * 读取并投影表单定义。
     *
     * @return v1 形态：{@code apiVersion/projectId/formRef/name/pagePath/fields}
     */
    Map<String, Object> load(String projectId, String formRef);

    /** 页面是否存在（不创建、不返回空定义）。 */
    boolean exists(String projectId, String formRef);

    /**
     * 列出工程内可作为表单的页面（{@code view.*} 下的 {@code .cls}）。
     *
     * @return 每项至少含 {@code projectId/formRef/name/pagePath}
     */
    List<Map<String, Object>> list(String projectId);
}
