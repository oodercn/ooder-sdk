package net.ooder.bpm.metadata.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * BPM 流程定义字段元数据注解 — 驱动前端属性面板动态渲染。
 *
 * <p>标注在 ActivityDefinition / Transition / ProcessDefinition 及其子 Bean 的字段上，
 * 由 {@code BpmPanelSchemaReflector} 反射生成前端可消费的 schema JSON。</p>
 *
 * <p>设计原则：</p>
 * <ul>
 *   <li>每个字段的 label/type/defaultValue/required 等元数据在此声明，前端零硬编码</li>
 *   <li>{@code visibleWhen} 支持简化条件表达式（如 "taskMode == 'SCENE_GROUP'"）控制字段可见性</li>
 *   <li>{@code enumClass} 关联 Java 枚举类，反射自动生成 select 选项</li>
 *   <li>{@code section} 将字段归组到面板的某个 section 下</li>
 * </ul>
 *
 * @see BpmPanel
 * @see BpmEnum
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface BpmField {

    /** 显示标签（中文） */
    String label();

    /** 控件类型：text/textarea/number/select/checkbox/section/grid/keyvalue/color */
    String type() default "text";

    /** 默认值（字符串表示，反射器按字段类型转换） */
    String defaultValue() default "";

    /** 是否必填 */
    boolean required() default false;

    /** 是否只读 */
    boolean readonly() default false;

    /** 所属分组标题（如"基本信息"/"LLM配置"/"执行者"），空字符串=不归组 */
    String section() default "";

    /** 字段排序（越小越靠前，默认999） */
    int order() default 999;

    /**
     * 可见条件（简化表达式，非完整SpEL）。
     * 支持语法：{@code field == 'VALUE'} / {@code field != 'VALUE'} / {@code field in ('A','B')}
     * 多条件用 && 连接，如：{@code type == 'TASK' && taskMode == 'SCENE_GROUP'}
     */
    String visibleWhen() default "";

    /** 关联枚举类全名（type=select 时使用，如 "net.ooder.bpm.metadata.enums.ActivityType"） */
    String enumClass() default "";

    /** 字段说明（hover提示） */
    String description() default "";

    /** 单位（如"毫秒"/"小时"/"ms"） */
    String unit() default "";

    /** 数值最小值（字符串表示） */
    String min() default "";

    /** 数值最大值（字符串表示） */
    String max() default "";

    /** 占位提示文本 */
    String placeholder() default "";

    /** JSON 路径前缀（如 "config." 表示该字段存储在 config Map 内，空=顶层字段） */
    String path() default "";

    /**
     * ★ 弹出选择器类型（2026-09-08 泛活动属性闭环）：非空时 type=text 字段渲染为"输入框+选择按钮"。
     * <p>取值与前端 {@code _pickerField} 的 iconMap/titleMap 对齐：
     * person/org/role/agent/mcp/form/service/tree/person-tree/org-tree。</p>
     */
    String pickerType() default "";

    /**
     * ★ 选择器数据源短名（2026-09-08）：与前端 {@code _getDataSourceMapping} 白名单对齐，
     * 如 persons/organizations/roles/forms/services/agentList/agentCapabilities/llmModels/mcpNetworks 等。
     * 为空时前端按 pickerType 兜底（person-tree→persons、其余 tree→organizations）。
     */
    String dataSource() default "";

    /**
     * ★ 渲染形态覆盖（2026-09-08）：如 "radio" 时 select 字段强制渲染为单选按钮组。
     * <p>前端 {@code _renderSchemaField} 已支持 {@code f.renderAs === 'radio'} 分支，
     * 此前注解无该属性导致该分支永不触发。留空时前端按枚举项数(≤6)自动转 radio。</p>
     */
    String renderAs() default "";

    /**
     * ★ PA-32（2026-09-11 属性体系对齐）：运行时消费方描述。
     *
     * <p>形如 {@code "HumanBehaviorAssembler#applyRedlineRule"} / {@code "ActivityDispatcher:1272"}，
     * 由反射器下发到 schema，前端在字段 hover / 提示中展示。</p>
     *
     * <p>目的：把文章《当 Agent 成为同事》§3.2 的「读而不发 / 写而不判」断链
     * 从"事后审计"前移为"配置期可见"——设计者能直接看到该配置是否有真实消费方。</p>
     */
    String consumer() default "";

    /**
     * ★ PA-32：观测键 —— 该属性在事件载荷 / 审计记录中的键名，用于事后回溯"配了什么"。
     * <p>如 {@code "critical"} / {@code "redlineReason"}；留空表示暂无独立观测键。</p>
     */
    String observeKey() default "";

    /**
     * ★ PA-32：属性状态 —— {@code active}（默认）/ {@code deprecated}（已废弃，保留兼容）/
     * {@code orphan}（当前无消费方，配置不生效）。
     * <p>前端对非 active 字段置灰并给出提示，避免"配了不生效"的错觉。</p>
     */
    String status() default "";
}
