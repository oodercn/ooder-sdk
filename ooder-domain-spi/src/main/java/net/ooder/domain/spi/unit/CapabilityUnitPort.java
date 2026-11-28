package net.ooder.domain.spi.unit;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 能力载体契约端口（SPI）—— 内核 {@code net.ooder.studio.chat.unit.capability.CapabilityUnit} 的业务侧视图。
 *
 * <h3>为什么需要它</h3>
 * <p>内核 {@code CapabilityUnit} 继承 {@code SkillUnit<CapabilityContext>}，并依赖
 * {@code CapabilityDeclaration} / {@code ToolRef} 注解与 {@code CapabilityContext} —— 这些都在
 * Studio 内核里，业务包实现它就无法在沙箱（ooder-test）扫描。</p>
 *
 * <p>本端口只保留「一个能力带多个工具、按 toolId 路由执行」的最小契约：
 * {@code execute(toolId, params, ctx)} + 参数定义查询 + 路由参数剥离。
 * 注解声明（{@code @CapabilityDeclaration}）与渐进披露由内核适配器补齐，不进入 SPI。</p>
 *
 * @author OODER Team
 * @since 2026-10-29（finance 内核解耦 P2-2）
 */
public interface CapabilityUnitPort {

    /** args 中显式指定工具的键（路由参数，不透传给载体）。 */
    String ARG_TOOL_ID = "toolId";

    /** 能力 id（内核侧由 {@code @CapabilityDeclaration.id()} 提供，适配器负责注入）。 */
    String getCapabilityId();

    /** 载体原生执行方法（多工具分发）。 */
    Object execute(String toolId, Map<String, Object> params, ToolInvocationContext context);

    /** 指定工具的参数定义；无定义返回空 Map。 */
    default Map<String, ToolUnitPort.ParamDef> getParamDefs(String toolId) {
        return Collections.emptyMap();
    }

    /** 解析本次调用的 toolId：仅认 {@code args["toolId"]}（声明优先级由内核适配器补齐）。 */
    default String resolveToolId(Map<String, Object> args) {
        if (args == null) {
            return null;
        }
        Object v = args.get(ARG_TOOL_ID);
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }

    /** 去掉路由参数（{@code toolId} 不是业务参数）。 */
    default Map<String, Object> stripRoutingArgs(Map<String, Object> args) {
        if (args == null || !args.containsKey(ARG_TOOL_ID)) {
            return args;
        }
        Map<String, Object> clean = new LinkedHashMap<>(args);
        clean.remove(ARG_TOOL_ID);
        return clean;
    }
}
