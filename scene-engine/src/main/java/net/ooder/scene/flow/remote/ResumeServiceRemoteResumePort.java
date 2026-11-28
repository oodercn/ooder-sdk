package net.ooder.scene.flow.remote;

import net.ooder.scene.flow.internal.ResumeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * {@link RemoteResumePort} 的默认实现 —— 委托 {@code ResumeService.resumeActivity}。
 *
 * <p>{@code ResumeService} 以 {@code ObjectProvider} 方式可选注入：未装配时返回 false 并 WARN，
 * 让调用方能显式感知"恢复未被受理"，而不是静默丢失。</p>
 */
@Component
public class ResumeServiceRemoteResumePort implements RemoteResumePort {

    private static final Logger log = LoggerFactory.getLogger(ResumeServiceRemoteResumePort.class);

    @Autowired(required = false)
    private ResumeService resumeService;

    @Override
    public boolean resume(String processInstanceId, Map<String, Object> resumeInput) {
        if (resumeService == null) {
            log.warn("[RemoteResume] ResumeService 未装配，恢复未被受理: instanceId={}", processInstanceId);
            return false;
        }
        try {
            boolean ok = resumeService.resumeActivity(processInstanceId,
                    resumeInput != null ? resumeInput : new java.util.HashMap<String, Object>());
            log.info("[RemoteResume] resumeActivity 受理: instanceId={}, ok={}", processInstanceId, ok);
            return ok;
        } catch (Exception e) {
            log.warn("[RemoteResume] resumeActivity 异常: instanceId={}, err={}", processInstanceId, e.getMessage(), e);
            return false;
        }
    }
}
