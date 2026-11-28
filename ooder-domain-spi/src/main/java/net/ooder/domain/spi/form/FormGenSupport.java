package net.ooder.domain.spi.form;

/**
 * ★ 2026-10-11（跨模块迁移 + 依赖倒置）：**表单生成支撑端口（SPI）**。
 *
 * <p>表单生成能力（外部表单 → 实体 / 页面 .cls / DBFirst tables/relations / 对齐报告 / 流程质检 /
 * 布局增强）已**整体迁入 C 层业务包** {@code ooder-biz-form}
 * （{@code net.ooder.studio.chat.gen.form.*}）。A 层（平台基线 {@code ooder-pro}）不再持有表单领域语义，
 * 改为经本端口（依赖倒置）调用：端口落在中立契约模块 {@code ooder-domain-spi}，实现由 C 层提供
 * （{@code FormGenSupportAdapter}），经 {@code META-INF/services} 在 B 领域包 {@code ooder-domain-form} 声明。</p>
 *
 * <h3>为什么全部用 {@code Object} 型参数</h3>
 * <p>本契约模块**零依赖**（只用 JDK），不能引用 {@code AggRootBuild} / {@code EntityModel} /
 * {@code JSONObject} / {@code CustomViewMeta} 等任何实现侧类型 —— 否则依赖倒置前功尽弃。故参数与返回值
 * 一律声明为 {@code Object}，由调用方与实现方在各自可解析真实类型的一侧完成强转。</p>
 *
 * <h3>失败口径</h3>
 * <p>实现缺席时由调用方降级（返回 0 / 空 / 记 WARN），不静默假装完成。</p>
 */
public interface FormGenSupport {

    /** 生成能力是否可用。 */
    boolean available();

    /**
     * ★ B03 修复：中文业务名 → 字段名（小驼峰）。
     *
     * <p>由 C 层业务词典（{@code BusinessNaming.preferName}）实现；**无法识别时返回 {@code null}**，
     * 调用方据此显式降级/报错，绝不返回拼音或 {@code fieldN} 这类"猜"出来的名字。</p>
     *
     * <p>默认实现返回 {@code null}：端口未提供命名能力时，调用方走既有降级路径（并记录告警）。</p>
     */
    default String businessFieldName(String cnLabel) {
        return null;
    }

    /** 从工程模块的 llmMeta 注入 1:N（DddRefsWiring.attachFromModule）；返回注入条数。 */
    int attachDddRefsFromModule(Object aggRootBuild, String className, String projectName);

    /**
     * ★ 2026-10-11（CodeGen Agent 独立服务 P1）：从**自包含 spec**注入 1:N
     * （{@code DddRefsWiring.attach}）—— 关系已随 spec 提供（{@code {o2mRefs:[...]}}，JSON 对象/字符串/Map），
     * 实现**不得**再查引擎。返回注入条数；{@code dddRefs} 为空或不可解析 → 0（不抛）。
     */
    int attachDddRefs(Object aggRootBuild, Object dddRefs);

    /** 主实体 + 明细子实体 → DBFirst tables（EntityModelTableAssembler.toTables）。 */
    java.util.List<java.util.Map<String, Object>> assembleTables(Object entityModel);

    /** 单个实体 → 表结构（EntityModelTableAssembler.toTableInfo）。 */
    java.util.Map<String, Object> assembleTableInfo(Object entityModel);

    /** 主实体 1:N → DBFirst relations（EntityModelTableAssembler.toRelations）。 */
    java.util.List<java.util.Map<String, Object>> assembleRelations(Object entityModel);

    /** 外部表单生成（ExternalFormGenerationService.generate）。 */
    Object generateExternalForm(Object formSchema, String projectName, String workspaceRoot,
                                String entityClassName, String domainId);

    /** 写 .cls 到 FS 真源（ExternalFormGenerationService.writeCls）。 */
    String writeCls(Object cls, String workspaceRoot, String projectName, String className);

    /** 把 .cls 注册为平台模块（ExternalFormGenerationService.registerAsModule）。 */
    boolean registerAsModule(Object cls, String projectName, String className);

    /** 字段对齐报告（FieldAlignmentReport.build）。 */
    Object buildAlignmentReport(Object formSchema, String source, String projectName, String domainId);

    /** 对齐报告一行式摘要（FieldAlignmentReport.summaryLine）。 */
    String alignmentSummaryLine(Object report);

    /** 流程定义质量检查（FlowDefinitionQualityChecker.check）。 */
    Object checkFlowDefinition(Object definition);

    /** 流程质量一行式摘要（FlowDefinitionQualityChecker.summaryLine）。 */
    String qualitySummaryLine(Object quality);

    /** 应用 Form 按钮布局（FormLayoutBuilder.applyFormButtonLayout）。 */
    void applyFormButtonLayout(Object viewMeta, Object llmMeta);

    /** 应用 LLM 返回的 formLayout（FormLayoutBuilder.applyFormLayout）。 */
    void applyFormLayout(Object viewMeta, Object fields, Object llmMeta);

    /** SimpleComboMeta → 正确 Meta 子类升级（FormLayoutBuilder.upgradeSimpleComboMeta）。 */
    void upgradeSimpleComboMeta(Object fieldFormConfig, Object comboInputType);

    /** 为 combobox 字段填充下拉选项（FormLayoutBuilder.applyFieldChoices）。 */
    boolean applyFieldChoices(Object fieldFormConfig, String englishName, String fieldName, Object llmMeta);

    /** 为 combobox 字段填充默认选项（FormLayoutBuilder.applyDefaultFieldChoices）。 */
    void applyDefaultFieldChoices(Object fieldFormConfig, Object choices);

    /** 创建 Form 布局配置生成器（FormLayoutConfigGenerator 实例，实现 NlpConfigGenerator）。 */
    Object createFormLayoutConfigGenerator();

    /**
     * ★ 2026-10-11（CodeGen Agent 独立服务 P1 · 第二批）：把一次外部表单生成结果装配成
     * **自包含 GenerationSpec**（{@code Map}，键名见 {@code net.ooder.codegen.spi.GenerationSpec}）——
     * 供调用方直接传给 {@code CodeGenGeneratePort.generate(spec)}，使 A 侧适配器**无需再查引擎**。
     *
     * <p>要求：入参 {@code generationResult} = {@link #generateExternalForm} 的返回（含 {@code cls}/
     * {@code o2mRefs}/{@code relations}/{@code tables}/{@code bundle}/{@code domainId}）。返回的 spec 应尽量填全
     * {@code projectName / className / moduleViewType / viewMeta / dddRefs / domainId / entityModel /
     * relations / tables}；缺失项（如离线无法构造 viewMeta）应如实缺省并记日志，由调用方回退旧路径。</p>
     */
    Object buildGenerationSpec(Object generationResult, String buildLevel, String batchId);
}
