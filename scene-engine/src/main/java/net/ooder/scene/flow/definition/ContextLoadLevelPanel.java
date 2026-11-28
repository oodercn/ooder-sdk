package net.ooder.scene.flow.definition;

import net.ooder.bpm.metadata.annotation.BpmField;
import net.ooder.bpm.metadata.annotation.BpmPanel;

/**
 * 上下文装载级别参数面板 — {@link ContextLoadPolicy} 的 {@code loadLevels} 逐级参数出口。
 *
 * <p><b>★ 路径治理（2026-09-11）：</b>此前 {@code ContextLoadPolicy.LoadLevelConfig} 内部类带
 * {@code @BpmPanel}，被 {@code BpmPanelSchemaReflector#collectFields} 递归展开成
 * <b>无 path 的平铺字段</b>（{@code instanceDataMode} / {@code maxHistoryRounds} / …）——
 * 写入的是 {@code data.instanceDataMode} 这类顶层键，而真实数据在
 * {@code contextLoadPolicy.loadLevels.<层名>.<字段>}（{@link ContextLoadPolicy#fromMap} 不读平铺键），
 * 编辑为静默空操作且污染 definition.json。静态 {@code path} 无法用<b>同一个</b> Java 字段表达
 * {@code standard}/{@code deepDesign} 两套路径，故新增本面板专用声明类（与
 * {@code AgentEventPanelConfig} 同范式）：字段只承载 schema 声明，值由前端按 path 直接从
 * 流程数据的对应嵌套键读写，**不改变 {@code loadLevels} 的持久化形态**（无需数据迁移）。</p>
 *
 * <p><b>键契约</b>：{@code contextLoadPolicy.loadLevels.<level>.<field>}，与
 * {@link ContextLoadPolicy.LoadLevelConfig} 的字段名一一对应（无别名）。</p>
 *
 * <p><b>消费状态（2026-09-12 修正）</b>：本面板字段<b>均有运行时消费方</b>，经
 * {@link ContextLoadPolicyResolver} 落到真实调用点（token 预算 / 历史轮次 / 实例数据粒度 /
 * 装载层范围；{@code deepDesignMode} 另由 ooder-pro {@code ContextLoadPolicyInjector} 消费）。
 * 因此**不再标记 orphan**。</p>
 *
 * <p>历史备注：2026-09-11 接线前，{@code ContextLoadPolicy} 确实全仓零消费，
 * 当时本面板字段统一标记 {@code status="orphan"}；接线后该标注与
 * {@code ContextLoadPolicy#staticLayers}/{@code defaultLoadLevel} 的 orphan 标注一并作废。</p>
 */
@BpmPanel(id = "proc-context-level", name = "装载级别参数", icon = "📦", targetEntity = "process", order = 7)
public class ContextLoadLevelPanel {

    /** 消费状态说明（2026-09-12 修正：接线后已有真实消费方） */
    private static final String CONSUMER_NOTE =
            "ContextLoadPolicyResolver（token 预算 / 历史轮次 / 实例数据粒度 / 装载层范围）"
            + "；deepDesignMode 另由 ooder-pro ContextLoadPolicyInjector 消费";
    /** 层级候选说明 */
    private static final String LAYERS_DESC =
            "逗号分隔的 ContextLayer 名：SYSTEM/PROCESS/KNOWLEDGE/HISTORY/WORKING/EPHEMERAL";

    // ===== standard 级别 =====

    @BpmField(label = "装载层", type = "text", section = "标准级别（standard）", order = 1,
              path = "contextLoadPolicy.loadLevels.standard.layers",
              defaultValue = "SYSTEM,PROCESS,KNOWLEDGE,HISTORY,WORKING",
              description = LAYERS_DESC, consumer = CONSUMER_NOTE, observeKey = "loadLevels.standard.layers")
    private String standardLayers;

    @BpmField(label = "实例数据模式", type = "select", section = "标准级别（standard）", order = 2,
              path = "contextLoadPolicy.loadLevels.standard.instanceDataMode",
              enumClass = "net.ooder.scene.flow.definition.ContextLoadPolicyResolver$InstanceDataMode",
              defaultValue = "summary", description = "summary=摘要（截断）/ detail=明细（全量）/ on-demand=按需（仅键名）",
              consumer = CONSUMER_NOTE, observeKey = "loadLevels.standard.instanceDataMode")
    private String standardInstanceDataMode;

    @BpmField(label = "历史轮次", type = "number", section = "标准级别（standard）", order = 3,
              path = "contextLoadPolicy.loadLevels.standard.maxHistoryRounds",
              defaultValue = "3", description = "该级别最多装载的历史轮次",
              consumer = CONSUMER_NOTE, observeKey = "loadLevels.standard.maxHistoryRounds")
    private Integer standardMaxHistoryRounds;

    @BpmField(label = "Token预算", type = "number", section = "标准级别（standard）", order = 4,
              path = "contextLoadPolicy.loadLevels.standard.tokenBudget",
              defaultValue = "8000", description = "该级别上下文 Token 预算上限",
              consumer = CONSUMER_NOTE, observeKey = "loadLevels.standard.tokenBudget")
    private Integer standardTokenBudget;

    @BpmField(label = "深度设计模式", type = "checkbox", section = "标准级别（standard）", order = 5,
              path = "contextLoadPolicy.loadLevels.standard.deepDesignMode",
              defaultValue = "false", description = "影响 UI 提示与工具可用性",
              consumer = CONSUMER_NOTE, observeKey = "loadLevels.standard.deepDesignMode")
    private Boolean standardDeepDesignMode;

    // ===== deepDesign 级别 =====

    @BpmField(label = "装载层", type = "text", section = "深度设计级别（deepDesign）", order = 1,
              path = "contextLoadPolicy.loadLevels.deepDesign.layers",
              defaultValue = "SYSTEM,PROCESS,KNOWLEDGE,HISTORY,WORKING",
              description = LAYERS_DESC, consumer = CONSUMER_NOTE, observeKey = "loadLevels.deepDesign.layers")
    private String deepDesignLayers;

    @BpmField(label = "实例数据模式", type = "select", section = "深度设计级别（deepDesign）", order = 2,
              path = "contextLoadPolicy.loadLevels.deepDesign.instanceDataMode",
              enumClass = "net.ooder.scene.flow.definition.ContextLoadPolicyResolver$InstanceDataMode",
              defaultValue = "detail", description = "summary=摘要（截断）/ detail=明细（全量）/ on-demand=按需（仅键名）",
              consumer = CONSUMER_NOTE, observeKey = "loadLevels.deepDesign.instanceDataMode")
    private String deepDesignInstanceDataMode;

    @BpmField(label = "历史轮次", type = "number", section = "深度设计级别（deepDesign）", order = 3,
              path = "contextLoadPolicy.loadLevels.deepDesign.maxHistoryRounds",
              defaultValue = "10", description = "该级别最多装载的历史轮次",
              consumer = CONSUMER_NOTE, observeKey = "loadLevels.deepDesign.maxHistoryRounds")
    private Integer deepDesignMaxHistoryRounds;

    @BpmField(label = "Token预算", type = "number", section = "深度设计级别（deepDesign）", order = 4,
              path = "contextLoadPolicy.loadLevels.deepDesign.tokenBudget",
              defaultValue = "32000", description = "该级别上下文 Token 预算上限",
              consumer = CONSUMER_NOTE, observeKey = "loadLevels.deepDesign.tokenBudget")
    private Integer deepDesignTokenBudget;

    @BpmField(label = "深度设计模式", type = "checkbox", section = "深度设计级别（deepDesign）", order = 5,
              path = "contextLoadPolicy.loadLevels.deepDesign.deepDesignMode",
              defaultValue = "true", description = "影响 UI 提示与工具可用性",
              consumer = CONSUMER_NOTE, observeKey = "loadLevels.deepDesign.deepDesignMode")
    private Boolean deepDesignDeepDesignMode;
}
