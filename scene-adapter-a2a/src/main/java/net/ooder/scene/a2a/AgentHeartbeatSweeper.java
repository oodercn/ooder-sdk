package net.ooder.scene.a2a;

import net.ooder.scene.agent.context.AgentContextManager;
import net.ooder.scene.agent.context.AgentProfile;
import net.ooder.scene.agent.context.AgentStatus;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * ★ P1-G6b(2026-09-19)：执行体名册的**离线收敛与回收**调度。
 *
 * <p><b>补齐的是什么</b>：{@link A2AHeartbeatHandler} 解决了心跳"进得来"，
 * 但名册的 {@code status} 字段在心跳中断后不会自己变 —— 只有
 * {@link AgentProfile#isOnline()} 在**读取时**按时效判定。于是：
 * 直接读 {@code getStatus()} 的消费方（运维/前端名册、A2A Ops）会一直看到"在线"。
 * 本调度周期性地把**心跳已失效**的执行体收敛为 {@code OFFLINE}，
 * 并在失效超过回收期后把它们从名册中移除（回收）。</p>
 *
 * <p><b>参与资格只看"是否上报过心跳"</b>（★ V7 联调修正，2026-09-19）：
 * 最初按 {@code isVirtual} 排除，但实测名册里的远端执行体<b>全部</b>是通过
 * {@code registerVirtualAgent} 注册的（{@code A2aAgentRosterSeeder} / {@code FinanceA2aAgentRegistrar} /
 * {@code A2aOpsController} 三处均如此，{@code registerPhysicalAgent} 全仓零调用）——
 * 按 virtual 排除等于"永不收敛"，与本调度目的相反。故改为只以
 * {@code lastHeartbeatAt > 0} 判定资格：<b>上报过心跳才纳入时效判定</b>。</p>
 *
 * <p><b>从未心跳者不误杀</b>：{@code lastHeartbeatAt <= 0} 表示"注册后尚未上报过心跳"，
 * 缺少时效基准 → 跳过（不做凭空的离线判定）。该执行体一旦上报首次心跳即纳入判定。
 * 这条同时保护了"启动期种子名册"（种子条目从不心跳）不被误清空。</p>
 *
 * <p><b>与 {@code cleanupOfflineAgents} 的关系</b>：后者语义是"立即物理删除"，
 * 由调用方决定时机；本调度是其**定时化 + 先标记后回收**的安全版本（多一道 OFFLINE 收敛），
 * 优先使用本调度，直接调用 {@code cleanupOfflineAgents} 仅用于运维即时清理场景。</p>
 *
 * <p>配置（默认全部开启，无需显式声明）：</p>
 * <ul>
 *   <li>{@code ooder.a2a.roster.sweep.enabled=false} 关闭本调度；</li>
 *   <li>{@code ooder.a2a.roster.sweep.interval-ms} 扫描周期（默认 30000）；</li>
 *   <li>{@code ooder.a2a.roster.sweep.timeout-ms} 心跳失效率（默认 90000，即 3×30s 心跳周期）；</li>
 *   <li>{@code ooder.a2a.roster.sweep.evict-ms} 回收期（默认 600000，即失效后再保留 10 分钟供运维观察）。</li>
 * </ul>
 *
 * <p><b>★ 为什么必须 {@code @Lazy(false)}</b>（V7 联调实测，2026-09-19）：
 * 宿主 Studio 的 {@code application.properties} 设了 {@code spring.main.lazy-initialization=true}
 * （全局懒加载，为保证启动速度），于是**没有任何注入点引用的"自启动组件"永远不会被实例化** ——
 * 本调度因此从未启动，名册永不收敛（实测日志中完全没有本类的启动行）。
 * {@link A2AHeartbeatHandler} 之所以幸免，是因为它实现了 {@code ApplicationListener}，
 * Spring 必须实例化它才能注册监听器。故本类显式 {@code @Lazy(false)} 声明"必须尽早实例化"。
 * （尝试用 {@code -Dspring.main.lazy-initialization=false} 绕过不可行：Studio 会因缺少
 * 懒加载保护而启动失败。）</p>
 */
@Lazy(false)
@Component
@ConditionalOnProperty(name = "ooder.a2a.roster.sweep.enabled", havingValue = "true", matchIfMissing = true)
public class AgentHeartbeatSweeper {

    private static final Logger log = LoggerFactory.getLogger(AgentHeartbeatSweeper.class);

    private final ObjectProvider<AgentContextManager> agentContextManagerProvider;

    @Value("${ooder.a2a.roster.sweep.interval-ms:30000}")
    private long intervalMs;

    /** 心跳失效率：超过即收敛为 OFFLINE。 */
    @Value("${ooder.a2a.roster.sweep.timeout-ms:90000}")
    private long timeoutMs;

    /** 回收期：失效超过该时长后从名册移除（<=0 表示只标记不回收）。 */
    @Value("${ooder.a2a.roster.sweep.evict-ms:600000}")
    private long evictMs;

    private ScheduledExecutorService scheduler;

    @Autowired
    public AgentHeartbeatSweeper(ObjectProvider<AgentContextManager> agentContextManagerProvider) {
        this.agentContextManagerProvider = agentContextManagerProvider;
    }

    @PostConstruct
    public void start() {
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "agent-roster-sweeper");
            t.setDaemon(true);
            return t;
        });
        long period = intervalMs > 0 ? intervalMs : 30000L;
        scheduler.scheduleAtFixedRate(this::sweepSafely, period, period, TimeUnit.MILLISECONDS);
        log.info("[A2A] 名册离线收敛调度已启动: intervalMs={}, timeoutMs={}, evictMs={}",
                period, timeoutMs, evictMs);
    }

    @PreDestroy
    public void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
            log.info("[A2A] 名册离线收敛调度已停止");
        }
    }

    /** 单次扫描异常绝不能终止定时任务（否则后续永不再扫描）。 */
    private void sweepSafely() {
        try {
            sweep();
        } catch (Throwable e) {
            log.warn("[A2A] 名册扫描异常(非致命，下轮继续): {}", e.toString());
        }
    }

    private void sweep() {
        AgentContextManager manager = agentContextManagerProvider != null
                ? agentContextManagerProvider.getIfAvailable() : null;
        if (manager == null) {
            return;
        }
        List<AgentProfile> profiles = manager.getAllAgents();
        if (profiles == null || profiles.isEmpty()) {
            return;
        }

        long now = System.currentTimeMillis();
        long staleThreshold = timeoutMs > 0 ? timeoutMs : 90000L;

        for (AgentProfile profile : profiles) {
            if (profile == null || profile.getAgentId() == null) {
                continue;
            }
            // ★ V7 修正：不再按 virtual 排除（远端执行体全部由 registerVirtualAgent 注册）
            long last = profile.getLastHeartbeatAt();
            if (last <= 0) {
                // 从未上报心跳 → 无时效基准，不误判（同时保护启动期种子名册）
                continue;
            }
            String agentId = profile.getAgentId();
            long age = now - last;

            if (evictMs > 0 && age > evictMs) {
                manager.unregisterAgent(agentId);
                log.info("[A2A] 回收离线执行体: agentId={}, 最后心跳距今={}ms(>{}ms)", agentId, age, evictMs);
                continue;
            }

            if (age > staleThreshold && profile.getStatus() != AgentStatus.OFFLINE) {
                manager.updateAgentStatus(agentId, AgentStatus.OFFLINE);
                log.info("[A2A] 执行体心跳失效，已收敛为 OFFLINE: agentId={}, 最后心跳距今={}ms(>{}ms)",
                        agentId, age, staleThreshold);
            }
        }
    }
}
