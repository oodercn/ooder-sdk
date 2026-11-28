package net.ooder.domain.spi.form;

import java.util.Map;

/**
 * 表单字段访问解析端口（JDK-only）。
 *
 * <p><b>职责边界</b>：本接口是"表单侧消费权限属性"的唯一接口点。权限面板、表达式插件、
 * 权限引擎由独立窗口实现；表单侧只定义上下文、调用本接口、把返回值投影到
 * {@code access/readOnly/hidden}。</p>
 *
 * <p><b>契约</b>：返回 {@code fieldKey -> access} 覆盖；access 取值见下方常量。
 * 返回 {@code null} 或空 Map 表示"无覆盖"，调用方按页面定义里的
 * {@code permission.defaultAccess} 回显，不得把空值当作隐藏或只读。</p>
 *
 * <p><b>错误</b>：实现方解析失败必须抛出异常，不得返回空 Map 静默降级。</p>
 */
public interface FormAccessResolver {

    String ACCESS_READ_WRITE = "rw";
    String ACCESS_READ = "r";
    String ACCESS_HIDDEN = "hidden";

    /**
     * @return 字段 key → access（rw/r/hidden）；无覆盖返回空 Map
     */
    Map<String, String> resolve(FormAccessContext context);
}
