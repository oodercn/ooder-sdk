package net.ooder.sc.starter;

import net.ooder.sc.spi.SkillCenterClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * ★ S5：客户端**生命周期绑定**（Spring {@link SmartLifecycle}）。
 *
 * <h3>为什么"失败不抛"</h3>
 * <p>中心只承担**寻址与通知**，**执行在本地**（收敛方案 §2）⇒ 中心不可达时应用必须能照常启动
 * （否则"中心抖动 = 全网起不来"）。故 {@link #start()} 对任何异常**只告警不外抛**，
 * 使接入退化为"暂时没有新地址发现"，而非启动失败。</p>
 *
 * <p>停机时{@link #stop(Runnable)} 调 {@code client.close()}（门面契约：幂等、不抛）。</p>
 */
public class SkillCenterLifecycle implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(SkillCenterLifecycle.class);

    private final SkillCenterClient client;
    private final boolean autoStart;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public SkillCenterLifecycle(SkillCenterClient client, boolean autoStart) {
        this.client = client;
        this.autoStart = autoStart;
    }

    @Override
    public boolean isAutoStartup() {
        return autoStart;
    }

    /**
     * 末段启动：接入需要本应用的 Web 端口信息（{@code nodeId=<sysId>-<port>}），
     * 故排在其它 bean 之后（{@link SmartLifecycle#DEFAULT_PHASE} 已是最后一段）。
     */
    @Override
    public int getPhase() {
        return SmartLifecycle.DEFAULT_PHASE;
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public void start() {
        if (running.get()) {
            return;
        }
        try {
            client.start();
            running.set(true);
            log.info("[sc] 已接入中心: nodeId={}, accountId={}, rev={}, channels={}",
                    client.access().nodeId(), client.access().accountId(),
                    client.address().currentRev(), client.address().activeChannels());
        } catch (RuntimeException e) {
            log.warn("[sc] 中心接入失败（best-effort：不影响应用启动；将按 TTL 兜底）: {}", e.getMessage());
        }
    }

    @Override
    public void stop() {
        stop(() -> {
        });
    }

    @Override
    public void stop(Runnable callback) {
        try {
            if (running.get()) {
                client.close();
            }
        } catch (RuntimeException e) {
            log.warn("[sc] 关闭异常（忽略）: {}", e.getMessage());
        } finally {
            running.set(false);
            callback.run();
        }
    }

    /** 诊断用（不参与 Spring 契约）。 */
    public SkillCenterClient client() {
        return client;
    }
}
