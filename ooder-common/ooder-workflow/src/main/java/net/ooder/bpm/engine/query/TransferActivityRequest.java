package net.ooder.bpm.engine.query;

import java.io.Serializable;
import java.util.List;

/**
 * 委托/转办请求封装 — C2 对齐(2026-09-06)。
 *
 * <p>经 ESB/HTTP 网关在客户端({@code CtBPMCacheManager})与引擎侧
 * ({@code ProcessInstServiceImpl})之间透传；引擎侧
 * {@code WorkflowClientService.transferActivity} 按 performers 重建办理人
 * （IOTRightEngine.changePerformer：删 RT_ACTIVITY_PERSON 全行按 performers 重建）。</p>
 */
public class TransferActivityRequest implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 目标活动实例ID（须为 HUMAN 活动行主键）
     */
    private String activityInstId;

    /**
     * 委托/转办后的办理人集合
     */
    private List<String> performers;

    /**
     * 真实操作者（网关侧从 ctx RightCtx.USERID 提取透传）
     */
    private String userId;

    public String getActivityInstId() {
        return activityInstId;
    }

    public void setActivityInstId(String activityInstId) {
        this.activityInstId = activityInstId;
    }

    public List<String> getPerformers() {
        return performers;
    }

    public void setPerformers(List<String> performers) {
        this.performers = performers;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }
}
