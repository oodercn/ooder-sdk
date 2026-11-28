package net.ooder.domain.spi.unit;

import java.util.List;
import java.util.Map;

/**
 * 工具载体契约端口（SPI）—— 内核 {@code net.ooder.studio.chat.unit.tool.ToolUnit} 的业务侧视图。
 *
 * <h3>为什么需要它</h3>
 * <p>业务域（ooder-biz-finance）有 12 个工具类实现内核的 {@code ToolUnit}，而 {@code ToolUnit}
 * 继承 {@code SkillUnit<ChatContext>}、引用 {@code ChatContext} / {@code DesignIntensity} 等
 * 内核与引擎类型 —— 沙箱（ooder-test）不含这些类型，扫描业务包时会
 * {@code NoClassDefFoundError}，因此业务工具无法在沙箱注册。</p>
 *
 * <p>本端口把「工具的最小执行契约」抽象出来：只用 JDK 类型 + {@link ToolInvocationContext}。
 * 内核侧提供适配器，把本端口的实现包装成 {@code ToolUnit} 交给 {@code ToolEngine} 收集，
 * 从而业务侧与内核解耦。</p>
 *
 * <h3>与内核 ToolUnit 的差异（刻意收窄）</h3>
 * <ul>
 *   <li>上下文参数为 {@link ToolInvocationContext}（只读视图），不再是 {@code ChatContext}；</li>
 *   <li>执行结果为 {@link ToolResult}（本文件的嵌套类），不再携带 {@code ToolErrorContext}；</li>
 *   <li>不包含 {@code toFunctionDefinition} / {@code getDesignIntensity} 等服务端专属能力 —— 由内核适配器补齐；
 *       流程绑定与披露级别以**字符串元数据**保留（{@link #getFlowDefId()} 等），不引入内核枚举。</li>
 * </ul>
 *
 * @author OODER Team
 * @since 2026-10-29（finance 内核解耦 P2-1）
 */
public interface ToolUnitPort {

    /** 工具 id（与内核 {@code ToolUnit#getName()} 同义）。 */
    String getName();

    String getDisplayName();

    String getDescription();

    String getCategory();

    /** 参数定义（key = 参数名）。 */
    Map<String, ParamDef> getParamDefs();

    /** 执行工具。 */
    ToolResult execute(Map<String, Object> params, ToolInvocationContext context);

    /** 当前上下文下是否可用（默认可用）。 */
    default boolean isAvailable(ToolInvocationContext context) {
        return true;
    }

    /** 是否需要用户确认（默认不需要）。 */
    default boolean requiresConfirmation() {
        return false;
    }

    /* ================= 载体元数据（P2-c 补齐） =================
     * 内核 `ToolUnit` 的 `getFlowDefId`/`getActivityId`/`getSkillId`/`getDisclosureLevel`
     * 只是**字符串/枚举名的元数据**，不含内核类型，故直接落到端口里，避免迁移后丢失流程绑定与披露级别。
     * 一律返回 null 表示「未声明」，由内核适配器回落到 `ToolUnit` 的默认值。
     * ======================================================== */

    /** 所属流程定义 ID；null = 通用工具，不绑定流程。 */
    default String getFlowDefId() {
        return null;
    }

    /** 所属活动 ID；null = 流程级工具，不绑定活动。 */
    default String getActivityId() {
        return null;
    }

    /** 所属技能 ID；null = 通用工具。 */
    default String getSkillId() {
        return null;
    }

    /**
     * 披露级别名：{@code ALWAYS} / {@code ON_FLOW_SELECTED} / {@code ON_ACTIVITY_START} / {@code ON_DEMAND}。
     * null 表示未声明，由内核按全局默认（{@code ooder.chat.toolSurface.defaultLevel}）决定。
     */
    default String getDisclosureLevel() {
        return null;
    }

    /** 参数定义（与内核 {@code ToolUnit.ParamDef} 字段对齐）。 */
    final class ParamDef {
        private final String name;
        private final String type;
        private final boolean required;
        private final String description;
        private final Object defaultValue;

        public ParamDef(String name, String type, boolean required, String description) {
            this(name, type, required, description, null);
        }

        public ParamDef(String name, String type, boolean required, String description, Object defaultValue) {
            this.name = name;
            this.type = type;
            this.required = required;
            this.description = description;
            this.defaultValue = defaultValue;
        }

        public String getName() { return name; }

        public String getType() { return type; }

        public boolean isRequired() { return required; }

        public String getDescription() { return description; }

        public Object getDefaultValue() { return defaultValue; }
    }

    /** 执行结果（与内核 {@code ToolUnit.ToolResult} 的 success/data/error 对齐）。 */
    final class ToolResult {
        private final boolean success;
        private final Object data;
        private final String error;

        private ToolResult(boolean success, Object data, String error) {
            this.success = success;
            this.data = data;
            this.error = error;
        }

        public static ToolResult ok(Object data) {
            return new ToolResult(true, data, null);
        }

        public static ToolResult error(String error) {
            return new ToolResult(false, null, error);
        }

        /** 与内核 {@code ToolUnit.ToolResult.fail} 同义（便于业务代码平移）。 */
        public static ToolResult fail(String error) {
            return new ToolResult(false, null, error);
        }

        public static ToolResult error(String error, Object data) {
            return new ToolResult(false, data, error);
        }

        public boolean isSuccess() { return success; }

        public Object getData() { return data; }

        public String getError() { return error; }

        /** 便于日志与断言。 */
        @Override
        public String toString() {
            return success ? "ToolResult(ok, data=" + data + ")" : "ToolResult(error=" + error + ")";
        }

        /** 兼容列表型载荷的便捷访问。 */
        @SuppressWarnings("unchecked")
        public List<Object> dataAsList() {
            return data instanceof List ? (List<Object>) data : null;
        }
    }
}
