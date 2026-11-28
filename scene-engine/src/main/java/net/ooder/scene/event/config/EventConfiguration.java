package net.ooder.scene.event.config;

import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskDecorator;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

@Configuration(proxyBeanMethods = false)
@EnableAsync
@EnableScheduling
public class EventConfiguration {

    @Bean(name = "sceneEventExecutor")
    public Executor sceneEventExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(10);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("scene-event-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        // ★ MDC 上下文复制（2026-09-26）：@Async 监听器（LoginEvent/SkillEvent/... 全部走本池）
        //   在**独立线程**执行，若无此 decorator，发布线程（HTTP 请求线程）MDC 里的 traceId
        //   在监听线程中丢失 → 审计落不了 traceId（跨系统串联断链）。
        //   标准做法：提交任务时**捕获**提交线程 MDC，执行时**恢复**，结束后还原。
        executor.setTaskDecorator(mdcPropagatingDecorator());
        executor.initialize();
        return executor;
    }

    /**
     * MDC 传播 decorator：捕获提交线程上下文 → 执行线程恢复 → 执行完还原原值（线程复用防串号）。
     */
    static TaskDecorator mdcPropagatingDecorator() {
        return runnable -> {
            Map<String, String> captured = MDC.getCopyOfContextMap();
            return () -> {
                Map<String, String> previous = MDC.getCopyOfContextMap();
                if (captured != null) {
                    MDC.setContextMap(captured);
                }
                try {
                    runnable.run();
                } finally {
                    if (previous != null) {
                        MDC.setContextMap(previous);
                    } else {
                        MDC.clear();
                    }
                }
            };
        };
    }
}
