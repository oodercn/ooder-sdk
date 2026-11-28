package net.ooder.scene.collaboration.spi;

import net.ooder.scene.collaboration.UnifiedCollaborationService.AssigneeInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * LlmInvoker 空桩实现 — 保证主流程可跑通，不实际调用 LLM
 *
 * <p>当未接入实际的 LLM 调用模块时，使用本空桩实现。所有方法返回模拟数据，
 * 记录 WARN 日志。</p>
 *
 * <h3>替换为真实实现：</h3>
 * <ol>
 *   <li>在 aiserver 模块中实现 LlmInvoker 接口</li>
 *   <li>真实实现应调用 SkillFlowEngine 或 LLM 调度服务</li>
 *   <li>用 @Primary 覆盖本空桩</li>
 * </ol>
 *
 * @author SE Team
 * @version 1.0.0
 */
@Component
public class NoOpLlmInvoker implements LlmInvoker {

    private static final Logger log = LoggerFactory.getLogger(NoOpLlmInvoker.class);

    private final AtomicLong idCounter = new AtomicLong(0);
    private final Map<String, String> taskStatus = new ConcurrentHashMap<>();

    @Override
    public String invoke(AssigneeInfo llm, String prompt, Map<String, Object> context) {
        String llmTaskId = "STUB_LLM_" + idCounter.incrementAndGet();
        taskStatus.put(llmTaskId, "GENERATING");
        log.warn("[NoOpLlmInvoker] STUB invoke: model={}, promptLen={}, llmTaskId={} (no actual LLM call)",
            llm.getPerformerId(), prompt != null ? prompt.length() : 0, llmTaskId);
        return llmTaskId;
    }

    @Override
    public String checkStatus(String llmTaskId) {
        String status = taskStatus.getOrDefault(llmTaskId, "UNKNOWN");
        log.warn("[NoOpLlmInvoker] STUB checkStatus: llmTaskId={}, status={}", llmTaskId, status);
        return status;
    }

    @Override
    public boolean cancelTask(String llmTaskId) {
        taskStatus.put(llmTaskId, "CANCELLED");
        log.warn("[NoOpLlmInvoker] STUB cancelTask: llmTaskId={}", llmTaskId);
        return true;
    }

    @Override
    public Map<String, Object> getResult(String llmTaskId) {
        log.warn("[NoOpLlmInvoker] STUB getResult: llmTaskId={}", llmTaskId);
        return Collections.singletonMap("output", "[STUB] LLM result not available");
    }
}
