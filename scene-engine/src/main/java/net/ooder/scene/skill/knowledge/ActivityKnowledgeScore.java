package net.ooder.scene.skill.knowledge;

import java.util.HashMap;
import java.util.Map;

/**
 * SkillFlow Activity 知识评分模型
 *
 * <p>将Activity三抽象节点维度全面融入5层知识评分体系：</p>
 * <ul>
 *   <li>activityDefId - 设计时定义评分(defScore)：类型匹配/SG归属/能力覆盖/模板匹配</li>
 *   <li>activityInstId - 运行时实例评分(instScore)：阶段匹配/上下文关联/偏好匹配</li>
 *   <li>activityHistoryId - 审核时历史评分(historyScore)：成功率/降级率/平均耗时/知识复用</li>
 * </ul>
 *
 * <p>最终评分 = layerScore * (defScore * defWeight + instScore * instWeight + historyScore * historyWeight)</p>
 *
 * @author ooder
 * @version 3.2.0
 * @since 3.2.0
 */
public class ActivityKnowledgeScore {

    /** 关联的Activity定义ID */
    private String activityDefId;
    /** 关联的Activity实例ID */
    private String activityInstId;
    /** 关联的Activity历史ID */
    private String activityHistoryId;
    /** 知识层优先级分数(0-1, L1最高) */
    private float layerScore;
    /** 向量相似度分数(0-1) */
    private float similarityScore;

    // ===== defScore 子维度 (设计时定义) =====
    /** 活动类型匹配度(0-1) */
    private float typeMatch;
    /** SG归属匹配度(0-1) */
    private float sgMatch;
    /** 能力覆盖度(0-1) */
    private float capabilityCoverage;
    /** 模板匹配度(0-1) */
    private float templateMatch;
    /** defScore 加权总分 */
    private float defScore;

    // ===== instScore 子维度 (运行时实例) =====
    /** 执行阶段匹配度(0-1) */
    private float stageMatch;
    /** 上下文关联度(0-1) */
    private float contextRelevance;
    /** 用户偏好匹配度(0-1) */
    private float preferenceMatch;
    /** instScore 加权总分 */
    private float instScore;

    // ===== historyScore 子维度 (审核时历史) =====
    /** 历史成功率(0-1) */
    private float successRate;
    /** 历史降级率(0-1) */
    private float fallbackRate;
    /** 平均执行耗时归一化(0-1) */
    private float avgDurationScore;
    /** 知识复用率(0-1) */
    private float knowledgeReuse;
    /** historyScore 加权总分 */
    private float historyScore;

    // ===== 权重配置 =====
    private static final float DEF_WEIGHT = 0.4f;
    private static final float INST_WEIGHT = 0.35f;
    private static final float HISTORY_WEIGHT = 0.25f;

    // ===== defScore子维度权重 =====
    private static final float TYPE_MATCH_WEIGHT = 0.2f;
    private static final float SG_MATCH_WEIGHT = 0.3f;
    private static final float CAP_COVERAGE_WEIGHT = 0.2f;
    private static final float TEMPLATE_MATCH_WEIGHT = 0.3f;

    // ===== instScore子维度权重 =====
    private static final float STAGE_MATCH_WEIGHT = 0.3f;
    private static final float CONTEXT_RELEVANCE_WEIGHT = 0.4f;
    private static final float PREFERENCE_MATCH_WEIGHT = 0.3f;

    // ===== historyScore子维度权重 =====
    private static final float SUCCESS_RATE_WEIGHT = 0.3f;
    private static final float FALLBACK_RATE_WEIGHT = 0.2f;
    private static final float AVG_DURATION_WEIGHT = 0.2f;
    private static final float KNOWLEDGE_REUSE_WEIGHT = 0.3f;

    public ActivityKnowledgeScore() {
    }

    /**
     * 计算defScore加权总分
     * defScore = typeMatch*0.2 + sgMatch*0.3 + capabilityCoverage*0.2 + templateMatch*0.3
     */
    public float calculateDefScore() {
        this.defScore = typeMatch * TYPE_MATCH_WEIGHT
            + sgMatch * SG_MATCH_WEIGHT
            + capabilityCoverage * CAP_COVERAGE_WEIGHT
            + templateMatch * TEMPLATE_MATCH_WEIGHT;
        return this.defScore;
    }

    /**
     * 计算instScore加权总分
     * instScore = stageMatch*0.3 + contextRelevance*0.4 + preferenceMatch*0.3
     */
    public float calculateInstScore() {
        this.instScore = stageMatch * STAGE_MATCH_WEIGHT
            + contextRelevance * CONTEXT_RELEVANCE_WEIGHT
            + preferenceMatch * PREFERENCE_MATCH_WEIGHT;
        return this.instScore;
    }

    /**
     * 计算historyScore加权总分
     * historyScore = successRate*0.3 + (1-fallbackRate)*0.2 + avgDurationScore*0.2 + knowledgeReuse*0.3
     */
    public float calculateHistoryScore() {
        this.historyScore = successRate * SUCCESS_RATE_WEIGHT
            + (1.0f - fallbackRate) * FALLBACK_RATE_WEIGHT
            + avgDurationScore * AVG_DURATION_WEIGHT
            + knowledgeReuse * KNOWLEDGE_REUSE_WEIGHT;
        return this.historyScore;
    }

    /**
     * 计算最终综合评分
     * finalScore = layerScore * (defScore*0.4 + instScore*0.35 + historyScore*0.25)
     *
     * @return 综合评分(0-1)
     */
    public float calculateFinalScore() {
        calculateDefScore();
        calculateInstScore();
        calculateHistoryScore();
        return layerScore * (defScore * DEF_WEIGHT + instScore * INST_WEIGHT + historyScore * HISTORY_WEIGHT);
    }

    /**
     * 构建评分明细(供调试/审计)
     */
    public Map<String, Object> toDetailMap() {
        Map<String, Object> detail = new HashMap<>();
        detail.put("activityDefId", activityDefId);
        detail.put("activityInstId", activityInstId);
        detail.put("activityHistoryId", activityHistoryId);
        detail.put("layerScore", layerScore);
        detail.put("similarityScore", similarityScore);

        Map<String, Object> defDetail = new HashMap<>();
        defDetail.put("typeMatch", typeMatch);
        defDetail.put("sgMatch", sgMatch);
        defDetail.put("capabilityCoverage", capabilityCoverage);
        defDetail.put("templateMatch", templateMatch);
        defDetail.put("defScore", calculateDefScore());
        detail.put("defScoreDetail", defDetail);

        Map<String, Object> instDetail = new HashMap<>();
        instDetail.put("stageMatch", stageMatch);
        instDetail.put("contextRelevance", contextRelevance);
        instDetail.put("preferenceMatch", preferenceMatch);
        instDetail.put("instScore", calculateInstScore());
        detail.put("instScoreDetail", instDetail);

        Map<String, Object> historyDetail = new HashMap<>();
        historyDetail.put("successRate", successRate);
        historyDetail.put("fallbackRate", fallbackRate);
        historyDetail.put("avgDurationScore", avgDurationScore);
        historyDetail.put("knowledgeReuse", knowledgeReuse);
        historyDetail.put("historyScore", calculateHistoryScore());
        detail.put("historyScoreDetail", historyDetail);

        detail.put("finalScore", calculateFinalScore());
        return detail;
    }

    // ===== 静态工厂方法 =====

    /**
     * 仅层优先级+相似度的简单评分(无Activity维度)
     */
    public static ActivityKnowledgeScore simpleScore(float layerScore, float similarityScore) {
        ActivityKnowledgeScore score = new ActivityKnowledgeScore();
        score.setLayerScore(layerScore);
        score.setSimilarityScore(similarityScore);
        // 无Activity维度时，defScore/instScore/historyScore默认为0
        return score;
    }

    /**
     * 基于ActivityDef的评分(设计时)
     */
    public static ActivityKnowledgeScore fromActivityDef(String activityDefId, float typeMatch,
                                                          float sgMatch, float capabilityCoverage,
                                                          float templateMatch) {
        ActivityKnowledgeScore score = new ActivityKnowledgeScore();
        score.setActivityDefId(activityDefId);
        score.setTypeMatch(typeMatch);
        score.setSgMatch(sgMatch);
        score.setCapabilityCoverage(capabilityCoverage);
        score.setTemplateMatch(templateMatch);
        return score;
    }

    /**
     * 基于ActivityInst的评分(运行时)
     */
    public static ActivityKnowledgeScore fromActivityInst(String activityInstId, float stageMatch,
                                                           float contextRelevance, float preferenceMatch) {
        ActivityKnowledgeScore score = new ActivityKnowledgeScore();
        score.setActivityInstId(activityInstId);
        score.setStageMatch(stageMatch);
        score.setContextRelevance(contextRelevance);
        score.setPreferenceMatch(preferenceMatch);
        return score;
    }

    /**
     * 基于ActivityHistory的评分(审核时历史)
     */
    public static ActivityKnowledgeScore fromActivityHistory(String activityHistoryId, float successRate,
                                                              float fallbackRate, float avgDurationScore,
                                                              float knowledgeReuse) {
        ActivityKnowledgeScore score = new ActivityKnowledgeScore();
        score.setActivityHistoryId(activityHistoryId);
        score.setSuccessRate(successRate);
        score.setFallbackRate(fallbackRate);
        score.setAvgDurationScore(avgDurationScore);
        score.setKnowledgeReuse(knowledgeReuse);
        return score;
    }

    // ===== Getter/Setter =====

    public String getActivityDefId() { return activityDefId; }
    public void setActivityDefId(String activityDefId) { this.activityDefId = activityDefId; }

    public String getActivityInstId() { return activityInstId; }
    public void setActivityInstId(String activityInstId) { this.activityInstId = activityInstId; }

    public String getActivityHistoryId() { return activityHistoryId; }
    public void setActivityHistoryId(String activityHistoryId) { this.activityHistoryId = activityHistoryId; }

    public float getLayerScore() { return layerScore; }
    public void setLayerScore(float layerScore) { this.layerScore = layerScore; }

    public float getSimilarityScore() { return similarityScore; }
    public void setSimilarityScore(float similarityScore) { this.similarityScore = similarityScore; }

    public float getTypeMatch() { return typeMatch; }
    public void setTypeMatch(float typeMatch) { this.typeMatch = typeMatch; }

    public float getSgMatch() { return sgMatch; }
    public void setSgMatch(float sgMatch) { this.sgMatch = sgMatch; }

    public float getCapabilityCoverage() { return capabilityCoverage; }
    public void setCapabilityCoverage(float capabilityCoverage) { this.capabilityCoverage = capabilityCoverage; }

    public float getTemplateMatch() { return templateMatch; }
    public void setTemplateMatch(float templateMatch) { this.templateMatch = templateMatch; }

    public float getDefScore() { return defScore; }
    public void setDefScore(float defScore) { this.defScore = defScore; }

    public float getStageMatch() { return stageMatch; }
    public void setStageMatch(float stageMatch) { this.stageMatch = stageMatch; }

    public float getContextRelevance() { return contextRelevance; }
    public void setContextRelevance(float contextRelevance) { this.contextRelevance = contextRelevance; }

    public float getPreferenceMatch() { return preferenceMatch; }
    public void setPreferenceMatch(float preferenceMatch) { this.preferenceMatch = preferenceMatch; }

    public float getInstScore() { return instScore; }
    public void setInstScore(float instScore) { this.instScore = instScore; }

    public float getSuccessRate() { return successRate; }
    public void setSuccessRate(float successRate) { this.successRate = successRate; }

    public float getFallbackRate() { return fallbackRate; }
    public void setFallbackRate(float fallbackRate) { this.fallbackRate = fallbackRate; }

    public float getAvgDurationScore() { return avgDurationScore; }
    public void setAvgDurationScore(float avgDurationScore) { this.avgDurationScore = avgDurationScore; }

    public float getKnowledgeReuse() { return knowledgeReuse; }
    public void setKnowledgeReuse(float knowledgeReuse) { this.knowledgeReuse = knowledgeReuse; }

    public float getHistoryScore() { return historyScore; }
    public void setHistoryScore(float historyScore) { this.historyScore = historyScore; }
}
