package net.ooder.sdk.orchestration;

import net.ooder.bpm.enums.ActivityStatus;
import net.ooder.sdk.story.UserStory;
import net.ooder.sdk.story.StoryStep;
import net.ooder.sdk.story.StoryContext;
import net.ooder.sdk.will.WillExpression;
import net.ooder.sdk.orchestration.CapabilityRouter.RouteResult;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

public class StoryOrchestratorImpl implements StoryOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(StoryOrchestratorImpl.class);

    private final Map<String, OrchestrationStatus> statuses = new ConcurrentHashMap<>();
    private final Map<String, StoryContext> contexts = new ConcurrentHashMap<>();
    private final Map<String, UserStory> stories = new ConcurrentHashMap<>();
    private final List<OrchestrationListener> listeners = new CopyOnWriteArrayList<>();

    private CapabilityRouter<Object, Object> capabilityRouter;
    private ContextProvider contextProvider;
    private final ExecutorService executor = Executors.newCachedThreadPool();

    /** 用于并行步骤执行的专用线程池 */
    private final ExecutorService parallelStepExecutor = Executors.newFixedThreadPool(
        Runtime.getRuntime().availableProcessors(),
        r -> {
            Thread t = new Thread(r, "story-parallel-step-" + System.currentTimeMillis());
            t.setDaemon(true);
            return t;
        });

    public StoryOrchestratorImpl() {
    }

    @Override
    public <T> CompletableFuture<OrchestrationResult<T>> orchestrate(UserStory story) {
        if (story == null) {
            return CompletableFuture.completedFuture(
                OrchestrationResult.<T>failure("unknown", "Story cannot be null"));
        }

        String storyId = story.getStoryId();
        stories.put(storyId, story);

        OrchestrationStatus status = new OrchestrationStatus();
        status.setStoryId(storyId);
        status.setStatus("RUNNING");
        status.setProgress(0.0);
        status.setCompletedSteps(0);
        status.setTotalSteps(story.getSteps().size());
        statuses.put(storyId, status);

        StoryContext context = contextProvider != null
            ? contextProvider.provideContext(story)
            : StoryContext.create(storyId);
        contexts.put(storyId, context);

        story.setStatus(UserStory.StoryStatus.IN_PROGRESS);
        notifyStoryStarted(story);

        return CompletableFuture.<OrchestrationResult<T>>supplyAsync(() -> {
            long startTime = System.currentTimeMillis();
            OrchestrationResult<T> result = new OrchestrationResult<>();
            result.setStoryId(storyId);
            List<StepExecutionRecord<?>> records = new ArrayList<>();

            try {
                // 基于依赖关系的 DAG 并行执行
                List<StoryStep> steps = story.getSteps();
                Map<String, StepExecutionRecord<?>> completedRecords = new ConcurrentHashMap<>();
                Set<String> completedStepIds = ConcurrentHashMap.newKeySet();
                Set<String> failedStepIds = ConcurrentHashMap.newKeySet();

                // 按拓扑层级执行：每层内无依赖的步骤并行执行
                while (completedStepIds.size() + failedStepIds.size() < steps.size()) {
                    // 找出当前可执行的步骤（依赖已全部完成）
                    List<StoryStep> readySteps = steps.stream()
                        .filter(step -> !completedStepIds.contains(step.getStepId())
                                     && !failedStepIds.contains(step.getStepId()))
                        .filter(step -> {
                            List<String> deps = step.getDependencies();
                            if (deps == null || deps.isEmpty()) return true;
                            // 所有依赖都已完成（不含失败的）
                            return completedStepIds.containsAll(deps)
                                || !Collections.disjoint(deps, failedStepIds); // 依赖有失败则跳过
                        })
                        .filter(step -> {
                            List<String> deps = step.getDependencies();
                            if (deps == null || deps.isEmpty()) return true;
                            // 如果任何依赖失败，标记此步骤失败
                            if (!Collections.disjoint(deps, failedStepIds)) return false;
                            return completedStepIds.containsAll(deps);
                        })
                        .collect(Collectors.toList());

                    if (readySteps.isEmpty()) {
                        // 没有可执行的步骤，将剩余步骤标记为 FAILED（依赖失败导致）
                        log.warn("[StoryOrchestrator] No ready steps found, marking remaining as failed");
                        steps.stream()
                            .filter(s -> !completedStepIds.contains(s.getStepId())
                                      && !failedStepIds.contains(s.getStepId()))
                            .forEach(s -> {
                                failedStepIds.add(s.getStepId());
                                s.setStatus(StoryStep.StepStatus.FAILED);
                                s.setResult(StoryStep.StepResult.failure("Dependency step failed"));
                                StepExecutionRecord<?> failRecord = StepExecutionRecord.failure(
                                    s.getStepId(), "Dependency step failed, skipped");
                                records.add(failRecord);
                                notifyStepCompleted(storyId, s, failRecord);
                                log.warn("[StoryOrchestrator] Step {} marked as FAILED due to dependency failure", s.getStepId());
                            });
                        break;
                    }

                    // 判断是否可以并行执行（多于1个就绪步骤 或 步骤类型为 PARALLEL）
                    boolean shouldParallel = readySteps.size() > 1
                        || readySteps.stream().anyMatch(s -> s.getType() == StoryStep.StepType.PARALLEL);

                    if (shouldParallel && readySteps.size() > 1) {
                        // 并行执行就绪步骤
                        log.info("[StoryOrchestrator] Executing {} steps in parallel", readySteps.size());
                        List<CompletableFuture<StepExecutionRecord<?>>> stepFutures = new ArrayList<>();
                        for (StoryStep step : readySteps) {
                            final StoryStep finalStep = step;
                            stepFutures.add(CompletableFuture.<StepExecutionRecord<?>>supplyAsync(() -> {
                                // 并行步骤中不设置 currentStep，避免竞态条件
                                context.setCurrentStepId(finalStep.getStepId());
                                finalStep.setStatus(StoryStep.StepStatus.RUNNING);
                                notifyStepStarted(storyId, finalStep);
                                return executeStep(storyId, finalStep, context, completedRecords);
                            }, parallelStepExecutor));
                        }

                        // 等待所有并行步骤完成
                        try {
                            CompletableFuture.allOf(stepFutures.toArray(new CompletableFuture[0]))
                                .get(120, TimeUnit.SECONDS);
                        } catch (TimeoutException te) {
                            log.warn("[StoryOrchestrator] Parallel steps timeout, cancelling");
                            stepFutures.forEach(f -> f.cancel(true));
                        }

                        // 收集结果
                        for (int i = 0; i < stepFutures.size(); i++) {
                            StoryStep step = readySteps.get(i);
                            StepExecutionRecord<?> record;
                            try {
                                record = stepFutures.get(i).isDone() && !stepFutures.get(i).isCancelled()
                                    ? stepFutures.get(i).get() : null;
                            } catch (Exception e) {
                                record = StepExecutionRecord.failure(step.getStepId(), e.getMessage());
                            }

                            if (record == null) {
                                record = StepExecutionRecord.failure(step.getStepId(), "timeout or cancelled");
                            }

                            records.add(record);
                            completedRecords.put(step.getStepId(), record);

                            step.setResult(record.isSuccess()
                                ? StoryStep.StepResult.success(record.getResult())
                                : StoryStep.StepResult.failure(record.getMessage()));
                            step.setStatus(record.isSuccess()
                                ? StoryStep.StepStatus.COMPLETED
                                : StoryStep.StepStatus.FAILED);

                            if (record.isSuccess()) {
                                completedStepIds.add(step.getStepId());
                            } else {
                                failedStepIds.add(step.getStepId());
                            }

                            notifyStepCompleted(storyId, step, record);
                            status.setCompletedSteps(status.getCompletedSteps() + 1);
                            status.setProgress((double) status.getCompletedSteps() / status.getTotalSteps());

                            if (!record.isSuccess() && isCriticalStep(step)) {
                                throw new RuntimeException("Critical step failed: " + step.getName());
                            }
                        }
                    } else {
                        // 串行执行单个步骤
                        for (StoryStep step : readySteps) {
                            status.setCurrentStep(step.getStepId());
                            context.setCurrentStepId(step.getStepId());
                            step.setStatus(StoryStep.StepStatus.RUNNING);
                            notifyStepStarted(storyId, step);

                            StepExecutionRecord<?> record = executeStep(storyId, step, context, completedRecords);
                            records.add(record);
                            completedRecords.put(step.getStepId(), record);

                            step.setResult(record.isSuccess()
                                ? StoryStep.StepResult.success(record.getResult())
                                : StoryStep.StepResult.failure(record.getMessage()));
                            step.setStatus(record.isSuccess()
                                ? StoryStep.StepStatus.COMPLETED
                                : StoryStep.StepStatus.FAILED);

                            if (record.isSuccess()) {
                                completedStepIds.add(step.getStepId());
                            } else {
                                failedStepIds.add(step.getStepId());
                            }

                            notifyStepCompleted(storyId, step, record);
                            status.setCompletedSteps(status.getCompletedSteps() + 1);
                            status.setProgress((double) status.getCompletedSteps() / status.getTotalSteps());

                            if (!record.isSuccess() && isCriticalStep(step)) {
                                throw new RuntimeException("Critical step failed: " + step.getName());
                            }
                        }
                    }
                }

                status.setStatus("COMPLETED");
                status.setProgress(1.0);
                story.setStatus(UserStory.StoryStatus.COMPLETED);

                result.setSuccess(true);
                result.setMessage("Story completed successfully");
                result.setTotalExecutionTime(System.currentTimeMillis() - startTime);
                result.setStepRecords(records);

                notifyStoryCompleted(storyId, result);

            } catch (Exception e) {
                log.error("Story orchestration failed: {}", storyId, e);

                status.setStatus("FAILED");
                story.setStatus(UserStory.StoryStatus.FAILED);

                result.setSuccess(false);
                result.setMessage("Story failed: " + e.getMessage());
                result.setTotalExecutionTime(System.currentTimeMillis() - startTime);
                result.setStepRecords(records);

                notifyStoryFailed(storyId, e);
            }

            return result;
        }, executor);
    }

    @Override
    public <T> CompletableFuture<OrchestrationResult<T>> orchestrate(WillExpression will) {
        // Will 到 Story 的转换由外部 llm-sdk 的 WillTransformer 实现
        // 这里仅提供 Story 编排功能
        throw new UnsupportedOperationException("Will to Story transformation should be done by external llm-sdk WillTransformer");
    }

    private boolean canExecuteStep(StoryStep step, List<StepExecutionRecord<?>> records) {
        List<String> dependencies = step.getDependencies();
        if (dependencies == null || dependencies.isEmpty()) {
            return true;
        }

        Set<String> completedSteps = new HashSet<>();
        for (StepExecutionRecord<?> record : records) {
            if (record.isSuccess()) {
                completedSteps.add(record.getStepId());
            }
        }

        return completedSteps.containsAll(dependencies);
    }

    @SuppressWarnings("unchecked")
    private <R> StepExecutionRecord<R> executeStep(String storyId, StoryStep step, StoryContext context,
                                                    Map<String, StepExecutionRecord<?>> completedRecords) {
        StepExecutionRecord<R> record = new StepExecutionRecord<>();
        record.setStepId(step.getStepId());
        record.setCapabilityId(step.getCapabilityId());
        record.setTimestamp(System.currentTimeMillis());

        long startTime = System.currentTimeMillis();

        try {
            if (capabilityRouter != null && step.getCapabilityId() != null) {
                Map<String, Object> params = new HashMap<>(step.getParams());
                params.put("_context", context);

                // 注入上游步骤的结果作为 _previousResult，修复数据流断裂
                List<String> deps = step.getDependencies();
                if (deps != null && !deps.isEmpty()) {
                    Object lastDepResult = null;
                    for (String depId : deps) {
                        StepExecutionRecord<?> depRecord = completedRecords.get(depId);
                        if (depRecord != null && depRecord.isSuccess() && depRecord.getResult() != null) {
                            lastDepResult = depRecord.getResult();
                        }
                    }
                    if (lastDepResult != null) {
                        params.put("_previousResult", lastDepResult);
                    }
                }

                RouteResult routeResult = capabilityRouter.route(step.getCapabilityId(), params).join();

                record.setSuccess(routeResult.isSuccess());
                record.setResult((R) routeResult.getData());
                record.setMessage(routeResult.getMessage());

                context.addExecutionRecord(toExecutionRecord(record));
            } else {
                record.setSuccess(true);
                record.setResult(null);
                record.setMessage("No capability router configured");
            }
        } catch (Exception e) {
            record.setSuccess(false);
            record.setMessage("Execution failed: " + e.getMessage());
        }

        record.setExecutionTime(System.currentTimeMillis() - startTime);
        return record;
    }

    private StoryContext.ExecutionRecord toExecutionRecord(StepExecutionRecord<?> record) {
        StoryContext.ExecutionRecord er = new StoryContext.ExecutionRecord();
        er.setStepId(record.getStepId());
        er.setCapabilityId(record.getCapabilityId());
        er.setSuccess(record.isSuccess());
        er.setResult(record.getResult());
        er.setExecutionTime(record.getExecutionTime());
        er.setTimestamp(record.getTimestamp());
        return er;
    }

    private boolean isCriticalStep(StoryStep step) {
        return step.getType() == StoryStep.StepType.ACTION;
    }

    @Override
    public <T> CompletableFuture<OrchestrationResult<T>> resume(String storyId) {
        UserStory story = stories.get(storyId);
        if (story == null) {
            return CompletableFuture.completedFuture(
                OrchestrationResult.<T>failure(storyId, "Story not found"));
        }

        OrchestrationStatus status = statuses.get(storyId);
        if (status != null) {
            status.setStatus("RUNNING");
        }

        return this.<T>orchestrate(story);
    }

    @Override
    public void pause(String storyId) {
        OrchestrationStatus status = statuses.get(storyId);
        // ★ Phase2B: 使用ActivityStatus枚举替代字符串比较
        if (status != null && ActivityStatus.RUNNING.matches(status.getStatus())) {
            status.setStatus("PAUSED");
            notifyStoryPaused(storyId);
        }
    }

    @Override
    public void cancel(String storyId) {
        OrchestrationStatus status = statuses.get(storyId);
        if (status != null) {
            status.setStatus("CANCELLED");
            UserStory story = stories.get(storyId);
            if (story != null) {
                story.setStatus(UserStory.StoryStatus.CANCELLED);
            }
            notifyStoryCancelled(storyId);
        }
    }

    @Override
    public Optional<OrchestrationStatus> getStatus(String storyId) {
        return Optional.ofNullable(statuses.get(storyId));
    }

    @Override
    public List<OrchestrationStatus> getActiveOrchestrations() {
        return statuses.values().stream()
            .filter(s -> ActivityStatus.RUNNING.matches(s.getStatus()) || ActivityStatus.PAUSED.matches(s.getStatus()))
            .collect(java.util.stream.Collectors.toList());
    }

    @Override
    public void addOrchestrationListener(OrchestrationListener listener) {
        if (listener != null) listeners.add(listener);
    }

    @Override
    public void removeOrchestrationListener(OrchestrationListener listener) {
        listeners.remove(listener);
    }

    @Override
    public void setCapabilityRouter(CapabilityRouter router) {
        this.capabilityRouter = router;
    }

    @Override
    public void setContextProvider(ContextProvider provider) {
        this.contextProvider = provider;
    }

    /**
     * 关闭线程池，释放资源
     */
    public void shutdown() {
        parallelStepExecutor.shutdownNow();
        executor.shutdownNow();
    }

    private void notifyStoryStarted(UserStory story) {
        for (OrchestrationListener listener : listeners) {
            try { listener.onStoryStarted(story); } catch (Exception ignored) {}
        }
    }

    private void notifyStepStarted(String storyId, StoryStep step) {
        for (OrchestrationListener listener : listeners) {
            try { listener.onStepStarted(storyId, step); } catch (Exception ignored) {}
        }
    }

    private void notifyStepCompleted(String storyId, StoryStep step, StepExecutionRecord record) {
        for (OrchestrationListener listener : listeners) {
            try { listener.onStepCompleted(storyId, step, record); } catch (Exception ignored) {}
        }
    }

    private void notifyStoryCompleted(String storyId, OrchestrationResult result) {
        for (OrchestrationListener listener : listeners) {
            try { listener.onStoryCompleted(storyId, result); } catch (Exception ignored) {}
        }
    }

    private void notifyStoryFailed(String storyId, Throwable error) {
        for (OrchestrationListener listener : listeners) {
            try { listener.onStoryFailed(storyId, error); } catch (Exception ignored) {}
        }
    }

    private void notifyStoryPaused(String storyId) {
        for (OrchestrationListener listener : listeners) {
            try { listener.onStoryPaused(storyId); } catch (Exception ignored) {}
        }
    }

    private void notifyStoryCancelled(String storyId) {
        for (OrchestrationListener listener : listeners) {
            try { listener.onStoryCancelled(storyId); } catch (Exception ignored) {}
        }
    }
}
