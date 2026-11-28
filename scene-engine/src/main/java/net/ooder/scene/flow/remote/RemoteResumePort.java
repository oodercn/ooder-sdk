package net.ooder.scene.flow.remote;

/**
 * 远端任务完成后的"恢复流程"端口 —— P1-ASYNC 的注入seam。
 *
 * <p><b>为什么要抽这层接口</b>：异步分支最关键、也最难在无完整引擎环境时验证的行为是
 * "**恰好恢复一次**"（重复 resume 会导致流程重复推进；漏 resume 会让活动永久 PAUSED）。
 * 把恢复动作抽成端口后，该行为可被独立验证（注入记录型 stub 断言调用次数），
 * 而不是只能靠"跑一条真实流程"来间接判断。</p>
 *
 * <p>默认实现 {@code ResumeServiceRemoteResumePort} 委托场景引擎既有的
 * {@code ResumeService.resumeActivity} —— 那是 LLM_AGENT / HUMAN 恢复的既有主路径，不新增机制。</p>
 */
public interface RemoteResumePort {

    /**
     * 恢复一个因远端任务而暂停的流程实例。
     *
     * @param processInstanceId 流程实例 ID
     * @param resumeInput       恢复输入（含 {@code _remoteAgentTaskId} / {@code _remoteAgentResult} 等）
     * @return true = 恢复被受理
     */
    boolean resume(String processInstanceId, java.util.Map<String, Object> resumeInput);
}
