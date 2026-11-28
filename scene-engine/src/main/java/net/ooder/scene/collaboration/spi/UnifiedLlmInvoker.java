package net.ooder.scene.collaboration.spi;

import net.ooder.scene.collaboration.UnifiedCollaborationService.AssigneeInfo;
import net.ooder.sdk.llm.service.UnifiedLlmService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * LlmInvoker 真实实现 — 基于 agent-sdk 的 UnifiedLlmService
 *
 * <p>替换 NoOpLlmInvoker 空桩，通过 agent-sdk 的 UnifiedLlmService 调用 LLM。</p>
 *
 * <h3>实现策略（严格使用 agent-sdk LLM 接口）：</h3>
 * <ul>
 *   <li>invoke — CompletableFuture.supplyAsync 包装 unifiedLlmService.chat(prompt) 异步调用</li>
 *   <li>checkStatus — 从 Future 状态推导（RUNNING / COMPLETED / FAILED / CANCELLED）</li>
 *   <li>cancelTask — future.cancel(true) 中断 LLM 调用</li>
 *   <li>getResult — future.get(0, MS) 立即查询，不阻塞</li>
 * </ul>
 *
 * <p>使用 @Primary 覆盖 NoOpLlmInvoker 空桩。</p>
 *
 * <p>当 UnifiedLlmService 不可用时（agent-sdk 未启用 LLM），降级返回错误状态，
 * 保证主流程不中断。</p>
 *
 * @author SE Team
 * @version 1.1.0
 * @since 多机多人协同方案 v1.1（不留技术债版本）
 */
@Component
@Primary
public class UnifiedLlmInvoker implements LlmInvoker {

    private static final Logger log = LoggerFactory.getLogger(UnifiedLlmInvoker.class);

    /** LLM 任务 Future 映射：llmTaskId → CompletableFuture */
    private final Map<String, CompletableFuture<UnifiedLlmService.LlmResponse>> taskFutures = new ConcurrentHashMap<>();

    /** LLM 任务结果映射：llmTaskId → LlmResponse */
    private final Map<String, UnifiedLlmService.LlmResponse> taskResults = new ConcurrentHashMap<>();

    /** LLM 任务错误映射：llmTaskId → 错误信息 */
    private final Map<String, String> taskErrors = new ConcurrentHashMap<>();

    /** LLM 任务模型映射：llmTaskId → 模型ID（用于日志） */
    private final Map<String, String> taskModels = new ConcurrentHashMap<>();

    /** agent-sdk 的统一 LLM 服务 */
    private final UnifiedLlmService unifiedLlmService;

    @Autowired
    public UnifiedLlmInvoker(@org.springframework.beans.factory.annotation.Autowired(required = false)
                              UnifiedLlmService unifiedLlmService) {
        this.unifiedLlmService = unifiedLlmService;
        log.info("[UnifiedLlmInvoker] Initialized with UnifiedLlmService={} (available={})",
            unifiedLlmService != null ? unifiedLlmService.getClass().getSimpleName() : "null",
            unifiedLlmService != null);
    }

    @Override
    public String invoke(AssigneeInfo llm, String prompt, Map<String, Object> context) {
        if (llm == null) {
            throw new IllegalArgumentException("llm assignee cannot be null");
        }

        String llmTaskId = "LLM-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String modelId = llm.getPerformerId();

        // 检查 UnifiedLlmService 是否可用
        if (unifiedLlmService == null) {
            log.warn("[UnifiedLlmInvoker] UnifiedLlmService not available, marking task as FAILED: llmTaskId={}, model={}",
                llmTaskId, modelId);
            taskErrors.put(llmTaskId, "UnifiedLlmService not available");
            // 创建一个已完成的异常 Future 来表示失败
            CompletableFuture<UnifiedLlmService.LlmResponse> failed = new CompletableFuture<>();
            failed.completeExceptionally(new RuntimeException("UnifiedLlmService not available"));
            taskFutures.put(llmTaskId, failed);
            taskModels.put(llmTaskId, modelId);
            return llmTaskId;
        }

        // 构造系统提示（如果 context 中有 systemPrompt）
        String systemPrompt = null;
        if (context != null) {
            Object sp = context.get("systemPrompt");
            if (sp instanceof String) {
                systemPrompt = (String) sp;
            }
        }

        final String finalSystemPrompt = systemPrompt;
        taskModels.put(llmTaskId, modelId);

        // 异步调用 LLM
        CompletableFuture<UnifiedLlmService.LlmResponse> future = CompletableFuture.supplyAsync(() -> {
            try {
                log.info("[UnifiedLlmInvoker] Calling LLM: llmTaskId={}, model={}, promptLen={}",
                    llmTaskId, modelId, prompt != null ? prompt.length() : 0);

                // 优先设置模型（如果支持）
                try {
                    if (modelId != null && !modelId.isEmpty()) {
                        // 模型ID 可能是 "provider/model" 格式
                        if (modelId.contains("/")) {
                            String[] parts = modelId.split("/", 2);
                            unifiedLlmService.setActiveProvider(parts[0]);
                            unifiedLlmService.setActiveModel(parts[0], parts[1]);
                        }
                    }
                } catch (Exception e) {
                    log.debug("[UnifiedLlmInvoker] Model setting skipped: {}", e.getMessage());
                }

                // 调用 UnifiedLlmService
                UnifiedLlmService.LlmResponse response;
                if (finalSystemPrompt != null && !finalSystemPrompt.isEmpty()) {
                    response = unifiedLlmService.chat(finalSystemPrompt, prompt);
                } else {
                    response = unifiedLlmService.chat(prompt);
                }

                if (response != null) {
                    log.info("[UnifiedLlmInvoker] LLM call completed: llmTaskId={}, tokens={}",
                        llmTaskId, extractTotalTokens(response));
                } else {
                    log.warn("[UnifiedLlmInvoker] LLM call returned null: llmTaskId={}", llmTaskId);
                }
                return response;

            } catch (Exception e) {
                log.error("[UnifiedLlmInvoker] LLM call failed: llmTaskId={}, model={}",
                    llmTaskId, modelId, e);
                throw new RuntimeException("LLM call failed: " + e.getMessage(), e);
            }
        });

        // 添加完成回调
        future.whenComplete((response, ex) -> {
            if (ex != null) {
                taskErrors.put(llmTaskId, ex.getCause() != null ? ex.getCause().getMessage() : ex.getMessage());
                log.warn("[UnifiedLlmInvoker] LLM task failed: llmTaskId={}, error={}",
                    llmTaskId, taskErrors.get(llmTaskId));
            } else if (response != null) {
                taskResults.put(llmTaskId, response);
                log.info("[UnifiedLlmInvoker] LLM task completed: llmTaskId={}", llmTaskId);
            }
        });

        taskFutures.put(llmTaskId, future);
        return llmTaskId;
    }

    @Override
    public String checkStatus(String llmTaskId) {
        if (llmTaskId == null) return "UNKNOWN";

        CompletableFuture<UnifiedLlmService.LlmResponse> future = taskFutures.get(llmTaskId);
        if (future == null) {
            return "UNKNOWN";
        }

        if (future.isCancelled()) {
            return "CANCELLED";
        }
        if (future.isCompletedExceptionally()) {
            return "FAILED";
        }
        if (future.isDone()) {
            return "COMPLETED";
        }
        return "RUNNING";
    }

    @Override
    public boolean cancelTask(String llmTaskId) {
        if (llmTaskId == null) return false;
        CompletableFuture<UnifiedLlmService.LlmResponse> future = taskFutures.get(llmTaskId);
        if (future == null) {
            log.warn("[UnifiedLlmInvoker] cancelTask: unknown llmTaskId={}", llmTaskId);
            return false;
        }

        boolean cancelled = future.cancel(true);
        log.info("[UnifiedLlmInvoker] Cancelled LLM task: llmTaskId={}, success={}", llmTaskId, cancelled);
        return cancelled;
    }

    @Override
    public Map<String, Object> getResult(String llmTaskId) {
        if (llmTaskId == null) return Collections.emptyMap();

        // 优先从已完成结果中读取
        UnifiedLlmService.LlmResponse response = taskResults.get(llmTaskId);
        if (response != null) {
            Map<String, Object> result = new HashMap<>();
            result.put("content", response.getContent());
            result.put("finishReason", response.getFinishReason());
            result.put("totalTokens", extractTotalTokens(response));
            result.put("promptTokens", extractPromptTokens(response));
            result.put("completionTokens", extractCompletionTokens(response));
            result.put("model", taskModels.get(llmTaskId));
            result.put("status", "COMPLETED");
            return result;
        }

        // 检查错误
        String error = taskErrors.get(llmTaskId);
        if (error != null) {
            Map<String, Object> result = new HashMap<>();
            result.put("error", error);
            result.put("status", "FAILED");
            return result;
        }

        // 检查 Future 状态
        CompletableFuture<UnifiedLlmService.LlmResponse> future = taskFutures.get(llmTaskId);
        if (future == null) {
            return Collections.singletonMap("status", "UNKNOWN");
        }
        if (future.isCancelled()) {
            return Collections.singletonMap("status", "CANCELLED");
        }
        if (!future.isDone()) {
            // 尝试非阻塞获取（立即返回）
            try {
                UnifiedLlmService.LlmResponse resp = future.get(0, TimeUnit.MILLISECONDS);
                taskResults.put(llmTaskId, resp);
                Map<String, Object> result = new HashMap<>();
                result.put("content", resp.getContent());
                result.put("status", "COMPLETED");
                return result;
            } catch (TimeoutException te) {
                return Collections.singletonMap("status", "RUNNING");
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return Collections.singletonMap("status", "INTERRUPTED");
            } catch (ExecutionException ee) {
                taskErrors.put(llmTaskId, ee.getCause() != null ? ee.getCause().getMessage() : ee.getMessage());
                Map<String, Object> result = new HashMap<>();
                result.put("error", taskErrors.get(llmTaskId));
                result.put("status", "FAILED");
                return result;
            }
        }

        return Collections.singletonMap("status", "COMPLETED");
    }

    /** 从 LlmResponse 安全提取 totalTokens — 严格使用 agent-sdk TokenUsage API */
    private Integer extractTotalTokens(UnifiedLlmService.LlmResponse response) {
        if (response == null || response.getTokenUsage() == null) return null;
        return response.getTokenUsage().getTotalTokens();
    }

    /** 从 LlmResponse 安全提取 promptTokens */
    private Integer extractPromptTokens(UnifiedLlmService.LlmResponse response) {
        if (response == null || response.getTokenUsage() == null) return null;
        return response.getTokenUsage().getPromptTokens();
    }

    /** 从 LlmResponse 安全提取 completionTokens */
    private Integer extractCompletionTokens(UnifiedLlmService.LlmResponse response) {
        if (response == null || response.getTokenUsage() == null) return null;
        return response.getTokenUsage().getCompletionTokens();
    }
}
