package net.ooder.scene.flow.definition;

import java.util.ArrayList;
import java.util.List;

import net.ooder.bpm.metadata.annotation.BpmField;

/**
 * ★ 阶段定义 — 流程中的一个执行阶段(P1 分阶段架构)。
 *
 * <p>阶段(Phase)是业务流程中一组逻辑内聚活动的集合，具备:</p>
 * <ul>
 *   <li>明确入口: 上一阶段的产出物 + entryCondition</li>
 *   <li>明确出口: 本阶段的产出物 + exitHumanActivityId 确认</li>
 *   <li>独立时间轴: 阶段内活动有独立的时间轴，不与其他阶段交叉</li>
 *   <li>plan作用域: 阶段内的plan仅包含本阶段活动，不预测后续阶段</li>
 *   <li>HUMAN作用域: 阶段的HUMAN仅影响本阶段，不跨阶段</li>
 *   <li>可回滚: 阶段是最小回滚单位，拒绝时回退到阶段入口</li>
 * </ul>
 *
 * <p>阶段间通过产出物契约衔接，阶段内可包含多个子流程，
 * 阶段是时间轴推进的基本单位。阶段严格按时间轴处理，
 * 每一个阶段完毕后再继续下一个阶段(HUMAN安排在阶段结合点)，
 * 阶段允许自动推进(autoAdvance)。</p>
 *
 * <h3>5个标准阶段分类(classification):</h3>
 * <ul>
 *   <li>UNDERSTAND — 理解阶段(意图分类+字段提取+意图确认)</li>
 *   <li>PLAN — 规划阶段(执行计划生成+计划确认)</li>
 *   <li>DESIGN — 设计阶段(组件生成+质量校验+设计审批)</li>
 *   <li>INTEGRATE — 集成阶段(集成+最终审批)</li>
 *   <li>DEPLOY — 部署阶段(部署)</li>
 * </ul>
 *
 * @see ProcessDefinition#getPhases()
 * @see ActivityDefinition#getPhaseRef()
 */
public class PhaseDefinition {

    /** 阶段ID，如 "phase_understand" */
    @BpmField(label = "阶段ID", type = "text", readonly = true, required = true, section = "基本信息", order = 1,
              description = "阶段唯一标识，如 phase_understand")
    private String phaseId;

    /** 阶段显示名，如 "理解" */
    @BpmField(label = "阶段名称", type = "text", section = "基本信息", order = 2,
              description = "阶段显示名称")
    private String displayName;

    /** 阶段顺序(1-based)，按时间轴推进 */
    @BpmField(label = "阶段顺序", type = "number", section = "基本信息", order = 3,
              defaultValue = "1", description = "阶段顺序(1-based)，按时间轴推进")
    private int order;

    /** 阶段分类: UNDERSTAND/PLAN/DESIGN/INTEGRATE/DEPLOY/CUSTOM */
    /**
     * 阶段分类（**自由文本**，非枚举）。
     *
     * <p>★ 2026-10-16 属性面板审计：原为 {@code type="select"} 但无 {@code enumClass} ⇒ 前端下拉恒空
     * （配了也选不出值）。不补枚举的原因：执行侧**零消费**（{@code PhaseManager} 只按 phaseId/order
     * 推进，不判 classification），且 {@code UnifiedSceneLlmConfig.PHASE_TEMPERATURE_MAP} 的温度
     * 键集（UNDERSTAND/DESIGN/GENERATE/QUALITY/INTEGRATE）与本字段描述的值域并不一致 ——
     * 此时造枚举等于给死配置发身份证，还会引入第三套键名。故退化为 text，值域说明保留在 description，
     * 待执行侧真正按分类分流时再收敛为枚举。</p>
     */
    @BpmField(label = "阶段分类", type = "text", section = "基本信息", order = 4,
              description = "UNDERSTAND=理解 / PLAN=规划 / DESIGN=设计 / INTEGRATE=集成 / DEPLOY=部署 / CUSTOM=自定义")
    private String classification;

    /** 阶段入口条件(EL表达式)，如 "confirmedIntent != null"。空表示无条件(上一阶段完成即进入) */
    @BpmField(label = "入口条件", type = "textarea", section = "阶段控制", order = 11,
              placeholder = "如: confirmedIntent != null",
              description = "阶段入口条件(EL表达式)，空表示无条件")
    private String entryCondition;

    /** 阶段入口活动ID(阶段第一个活动) */
    @BpmField(label = "入口活动ID", type = "text", section = "阶段控制", order = 12,
              description = "阶段第一个活动ID")
    private String startActivityId;

    /** 阶段出口HUMAN活动ID(阶段最后一个HUMAN，确认后推进到下一阶段) */
    @BpmField(label = "出口HUMAN活动ID", type = "text", section = "阶段控制", order = 13,
              description = "阶段出口HUMAN活动ID，确认后推进到下一阶段")
    private String exitHumanActivityId;

    /** 阶段产出物标识列表(产出物契约) */
    @BpmField(label = "产出物列表", type = "grid", section = "阶段控制", order = 14,
              description = "阶段产出物标识列表(产出物契约)")
    private List<String> producedOutputs = new ArrayList<>();

    /** 阶段图标(remix icon class) */
    @BpmField(label = "阶段图标", type = "text", section = "展现", order = 21,
              description = "阶段图标(remix icon class)")
    private String icon;

    /** 阶段主题色(hex, 如 #4FC3F7)。设计器画布阶段列/泳道渲染用。空则由 classification 派生兜底色 */
    @BpmField(label = "阶段颜色", type = "color", section = "展现", order = 23,
              description = "阶段主题色(hex)，设计器阶段列渲染用")
    private String phaseColor;

    /** 阶段预估时长(ms)，用于前端进度预估。0=未知 */
    @BpmField(label = "预估时长", type = "number", section = "展现", order = 22,
              defaultValue = "0", unit = "毫秒",
              description = "阶段预估执行时间(毫秒)，0=未知")
    private long estimatedDurationMs;

    /** 是否自动推进到下一阶段(exitHumanActivityId确认后自动进入下一阶段)。默认true */
    @BpmField(label = "自动推进", type = "checkbox", section = "阶段控制", order = 15,
              defaultValue = "true",
              description = "exitHumanActivityId确认后是否自动推进到下一阶段")
    private boolean autoAdvance = true;

    /** 阶段描述 */
    @BpmField(label = "阶段描述", type = "textarea", section = "基本信息", order = 5,
              placeholder = "描述此阶段的作用...")
    private String description;

    public PhaseDefinition() {}

    // ===== Getters & Setters =====

    public String getPhaseId() { return phaseId; }
    public void setPhaseId(String phaseId) { this.phaseId = phaseId; }

    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }

    public int getOrder() { return order; }
    public void setOrder(int order) { this.order = order; }

    public String getClassification() { return classification; }
    public void setClassification(String classification) { this.classification = classification; }

    public String getEntryCondition() { return entryCondition; }
    public void setEntryCondition(String entryCondition) { this.entryCondition = entryCondition; }

    public String getStartActivityId() { return startActivityId; }
    public void setStartActivityId(String startActivityId) { this.startActivityId = startActivityId; }

    public String getExitHumanActivityId() { return exitHumanActivityId; }
    public void setExitHumanActivityId(String exitHumanActivityId) { this.exitHumanActivityId = exitHumanActivityId; }

    public List<String> getProducedOutputs() { return producedOutputs; }
    public void setProducedOutputs(List<String> producedOutputs) { this.producedOutputs = producedOutputs != null ? producedOutputs : new ArrayList<>(); }

    public String getIcon() { return icon; }
    public void setIcon(String icon) { this.icon = icon; }

    public String getPhaseColor() { return phaseColor; }
    public void setPhaseColor(String phaseColor) { this.phaseColor = phaseColor; }

    public long getEstimatedDurationMs() { return estimatedDurationMs; }
    public void setEstimatedDurationMs(long estimatedDurationMs) { this.estimatedDurationMs = estimatedDurationMs; }

    public boolean isAutoAdvance() { return autoAdvance; }
    public void setAutoAdvance(boolean autoAdvance) { this.autoAdvance = autoAdvance; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    @Override
    public String toString() {
        return "PhaseDefinition{" +
                "phaseId='" + phaseId + '\'' +
                ", displayName='" + displayName + '\'' +
                ", order=" + order +
                ", classification='" + classification + '\'' +
                ", phaseColor='" + phaseColor + '\'' +
                ", startActivityId='" + startActivityId + '\'' +
                ", exitHumanActivityId='" + exitHumanActivityId + '\'' +
                '}';
    }
}
