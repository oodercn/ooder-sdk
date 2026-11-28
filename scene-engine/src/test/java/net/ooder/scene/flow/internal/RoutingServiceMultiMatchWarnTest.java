package net.ooder.scene.flow.internal;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.Transition;
import net.ooder.scene.flow.instance.ProcessInstance;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ E 批（2026-11-06）：多出边同时命中必须 WARN 列出**全部**命中 transition。
 *
 * <p>选择语义不变（沿用 priority 取首个），但日志里必须看得见 from/transition/to/命中字段/命中值。</p>
 */
class RoutingServiceMultiMatchWarnTest {

    /** 目标方法为私有（不改变生产可见性），测试用反射调用。 */
    private static void serviceWarn(RoutingService service, ProcessInstance instance,
                                    ActivityDefinition activity, List<Transition> edges) throws Exception {
        java.lang.reflect.Method m = RoutingService.class.getDeclaredMethod(
                "warnIfMultipleRouteMatches", ProcessInstance.class, ActivityDefinition.class, List.class);
        m.setAccessible(true);
        m.invoke(service, instance, activity, edges);
    }

    @Test
    @DisplayName("两条出边同时命中 → WARN 列出两条 transition 及命中字段/值")
    void warnsEveryMatchedTransition() throws Exception {
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        Logger logger = (Logger) LoggerFactory.getLogger(RoutingService.class);
        logger.addAppender(appender);

        try {
            RoutingService service = new RoutingService();
            Field field = RoutingService.class.getDeclaredField("conditionEvaluator");
            field.setAccessible(true);
            field.set(service, new ConditionEvaluator());

            ProcessInstance instance = new ProcessInstance();
            instance.setInstanceId("pi-multi-match");
            Map<String, Object> ctx = new HashMap<>();
            ctx.put("approvalResult", "APPROVED");
            instance.setContext(ctx);

            ActivityDefinition activity = new ActivityDefinition();
            activity.setActivityId("approve");

            Transition first = Transition.builder()
                    .transitionId("t_low").sourceId("approve").targetId("archive")
                    .condition("APPROVED").priority(1).build();
            Transition second = Transition.builder()
                    .transitionId("t_high").sourceId("approve").targetId("apply")
                    .condition("approved").priority(2).build();

            serviceWarn(service, instance, activity, List.of(first, second));

            String log = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .collect(Collectors.joining("\n"));

            assertTrue(log.contains("多出边条件命中"), log);
            assertTrue(log.contains("t_low"), log);
            assertTrue(log.contains("t_high"), log);
            assertTrue(log.contains("field=approvalResult"), log);
            assertTrue(log.contains("value=APPROVED"), log);
            assertTrue(log.contains("hits=2"), log);
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    @DisplayName("只有一条命中 → 不产生多边命中 WARN")
    void singleMatchDoesNotWarn() throws Exception {
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        Logger logger = (Logger) LoggerFactory.getLogger(RoutingService.class);
        logger.addAppender(appender);

        try {
            RoutingService service = new RoutingService();
            Field field = RoutingService.class.getDeclaredField("conditionEvaluator");
            field.setAccessible(true);
            field.set(service, new ConditionEvaluator());

            ProcessInstance instance = new ProcessInstance();
            instance.setInstanceId("pi-single-match");
            Map<String, Object> ctx = new HashMap<>();
            ctx.put("approvalResult", "REJECTED");
            instance.setContext(ctx);

            ActivityDefinition activity = new ActivityDefinition();
            activity.setActivityId("approve");

            Transition approved = Transition.builder()
                    .transitionId("t_a").sourceId("approve").targetId("archive")
                    .condition("APPROVED").priority(1).build();
            Transition rejected = Transition.builder()
                    .transitionId("t_r").sourceId("approve").targetId("apply")
                    .condition("REJECTED").priority(2).build();

            serviceWarn(service, instance, activity, List.of(approved, rejected));

            String log = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .collect(Collectors.joining("\n"));
            assertTrue(log.isEmpty(), log);
        } finally {
            logger.detachAppender(appender);
        }
    }
}
