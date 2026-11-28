package net.ooder.bpm.metadata.definition;

import net.ooder.bpm.metadata.annotation.BpmField;
import net.ooder.bpm.metadata.annotation.BpmPanel;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 守卫配置 — LLM调用的三级防护体系。
 *
 * <p>防止LLM循环爆炸、Token成本失控、无限重试等问题。</p>
 *
 * <h3>三级守卫：</h3>
 * <ul>
 *   <li>流程级(ProcessLevel) — LLM调度轮次上限、Token累计上限、BACKWARD限制</li>
 *   <li>活动级(ActivityLevel) — LLM循环守卫、单次Token上限、活动Token预算</li>
 *   <li>FC-Loop级(已有) — totalLlmCalls<=10、retry独立3轮、HTTP熔断</li>
 * </ul>
 */
public class GuardConfig {

    // ===== 流程级守卫 =====

    private ProcessGuard processLevel = new ProcessGuard();

    // ===== 活动级守卫 =====

    private ActivityGuard activityLevel = new ActivityGuard();

    // ===== 流程级守卫配置 =====

    @BpmPanel(id = "proc-guard-process", name = "流程级守卫", icon = "🛡", targetEntity = "process", order = 1)
    public static class ProcessGuard {
        /** LLM调度轮次上限（流程实例累计）
         *  ★ T6-4(2026-09-15): 100 → 300（工具装载协议会多用 1~2 轮，放宽避免误伤） */
        @BpmField(label = "LLM轮次上限", type = "number", defaultValue = "300", section = "流程级守卫", order = 1,
                  path = "guardConfig.processLevel.maxLlmRounds",
                  description = "LLM调度轮次上限（流程实例累计）")
        private int maxLlmRounds = 300;

        /** LLM轮次警告阈值（触发用户提示）
         *  ★ T6-4: 80 → 240 */
        @BpmField(label = "轮次警告阈值", type = "number", defaultValue = "240", section = "流程级守卫", order = 2,
                  path = "guardConfig.processLevel.llmRoundWarnAt")
        private int llmRoundWarnAt = 240;

        /** 流程累计Token上限
         *  ★ T6-4: 500000 → 5000000（放宽，功能优先，后期收敛） */
        @BpmField(label = "Token上限", type = "number", defaultValue = "5000000", section = "流程级守卫", order = 3,
                  path = "guardConfig.processLevel.maxTotalTokens")
        private int maxTotalTokens = 5000000;

        /** Token警告阈值
         *  ★ T6-4: 400000 → 4000000 */
        @BpmField(label = "Token警告阈值", type = "number", defaultValue = "4000000", section = "流程级守卫", order = 4,
                  path = "guardConfig.processLevel.tokenWarnAt")
        private int tokenWarnAt = 4000000;

        /** BACKWARD全局限制（已有_global_backward_count，迁移到配置） */
        @BpmField(label = "BACKWARD限制", type = "number", defaultValue = "3", section = "流程级守卫", order = 5,
                  path = "guardConfig.processLevel.maxBackwardCount",
                  description = "BACKWARD全局限制，超过触发例外介入")
        private int maxBackwardCount = 3;

        /** 是否需要显式进入深度设计模式才装载详细实例数据 */
        @BpmField(label = "需深度设计模式", type = "checkbox", defaultValue = "false", section = "流程级守卫", order = 6,
                  path = "guardConfig.processLevel.deepDesignRequired")
        private boolean deepDesignRequired = false;

        public ProcessGuard() {}

        // Getters & Setters
        public int getMaxLlmRounds() { return maxLlmRounds; }
        public void setMaxLlmRounds(int maxLlmRounds) { this.maxLlmRounds = maxLlmRounds; }
        public int getLlmRoundWarnAt() { return llmRoundWarnAt; }
        public void setLlmRoundWarnAt(int llmRoundWarnAt) { this.llmRoundWarnAt = llmRoundWarnAt; }
        public int getMaxTotalTokens() { return maxTotalTokens; }
        public void setMaxTotalTokens(int maxTotalTokens) { this.maxTotalTokens = maxTotalTokens; }
        public int getTokenWarnAt() { return tokenWarnAt; }
        public void setTokenWarnAt(int tokenWarnAt) { this.tokenWarnAt = tokenWarnAt; }
        public int getMaxBackwardCount() { return maxBackwardCount; }
        public void setMaxBackwardCount(int maxBackwardCount) { this.maxBackwardCount = maxBackwardCount; }
        public boolean isDeepDesignRequired() { return deepDesignRequired; }
        public void setDeepDesignRequired(boolean deepDesignRequired) { this.deepDesignRequired = deepDesignRequired; }
    }

    // ===== 活动级守卫配置 =====

    @BpmPanel(id = "proc-guard-activity", name = "活动级守卫", icon = "🛡", targetEntity = "activity", order = 5)
    public static class ActivityGuard {
        /** 活动级LLM循环守卫（同一活动内LLM调用次数上限） */
        @BpmField(label = "LLM循环守卫", type = "number", defaultValue = "3", section = "活动级守卫", order = 1,
                  path = "guardConfig.activityLevel.maxLlmLoopCount",
                  description = "同一活动内LLM调用次数上限")
        private int maxLlmLoopCount = 3;

        /** FC-Loop最大轮次（已有fcLoopMaxRounds，迁移到统一守卫） */
        @BpmField(label = "FC-Loop最大轮次", type = "number", defaultValue = "5", section = "活动级守卫", order = 2,
                  path = "guardConfig.activityLevel.fcLoopMaxRounds")
        private int fcLoopMaxRounds = 5;

        /** 最大重试次数（已有maxRetry，迁移到统一守卫） */
        @BpmField(label = "最大重试次数", type = "number", defaultValue = "0", section = "活动级守卫", order = 3,
                  path = "guardConfig.activityLevel.maxRetry")
        private int maxRetry = 0;

        /** 单次LLM调用Token上限
         *  ★ T6-4(2026-09-15): 32000 → 1000000（放宽，功能优先，后期收敛）。
         *  原 32000 由 BaseChatScene 无条件注入 ChatContext，会覆盖 FC-Loop 侧的预算缺省值，
         *  是"设计模式下 prompt 装不下工具索引/上下文"的直接成因。 */
        @BpmField(label = "单次Token上限", type = "number", defaultValue = "1000000", section = "活动级守卫", order = 4,
                  path = "guardConfig.activityLevel.maxTokensPerCall")
        private int maxTokensPerCall = 1000000;

        /** 活动Token预算
         *  ★ T6-4(2026-09-15): 64000 → 1000000（否则单次上限被活动预算提前截断） */
        @BpmField(label = "活动Token预算", type = "number", defaultValue = "1000000", section = "活动级守卫", order = 5,
                  path = "guardConfig.activityLevel.tokenBudgetPerActivity")
        private int tokenBudgetPerActivity = 1000000;

        public ActivityGuard() {}

        // Getters & Setters
        public int getMaxLlmLoopCount() { return maxLlmLoopCount; }
        public void setMaxLlmLoopCount(int maxLlmLoopCount) { this.maxLlmLoopCount = maxLlmLoopCount; }
        public int getFcLoopMaxRounds() { return fcLoopMaxRounds; }
        public void setFcLoopMaxRounds(int fcLoopMaxRounds) { this.fcLoopMaxRounds = fcLoopMaxRounds; }
        public int getMaxRetry() { return maxRetry; }
        public void setMaxRetry(int maxRetry) { this.maxRetry = maxRetry; }
        public int getMaxTokensPerCall() { return maxTokensPerCall; }
        public void setMaxTokensPerCall(int maxTokensPerCall) { this.maxTokensPerCall = maxTokensPerCall; }
        public int getTokenBudgetPerActivity() { return tokenBudgetPerActivity; }
        public void setTokenBudgetPerActivity(int tokenBudgetPerActivity) { this.tokenBudgetPerActivity = tokenBudgetPerActivity; }
    }

    // ===== 从Map构建 =====

    public static GuardConfig fromMap(Map<String, Object> map) {
        if (map == null) return new GuardConfig();
        GuardConfig config = new GuardConfig();

        // ★ T6-4(2026-09-15): 各缺省值同步放宽（与字段默认值保持一致；显式配置始终优先）
        Map<String, Object> procMap = getMap(map, "processLevel");
        if (procMap != null) {
            ProcessGuard pg = config.processLevel;
            pg.setMaxLlmRounds(getInt(procMap, "maxLlmRounds", 300));
            pg.setLlmRoundWarnAt(getInt(procMap, "llmRoundWarnAt", 240));
            pg.setMaxTotalTokens(getInt(procMap, "maxTotalTokens", 5000000));
            pg.setTokenWarnAt(getInt(procMap, "tokenWarnAt", 4000000));
            pg.setMaxBackwardCount(getInt(procMap, "maxBackwardCount", 3));
            pg.setDeepDesignRequired(getBool(procMap, "deepDesignRequired", false));
        }

        Map<String, Object> actMap = getMap(map, "activityLevel");
        if (actMap != null) {
            ActivityGuard ag = config.activityLevel;
            ag.setMaxLlmLoopCount(getInt(actMap, "maxLlmLoopCount", 3));
            ag.setFcLoopMaxRounds(getInt(actMap, "fcLoopMaxRounds", 10));
            ag.setMaxRetry(getInt(actMap, "maxRetry", 0));
            ag.setMaxTokensPerCall(getInt(actMap, "maxTokensPerCall", 1000000));
            ag.setTokenBudgetPerActivity(getInt(actMap, "tokenBudgetPerActivity", 1000000));
        }

        return config;
    }

    /** 转为Map（用于序列化到definition.json） */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();

        Map<String, Object> procMap = new LinkedHashMap<>();
        procMap.put("maxLlmRounds", processLevel.getMaxLlmRounds());
        procMap.put("llmRoundWarnAt", processLevel.getLlmRoundWarnAt());
        procMap.put("maxTotalTokens", processLevel.getMaxTotalTokens());
        procMap.put("tokenWarnAt", processLevel.getTokenWarnAt());
        procMap.put("maxBackwardCount", processLevel.getMaxBackwardCount());
        procMap.put("deepDesignRequired", processLevel.isDeepDesignRequired());
        map.put("processLevel", procMap);

        Map<String, Object> actMap = new LinkedHashMap<>();
        actMap.put("maxLlmLoopCount", activityLevel.getMaxLlmLoopCount());
        actMap.put("fcLoopMaxRounds", activityLevel.getFcLoopMaxRounds());
        actMap.put("maxRetry", activityLevel.getMaxRetry());
        actMap.put("maxTokensPerCall", activityLevel.getMaxTokensPerCall());
        actMap.put("tokenBudgetPerActivity", activityLevel.getTokenBudgetPerActivity());
        map.put("activityLevel", actMap);

        return map;
    }

    // ===== Getters =====

    public ProcessGuard getProcessLevel() { return processLevel; }
    public void setProcessLevel(ProcessGuard processLevel) { this.processLevel = processLevel != null ? processLevel : new ProcessGuard(); }
    public ActivityGuard getActivityLevel() { return activityLevel; }
    public void setActivityLevel(ActivityGuard activityLevel) { this.activityLevel = activityLevel != null ? activityLevel : new ActivityGuard(); }

    /** 获取有效的BACKWARD全局限制（兼容旧_global_backward_count硬编码3） */
    public int getEffectiveMaxBackwardCount() {
        return processLevel.getMaxBackwardCount();
    }

    /** 获取有效的FC-Loop最大轮次 */
    public int getEffectiveFcLoopMaxRounds() {
        return activityLevel.getFcLoopMaxRounds();
    }

    // ===== 工具方法 =====

    private static Integer getInt(Map<String, Object> m, String k, int def) {
        Object v = m.get(k); return v instanceof Number ? ((Number)v).intValue() : def;
    }
    private static boolean getBool(Map<String, Object> m, String k, boolean def) {
        Object v = m.get(k); return v instanceof Boolean ? (Boolean)v : def;
    }
    @SuppressWarnings("unchecked")
    private static Map<String, Object> getMap(Map<String, Object> m, String k) {
        Object v = m.get(k); return v instanceof Map ? (Map<String, Object>) v : null;
    }
}
