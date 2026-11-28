package net.ooder.scene.flow.internal;

import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.remote.WorkflowBridge;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ★ O2(2026-11-06) 收口护栏用例：**真拒绝**，不是"上线即认为会拒绝"。
 *
 * <p>构造：远端仍有未完成 HUMAN 活动（{@code listUnfinishedActivityDefIds} 非空）时调用收口，
 * 断言三件事：</p>
 * <ol>
 *   <li>返回 false（调用方能感知失败，不会继续判终态）；</li>
 *   <li>打 ERROR（日志含"拒绝收口"与实例 id）；</li>
 *   <li>**不调用** {@code completeProcessInst}（远端不会被置 COMPLETED）。</li>
 * </ol>
 *
 * <p>另附降级用例：桥接层不提供未完成查询（返回 null）时按历史行为放行，避免把老链路卡死。</p>
 */
class RemotePersistenceDelegatorO2GuardTest {

    /** 采集日志（logback ListAppender），验证 ERROR 真的打出来了 */
    private ListAppender<ILoggingEvent> appender;
    private Logger logger;

    @BeforeEach
    void attach() {
        logger = (Logger) LoggerFactory.getLogger(RemotePersistenceDelegator.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(appender);
    }

    /** 直接注入私有字段（不为了测试改生产可见性） */
    private static void set(Object target, String field, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(field);
        f.setAccessible(true);
        f.set(target, value);
    }

    @SuppressWarnings("unchecked")
    private static RemotePersistenceDelegator delegator(WorkflowBridge bridge, String localId, String remoteId) throws Exception {
        RemotePersistenceDelegator d = new RemotePersistenceDelegator();
        set(d, "workflowBridge", bridge);
        Field f = RemotePersistenceDelegator.class.getDeclaredField("localToRemoteInstId");
        f.setAccessible(true);
        Map<String, String> map = (Map<String, String>) f.get(d);
        map.put(localId, remoteId);
        return d;
    }

    private static ProcessInstance instance(String localId) {
        ProcessInstance p = new ProcessInstance();
        p.setInstanceId(localId);
        p.setDefinitionId("doc-leave-approval");
        return p;
    }

    @Test
    @DisplayName("O2 护栏：存在未完成 HUMAN 活动时收口被拒绝(返回false + ERROR + 不调远端complete)")
    void refuseWhenHumanActivityUnfinished() throws Exception {
        WorkflowBridge bridge = mock(WorkflowBridge.class);
        when(bridge.listUnfinishedActivityDefIds(anyString()))
                .thenReturn(Collections.singletonList("doc-leave-approval__approve"));
        when(bridge.completeProcessInst(anyString())).thenReturn(true);
        String localId = "local-o2-guard-1";
        RemotePersistenceDelegator d = delegator(bridge, localId, localId);

        boolean ok = d.delegateCompleteToRemoteChecked(instance(localId));

        assertFalse(ok, "存在未完成 HUMAN 活动时必须返回 false（拒绝收口）");
        verify(bridge, never()).completeProcessInst(anyString());

        boolean hasError = false;
        for (ILoggingEvent e : appender.list) {
            if ("ERROR".equals(String.valueOf(e.getLevel())) && e.getFormattedMessage().contains("拒绝收口")
                    && e.getFormattedMessage().contains(localId)) {
                hasError = true;
            }
        }
        assertTrue(hasError, "拒绝收口必须打 ERROR（含实例 id），实际日志=" + appender.list);
    }

    @Test
    @DisplayName("O2 护栏降级：桥接层不提供未完成查询(null)时按历史行为放行")
    void degradeWhenBridgeCannotReport() throws Exception {
        WorkflowBridge bridge = mock(WorkflowBridge.class);
        when(bridge.listUnfinishedActivityDefIds(anyString())).thenReturn(null);
        when(bridge.completeProcessInst(anyString())).thenReturn(true);
        String localId = "local-o2-guard-2";
        RemotePersistenceDelegator d = delegator(bridge, localId, localId);

        boolean ok = d.delegateCompleteToRemoteChecked(instance(localId));

        // 放行后走远端 complete + 终态核验；本桩 getProcessInstState 默认 null ⇒ 返回 true
        assertTrue(ok, "不可判定时应降级放行（不改变历史行为）");
        verify(bridge, times(1)).completeProcessInst(anyString());
    }
}
