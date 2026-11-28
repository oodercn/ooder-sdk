package net.ooder.a2a.coordinator;

/**
 * 协调Agent配置 — 多Agent协调+审批
 *
 * <p>★ 2026-09-11 A2A 跨层重构：本类自 scene-engine 迁入 L2 协议层（ooder-a2a），
 * 并**去父类化**（原 {@code extends AgentConfig} 是 scene 侧类型，协议层不可依赖）。
 * 协议层只需本类自身的协调参数，故改为独立 POJO。</p>
 *
 * <p>对应前端activityType: LLM_AGENT</p>
 * <p>核心职责：多Agent协调，并发控制，冲突解决，升级处理</p>
 */
public class CoordinatorAgentConfig {

    private String coordinationStrategy; // SEQUENTIAL/PARALLEL/CONSENSUS/VOTING
    private int maxConcurrentTasks = 5;
    private boolean escalationEnabled = true;
    private long escalationTimeoutMs = 60000;
    private String escalationTargetId;
    private double votingThreshold = 0.5; // VOTING策略时的通过阈值

    public String getCoordinationStrategy() { return coordinationStrategy; }
    public void setCoordinationStrategy(String coordinationStrategy) { this.coordinationStrategy = coordinationStrategy; }

    public int getMaxConcurrentTasks() { return maxConcurrentTasks; }
    public void setMaxConcurrentTasks(int maxConcurrentTasks) { this.maxConcurrentTasks = maxConcurrentTasks; }

    public boolean isEscalationEnabled() { return escalationEnabled; }
    public void setEscalationEnabled(boolean escalationEnabled) { this.escalationEnabled = escalationEnabled; }

    public long getEscalationTimeoutMs() { return escalationTimeoutMs; }
    public void setEscalationTimeoutMs(long escalationTimeoutMs) { this.escalationTimeoutMs = escalationTimeoutMs; }

    public String getEscalationTargetId() { return escalationTargetId; }
    public void setEscalationTargetId(String escalationTargetId) { this.escalationTargetId = escalationTargetId; }

    public double getVotingThreshold() { return votingThreshold; }
    public void setVotingThreshold(double votingThreshold) { this.votingThreshold = votingThreshold; }
}
