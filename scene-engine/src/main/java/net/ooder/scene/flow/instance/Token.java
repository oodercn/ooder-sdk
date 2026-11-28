package net.ooder.scene.flow.instance;

/**
 * 执行令牌 - 跟踪流程执行位置的轻量对象。
 *
 * <p>Token模型参考BPMN的Token语义，用于：</p>
 * <ul>
 *   <li>跟踪当前执行的活动和泳道</li>
 *   <li>支持并行分支（fork产生多个Token）</li>
 *   <li>支持并行汇聚（join等待多个Token到达）</li>
 *   <li>支持循环回退</li>
 * </ul>
 */
public class Token {

    /** 令牌唯一ID */
    private String tokenId;

    /** 所属流程实例ID */
    private String processInstanceId;

    /** 当前所在活动ID */
    private String currentActivityId;

    /** 当前所在泳道ID */
    private String currentSwimLaneId;

    /** 是否在并行汇聚处等待 */
    private boolean isWaiting;

    /** 并行分叉计数（用于并行分支跟踪） */
    private int forkCount;

    /** 并行汇合计数（用于并行汇聚跟踪） */
    private int joinCount;

    /** ★ 是否为事件分支（AGENT_EVENT自活分裂产生的分支 — 与主流程平级的一级图层） */
    private boolean eventBranch = false;

    /** ★ 父分支Token ID（事件分支指向主分支的Token，用于分裂后追踪父子关系） */
    private String parentBranchTokenId;

    /** ★ 事件分支关联的activityInstId（自活触发后形成全新的ActivityInstance，与主流程平级渲染） */
    private String eventActivityInstId;

    public Token() {}

    // ===== Getters & Setters =====

    public String getTokenId() { return tokenId; }
    public void setTokenId(String tokenId) { this.tokenId = tokenId; }

    public String getProcessInstanceId() { return processInstanceId; }
    public void setProcessInstanceId(String processInstanceId) { this.processInstanceId = processInstanceId; }

    public String getCurrentActivityId() { return currentActivityId; }
    public void setCurrentActivityId(String currentActivityId) { this.currentActivityId = currentActivityId; }

    public String getCurrentSwimLaneId() { return currentSwimLaneId; }
    public void setCurrentSwimLaneId(String currentSwimLaneId) { this.currentSwimLaneId = currentSwimLaneId; }

    public boolean isWaiting() { return isWaiting; }
    public void setWaiting(boolean waiting) { isWaiting = waiting; }

    public int getForkCount() { return forkCount; }
    public void setForkCount(int forkCount) { this.forkCount = forkCount; }

    public int getJoinCount() { return joinCount; }
    public void setJoinCount(int joinCount) { this.joinCount = joinCount; }

    public boolean isEventBranch() { return eventBranch; }
    public void setEventBranch(boolean eventBranch) { this.eventBranch = eventBranch; }

    public String getParentBranchTokenId() { return parentBranchTokenId; }
    public void setParentBranchTokenId(String parentBranchTokenId) { this.parentBranchTokenId = parentBranchTokenId; }

    public String getEventActivityInstId() { return eventActivityInstId; }
    public void setEventActivityInstId(String eventActivityInstId) { this.eventActivityInstId = eventActivityInstId; }

    // ===== Builder =====

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final Token instance = new Token();

        public Builder tokenId(String tokenId) { instance.tokenId = tokenId; return this; }
        public Builder processInstanceId(String processInstanceId) { instance.processInstanceId = processInstanceId; return this; }
        public Builder currentActivityId(String currentActivityId) { instance.currentActivityId = currentActivityId; return this; }
        public Builder currentSwimLaneId(String currentSwimLaneId) { instance.currentSwimLaneId = currentSwimLaneId; return this; }
        public Builder isWaiting(boolean isWaiting) { instance.isWaiting = isWaiting; return this; }
        public Builder forkCount(int forkCount) { instance.forkCount = forkCount; return this; }
        public Builder joinCount(int joinCount) { instance.joinCount = joinCount; return this; }
        public Builder eventBranch(boolean eventBranch) { instance.eventBranch = eventBranch; return this; }
        public Builder parentBranchTokenId(String parentBranchTokenId) { instance.parentBranchTokenId = parentBranchTokenId; return this; }
        public Builder eventActivityInstId(String eventActivityInstId) { instance.eventActivityInstId = eventActivityInstId; return this; }

        public Token build() { return instance; }
    }

    @Override
    public String toString() {
        return "Token{" +
                "tokenId='" + tokenId + '\'' +
                ", currentActivityId='" + currentActivityId + '\'' +
                ", currentSwimLaneId='" + currentSwimLaneId + '\'' +
                ", isWaiting=" + isWaiting +
                ", eventBranch=" + eventBranch +
                ", parentBranchTokenId='" + parentBranchTokenId + '\'' +
                '}';
    }
}
