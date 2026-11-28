package net.ooder.scene.flow.definition;

import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.scene.flow.persistence.ContextLayer;

import java.util.*;

/**
 * 管道-流程对齐映射 — NLP Pipeline步骤与SkillFlow流程节点的双向映射。
 *
 * <p>核心设计：</p>
 * <ul>
 *   <li>每个NlpPipelineStep映射为一个ActivityDefinition</li>
 *   <li>每个DecisionGateway映射为XOR_SPLIT Transition + LLM判断分支活动</li>
 *   <li>管道的执行顺序映射为流程的Transition链</li>
 *   <li>压缩/切换/归档操作映射为专属流程节点</li>
 * </ul>
 *
 * <h3>LLM判断分支节点设计：</h3>
 * <p>在流程分裂点（XOR_SPLIT），需要LLM判断走哪个分支。
 * 此类定义了如何在Transition的condition中嵌入LLM判断，
 * 以及在上下文需要时添加压缩/切换/归档节点。</p>
 */
public class PipelineProcessAlignment {

    /** 管道步骤ID → 流程活动ID 映射 */
    private final Map<String, String> stepToActivity = new LinkedHashMap<>();

    /** 流程活动ID → 管道步骤ID 映射 */
    private final Map<String, String> activityToStep = new LinkedHashMap<>();

    /** 需要LLM判断的分支点列表 */
    private final List<LlmBranchPoint> llmBranchPoints = new ArrayList<>();

    /** 需要压缩的节点列表 */
    private final List<CompressionPoint> compressionPoints = new ArrayList<>();

    /** 对齐产生的流程定义 */
    private ProcessDefinition alignedProcessDef;

    // ===== 对齐方法 =====

    /**
     * 将NLP Pipeline步骤列表对齐为流程定义
     *
     * @param pipelineSteps 管道步骤列表（按order排序）
     * @param pipelineId 管道ID
     * @return 对齐后的ProcessDefinition
     */
    public ProcessDefinition alignToProcess(List<PipelineStepInfo> pipelineSteps, String pipelineId) {
        // 创建默认泳道
        SwimLaneDefinition defaultLane = new SwimLaneDefinition();
        defaultLane.setLaneId("default");
        defaultLane.setDisplayName("Default Lane");

        List<ActivityDefinition> activities = new ArrayList<>();
        List<Transition> transitions = new ArrayList<>();
        int order = 0;
        String prevActivityId = null;

        for (PipelineStepInfo step : pipelineSteps) {
            String activityId = step.stepName + "_" + step.order;

            // 创建活动定义
            ActivityDefinition activity = ActivityDefinition.builder()
                    .activityId(activityId)
                    .displayName(step.stepName)
                    .type(mapStepType(step.stepType))
                    .swimLaneId(step.swimLaneId != null ? step.swimLaneId : "default")
                    .order(order)
                    .skillId(step.skillId)
                    .config(step.config != null ? step.config : new HashMap<>())
                    .build();

            activities.add(activity);
            defaultLane.getActivities().add(activity);

            // 记录映射
            stepToActivity.put(step.stepName, activityId);
            activityToStep.put(activityId, step.stepName);

            // 创建顺序Transition
            if (prevActivityId != null) {
                Transition t = new Transition();
                t.setTransitionId("t-" + prevActivityId + "-" + activityId);
                t.setSourceId(prevActivityId);
                t.setTargetId(activityId);
                t.setPriority(order);
                transitions.add(t);
            }

            // 如果步骤有分支条件，添加LLM判断分支点
            if (step.hasBranchConditions) {
                LlmBranchPoint branchPoint = new LlmBranchPoint();
                branchPoint.sourceActivityId = activityId;
                branchPoint.branchNames = step.branchNames;
                branchPoint.llmPrompt = step.branchLlmPrompt;
                branchPoint.contextReadLayers = step.contextReadLayers != null
                        ? step.contextReadLayers
                        : Arrays.asList(ContextLayer.SYSTEM, ContextLayer.PROCESS, ContextLayer.KNOWLEDGE, ContextLayer.WORKING);
                llmBranchPoints.add(branchPoint);
            }

            // 如果步骤需要压缩，添加压缩点
            if (step.needsCompression) {
                CompressionPoint compPoint = new CompressionPoint();
                compPoint.activityId = activityId;
                compPoint.compressFrom = step.compressFrom != null ? step.compressFrom : ContextLayer.WORKING;
                compPoint.compressTo = step.compressTo != null ? step.compressTo : ContextLayer.HISTORY;
                compPoint.thresholdChars = step.compressionThreshold > 0 ? step.compressionThreshold : 8000;
                compressionPoints.add(compPoint);
            }

            prevActivityId = activityId;
            order++;
        }

        // 添加结束节点
        String endActivityId = pipelineId + "_end";
        ActivityDefinition endActivity = ActivityDefinition.builder()
                .activityId(endActivityId)
                .displayName("END")
                .type(ActivityType.END)
                .order(order)
                .build();
        activities.add(endActivity);
        defaultLane.getActivities().add(endActivity);

        if (prevActivityId != null) {
            Transition endT = new Transition();
            endT.setTransitionId("t-" + prevActivityId + "-" + endActivityId);
            endT.setSourceId(prevActivityId);
            endT.setTargetId(endActivityId);
            endT.setPriority(order);
            transitions.add(endT);
        }

        // 构建流程定义
        ProcessDefinition.Builder defBuilder = ProcessDefinition.builder()
                .definitionId(pipelineId + "-process")
                .name(pipelineId + " Process");
        defBuilder.addSwimLane(defaultLane);
        for (Transition t : transitions) {
            defBuilder.addTransition(t);
        }

        this.alignedProcessDef = defBuilder.build();
        return this.alignedProcessDef;
    }

    /**
     * 获取管道步骤对应的流程活动ID
     */
    public String getActivityId(String stepName) {
        return stepToActivity.get(stepName);
    }

    /**
     * 获取流程活动对应的管道步骤名
     */
    public String getStepName(String activityId) {
        return activityToStep.get(activityId);
    }

    // ===== 类型映射 =====

    private ActivityType mapStepType(String stepType) {
        if (stepType == null) return ActivityType.TASK;
        switch (stepType) {
            case "ACTION": return ActivityType.TASK;
            case "DECISION": return ActivityType.TASK;  // ★ GATEWAY已合并到TASK，由splitMode/joinMode承载
            case "LLM_AGENT": return ActivityType.LLM_AGENT;
            case "HUMAN": return ActivityType.HUMAN;
            case "AGENT_EVENT": return ActivityType.AGENT_EVENT;
            case "HUMAN_TASK": return ActivityType.HUMAN;
            case "SUBPROCESS": return ActivityType.SUBPROCESS;
            default: return ActivityType.TASK;
        }
    }

    // ===== 内部模型 =====

    /**
     * LLM判断分支点 — 在流程分裂处需要LLM决定走哪个分支
     */
    public static class LlmBranchPoint {
        /** 发起分支的源活动ID */
        public String sourceActivityId;

        /** 分支名称列表 */
        public String[] branchNames;

        /** LLM判断使用的prompt模板 */
        public String llmPrompt;

        /** LLM判断时读取的上下文层 */
        public List<ContextLayer> contextReadLayers;

        /** LLM判断后写入分支标记的层 */
        public ContextLayer branchWriteLayer = ContextLayer.WORKING;
    }

    /**
     * 压缩点 — 明确哪些节点需要进行上下文压缩
     */
    public static class CompressionPoint {
        /** 需要压缩的活动ID */
        public String activityId;

        /** 压缩源层 */
        public ContextLayer compressFrom;

        /** 压缩目标层 */
        public ContextLayer compressTo;

        /** 压缩阈值（字符数） */
        public int thresholdChars;

        /** 是否在routeTo前自动压缩 */
        public boolean compressBeforeRoute = true;

        /** 是否在分裂前自动压缩 */
        public boolean compressBeforeSplit = true;
    }

    /**
     * 管道步骤信息 — 从NlpPipeline提取的步骤元数据
     */
    public static class PipelineStepInfo {
        public String stepName;
        public int order;
        public String stepType;         // ACTION/DECISION/LLM_AGENT/HUMAN
        public String swimLaneId;
        public String skillId;
        public Map<String, Object> config;

        // 分支相关
        public boolean hasBranchConditions;
        public String[] branchNames;
        public String branchLlmPrompt;  // LLM判断分支的prompt

        // 压缩相关
        public boolean needsCompression;
        public ContextLayer compressFrom;
        public ContextLayer compressTo;
        public int compressionThreshold;

        // 上下文层选择
        public List<ContextLayer> contextReadLayers;
    }

    // ===== Getters =====

    public Map<String, String> getStepToActivity() { return stepToActivity; }
    public Map<String, String> getActivityToStep() { return activityToStep; }
    public List<LlmBranchPoint> getLlmBranchPoints() { return llmBranchPoints; }
    public List<CompressionPoint> getCompressionPoints() { return compressionPoints; }
    public ProcessDefinition getAlignedProcessDef() { return alignedProcessDef; }
}
