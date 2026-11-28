package net.ooder.scene.flow.execution;

import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 技能执行上下文 — 封装技能执行时的完整运行时环境。
 * 替代原有的 (ActivityDefinition, Map<String,Object>) 双参数签名。
 *
 * <h3>设计约束：</h3>
 * <ul>
 *   <li>本类是 ActivityInstance/ProcessInstance 上下文的<strong>只读子集</strong>，
 *       不持有独立状态，避免与实例上下文产生数据不一致</li>
 *   <li>跨技能数据共享<strong>必须</strong>通过 ActivityInstance.outputContext 或
 *       ProcessInstance 全局上下文完成，SkillExecutionContext 不提供直传机制</li>
 *   <li>上下文持久化和初始化由流程引擎(ContextLayerManager)统一管理，
 *       技能不应直接操作持久层</li>
 *   <li>子流程/流程跳转场景：子流程通过 contextInherit 继承父流程上下文，
 *       技能通过 activityInstance 访问继承来的上下文数据</li>
 *   <li>反向查询方法（findActivitiesByExtension等）<strong>仅限定义信息读取</strong>，
 *       禁止用于跨节点实例化或执行调度（应通过Transition路由或nextRoute/routeBack接口）</li>
 * </ul>
 *
 * <h3>上下文区分：</h3>
 * <ul>
 *   <li>rawContext — 技能执行时的输入上下文（含PipelineContext字段），<strong>不是</strong>LLM上下文</li>
 *   <li>LLM上下文由 LlmAgentDelegate 独立管理，通过 ActivityInstance.llmDelegate 注入</li>
 *   <li>避免将技能执行上下文直接注入LLM上下文，防止LLM上下文膨胀</li>
 * </ul>
 */
public class SkillExecutionContext {

    /** 当前活动定义（只读引用） */
    private final ActivityDefinition activityDefinition;

    /** 当前流程定义（只读引用） */
    private final ProcessDefinition processDefinition;

    /** 当前活动实例（可通过其outputContext与后续技能共享数据） */
    private final ActivityInstance activityInstance;

    /** 当前流程实例（可通过其全局上下文与同流程其他活动共享数据） */
    private final ProcessInstance processInstance;

    /** 技能执行的输入上下文 — 含PipelineContext/PipelineResult字段，非LLM上下文 */
    private final Map<String, Object> rawContext;

    /** ★ W1-5（2026-09-07，spec 第十节）：节点级技能参数 — 来自 ActivityExtensionConfig.skillParams，未配置时空Map */
    private final Map<String, Object> skillParams;

    public SkillExecutionContext(ActivityDefinition actDef, ProcessDefinition procDef,
                                  ActivityInstance actInst, ProcessInstance procInst,
                                  Map<String, Object> rawContext) {
        this(actDef, procDef, actInst, procInst, rawContext, Collections.emptyMap());
    }

    public SkillExecutionContext(ActivityDefinition actDef, ProcessDefinition procDef,
                                  ActivityInstance actInst, ProcessInstance procInst,
                                  Map<String, Object> rawContext, Map<String, Object> skillParams) {
        this.activityDefinition = actDef;
        this.processDefinition = procDef;
        this.activityInstance = actInst;
        this.processInstance = procInst;
        this.rawContext = rawContext;
        this.skillParams = skillParams != null ? skillParams : Collections.emptyMap();
    }

    // ===== 便捷方法 =====

    /** 当前活动的skillId — 技能无需硬编码自己的ID */
    public String getCurrentSkillId() { return activityDefinition.getSkillId(); }

    /** 当前活动的activityId — 技能无需硬编码自己的activityId */
    public String getCurrentActivityId() { return activityDefinition.getActivityId(); }

    /**
     * 按扩展属性查找活动<strong>定义</strong> — 仅限定义信息读取，禁止用于跨节点执行调度。
     * 跨节点调度应通过 Transition 路由或 nextRoute/routeBack 接口完成。
     */
    public List<ActivityDefinition> findActivitiesByExtension(String key, Object value) {
        return processDefinition.findActivitiesByExtension(key, value);
    }

    /**
     * 按标签查找活动<strong>定义</strong> — 仅限定义信息读取。
     * 流程中一般不允许直接跨节点调度（应通过添加路由线完成），
     * 此方法仅供查询定义元数据（如获取displayName/description供UI展示）。
     */
    public List<ActivityDefinition> findActivitiesByTag(String tag) {
        return processDefinition.findActivitiesByTag(tag);
    }

    /** 按skillId查找活动定义 */
    public Optional<ActivityDefinition> findActivityBySkillId(String skillId) {
        return processDefinition.findActivityBySkillId(skillId);
    }

    // ===== Getters =====

    public ActivityDefinition getActivityDefinition() { return activityDefinition; }
    public ProcessDefinition getProcessDefinition() { return processDefinition; }
    public ActivityInstance getActivityInstance() { return activityInstance; }
    public ProcessInstance getProcessInstance() { return processInstance; }

    /** 技能执行的输入上下文（含PipelineContext/PipelineResult字段），非LLM上下文 */
    public Map<String, Object> getRawContext() { return rawContext; }

    /** ★ W1-5：节点级技能参数（config.skillParams），技能按需读取，未配置时返回空Map */
    public Map<String, Object> getSkillParams() { return skillParams; }

    @Override
    public String toString() {
        return "SkillExecutionContext{activityId='" + activityDefinition.getActivityId()
            + "', skillId='" + activityDefinition.getSkillId()
            + "', processDefId='" + processDefinition.getDefinitionId() + "'}";
    }
}