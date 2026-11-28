package net.ooder.scene.flow.internal;

import net.ooder.bpm.enums.ProcessStatus;
import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.scene.flow.SkillFlowEngine;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.persistence.ProcessInstanceSnapshotService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * ★ 2026-10-11（冷启动恢复）：进程重启后**扫描持久化快照 → 再水化非终态实例 → 重调度**。
 *
 * <h3>它解决什么</h3>
 * <p>审计（skillsflow-spec §3.5）声明"应用重启后 {@code @PostConstruct} 加载所有非终态
 * ProcessInstance 并重调度"，但实现里 {@code SkillFlowEngine} 的实例表是内存
 * {@code ConcurrentHashMap}，重启即空，冷启动恢复从未发生。本类补齐该缺口：</p>
 * <ul>
 *   <li>枚举存在快照的实例（{@link ProcessInstanceSnapshotService#listSnapshotInstanceIds()}）；</li>
 *   <li>逐个再水化（{@code rehydrate}）并**显式回填**引擎运行表（{@code registerProcessInstance}）；</li>
 *   <li>{@code RUNNING} ⇒ 重调度继续执行（{@code resumeFromPersisted}，幂等重放，已完成活动跳过）；
 *       {@code PAUSED/其他非终态} ⇒ 仅回填（等待人工确认/事件/外部触发恢复）；</li>
 *   <li>终态（COMPLETED/CANCELLED/ARCHIVED/ERROR/FAILED）⇒ 跳过。</li>
 * </ul>
 *
 * <h3>语义与边界</h3>
 * <ul>
 *   <li><b>best-effort</b>：全程异常只 WARN，绝不阻断启动；单实例失败不影响其余。</li>
 *   <li><b>幂等</b>：仅执行一次；已在内存的实例跳过（不覆盖活跃状态）。</li>
 *   <li><b>有界</b>：受 {@code scene.flow.recovery.max} 上限保护。</li>
 *   <li><b>VFS/JDS 上下文</b>：快照读写要求 JDS 上下文；若启动线程不具备，rehydrate 返回 null
 *       ⇒ 该实例被跳过并 WARN（不误判为"无实例"）。</li>
 * </ul>
 */
@Component
public class FlowRecoveryService {

    private static final Logger log = LoggerFactory.getLogger(FlowRecoveryService.class);

    @Autowired(required = false)
    private SkillFlowEngine skillFlowEngine;

    @Autowired(required = false)
    private ProcessInstanceSnapshotService snapshotService;

    /** 冷启动恢复总开关（缺省开）。 */
    @Value("${scene.flow.recovery.enabled:true}")
    private boolean enabled;

    /** 单次恢复上限（防止异常数据导致启动期大量重调度）。 */
    @Value("${scene.flow.recovery.max:200}")
    private int maxInstances;

    /** 启动后延迟执行时长（ms）—— 留给宿主完成 JDS/VFS 与桥接装配。 */
    @Value("${scene.flow.recovery.delay-ms:5000}")
    private long delayMs;

    /**
     * ★ 2026-10-11（冷启动恢复 E2E 修复）：快照枚举超时（ms）。
     *
     * <p>E2E 实测：{@code listSnapshotInstanceIds()} → VFS 枚举 {@code process-inst/} 子目录
     * 在大 VFS 上经 {@code CtFolder.getChildrenList → loadFolers → getFolderById} 逐个远程加载，
     * 单次远程调用阻塞即导致恢复线程**永久挂起**（jstack 卡在 {@code RemoteResultModel.get}）。
     * 超时则本次恢复跳过并 WARN，<b>绝不阻断启动</b>（落实本类声明的 best-effort/有界契约）。</p>
     */
    @Value("${scene.flow.recovery.scan-timeout-ms:30000}")
    private long scanTimeoutMs;

    /**
     * ★ 2026-10-11（冷启动恢复 E2E 修复）：单实例再水化超时（ms）。
     * 再水化需下载快照内容；单实例阻塞不得拖垮整体恢复。
     */
    @Value("${scene.flow.recovery.rehydrate-timeout-ms:15000}")
    private long rehydrateTimeoutMs;

    /**
     * ★ 2026-10-11（历史快照迁移）：索引为空时，尝试一次性回填"旧快照（索引机制引入前落盘）"的索引。
     * 仅在枚举为空时触发 ⇒ 正常情况只跑一次（回填后索引非空）。
     */
    @Value("${scene.flow.recovery.index-backfill.enabled:true}")
    private boolean indexBackfillEnabled;

    /** ★ 历史快照迁移：回填超时（ms）——回填需枚举 {@code process-inst/}，规模大时可能慢，超时即跳过（不阻断启动）。 */
    @Value("${scene.flow.recovery.backfill-timeout-ms:60000}")
    private long backfillTimeoutMs;

    /**
     * ★ 2026-10-11：是否对 RUNNING 实例执行**重调度**（默认 true）。
     *
     * <p>灰度/外网只读验证时置 false：仍做枚举/再水化/回填（可观测命中），但<b>不</b>触发
     * {@code scheduleRecoveredExecution} ⇒ 绝不重跑真实 RUNNING 流程。</p>
     */
    @Value("${scene.flow.recovery.resume-enabled:true}")
    private boolean resumeEnabled;

    /**
     * ★ 2026-10-19（恢复重放抑制）：HUMAN / 上传等待类 RUNNING 实例是否允许恢复期重调度。
     *
     * <p><b>为什么默认 false</b>：这类节点必须由**用户动作**推进，重启后重跑只会重复发
     * {@code flow_start/flow_route/human_confirm}（实测 18:38 恢复批次把 5 个实例的
     * {@code bs_upload} 重跑，产生多次跳转与重复门）。默认抑制，只回填快照、等待用户操作；
     * 确需恢复自动推进的部署可显式置 true。</p>
     */
    @Value("${scene.flow.recovery.resume-human-enabled:false}")
    private boolean resumeHumanEnabled;

    /** 幂等闸：只恢复一次。 */
    private final AtomicBoolean recovered = new AtomicBoolean(false);

    /**
     * 启动就绪后异步扫描并恢复。异步执行避免阻塞启动；失败仅告警。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        if (!enabled || skillFlowEngine == null || snapshotService == null) {
            log.info("[Recovery] 冷启动恢复未启用或依赖缺失(enabled={}, engine={}, snapshotService={})，跳过",
                enabled, skillFlowEngine != null, snapshotService != null);
            return;
        }
        if (!recovered.compareAndSet(false, true)) {
            return;
        }
        log.info("[Recovery] 冷启动恢复已调度: delayMs={}, max={}", delayMs, maxInstances);
        CompletableFuture.runAsync(() -> {
            if (delayMs > 0) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            try {
                recoverAll();
            } catch (Throwable t) {
                log.warn("[Recovery] 冷启动恢复异常(非致命): {}", t.toString());
            }
        });
    }

    /** 扫描所有含快照的实例，回填非终态实例并按状态重调度。 */
    public void recoverAll() {
        List<String> ids = listIdsBounded();
        // ★ 历史快照迁移：索引为空（如升级后首启）时，一次性回填旧快照索引后再重枚举
        if (ids.isEmpty() && indexBackfillEnabled) {
            int added = backfillIndexBounded();
            if (added > 0) {
                ids = listIdsBounded();
            }
        }
        int scanned = 0, registered = 0, resumed = 0, skipped = 0, failed = 0;
        for (String id : ids) {
            if (id == null || id.isEmpty()) {
                continue;
            }
            if (scanned >= maxInstances) {
                log.warn("[Recovery] 达到恢复上限 {}，剩余实例本次不再恢复", maxInstances);
                break;
            }
            scanned++;
            try {
                // 幂等：已在内存（本次运行期活跃）⇒ 跳过，绝不覆盖
                if (skillFlowEngine.getInstance(id) != null) {
                    skipped++;
                    continue;
                }
                ProcessInstance inst = rehydrateBounded(id);
                if (inst == null) {
                    // 无快照内容 / VFS 不可用 → 不是"无实例"结论，需可观测
                    log.warn("[Recovery] 实例快照不可再水化(跳过): instId={}", id);
                    failed++;
                    continue;
                }
                ProcessStatus st = inst.getStatus();
                if (st == null || isTerminal(st)) {
                    skipped++;
                    continue;
                }
                if (!skillFlowEngine.registerProcessInstance(inst)) {
                    skipped++;
                    continue;
                }
                registered++;
                if (st == ProcessStatus.RUNNING) {
                    boolean humanWaiting = !resumeHumanEnabled && isHumanWaiting(inst);
                    if (!resumeEnabled || humanWaiting) {
                        // ★ 灰度/只读验证 或 HUMAN/上传等待节点：仅回填，不重调度（绝不重跑真实流程）
                        log.info("[Recovery] RUNNING 实例已回填(重调度已抑制: {}/humanWaiting={}): instId={}, activity={}",
                            resumeEnabled ? "human-node" : "resume-disabled", humanWaiting, id, inst.getCurrentActivityId());
                    } else {
                        // 直接复用再水化实例图重调度（不重读 VFS 层，避免上下文被清空）
                        boolean ok = skillFlowEngine.scheduleRecoveredExecution(id);
                        if (ok) {
                            resumed++;
                            log.info("[Recovery] ★ RUNNING 实例已重调度: instId={}, activity={}",
                                id, inst.getCurrentActivityId());
                        } else {
                            log.warn("[Recovery] RUNNING 实例重调度失败(已回填等待外部恢复): instId={}, activity={}",
                                id, inst.getCurrentActivityId());
                        }
                    }
                } else {
                    log.info("[Recovery] 非终态实例已回填(等待人工/事件/外部触发恢复): instId={}, status={}, activity={}",
                        id, st, inst.getCurrentActivityId());
                }
            } catch (Throwable t) {
                failed++;
                log.warn("[Recovery] 单实例恢复异常(跳过): instId={}, err={}", id, t.toString());
            }
        }
        log.info("[Recovery] 冷启动恢复完成: scanned={}, registered={}, resumed={}, skipped={}, failed={}",
            scanned, registered, resumed, skipped, failed);
    }

    /**
     * ★ 2026-10-19（恢复重放抑制）：判定当前活动是否为 HUMAN / 文件上传等
     * **必须由用户动作推进**的等待节点。此类实例恢复期只回填、不重调度。
     */
    private boolean isHumanWaiting(ProcessInstance inst) {
        try {
            if (inst == null) {
                return false;
            }
            String actId = inst.getCurrentActivityId();
            if (actId == null || actId.isEmpty()) {
                return false;
            }
            if (skillFlowEngine != null) {
                ProcessDefinition def = skillFlowEngine.getDefinition(inst.getDefinitionId());
                if (def != null) {
                    ActivityDefinition ad = def.findActivity(actId).orElse(null);
                    if (ad != null && ad.getType() == ActivityType.HUMAN) {
                        return true;
                    }
                }
            }
            // 定义不可得时的名称兜底（上传/人工确认类活动）
            String id = actId.toLowerCase();
            return id.contains("_upload") || id.contains("file_upload")
                    || id.contains("human_confirm") || id.contains("_human_");
        } catch (Exception e) {
            log.debug("[Recovery] HUMAN 节点判定失败(按非 HUMAN 处理): instId={}, err={}",
                    inst.getInstanceId(), e.getMessage());
            return false;
        }
    }

    /**
     * ★ 2026-10-11（E2E 加固）：**有界枚举** —— 枚举线程超时则本次跳过，绝不阻断启动。
     * 超时后 {@code interrupt} 回收（远程 HTTP Future 可响应中断）；最坏情况泄漏一个 daemon 线程，属可接受降级。
     */
    private List<String> listIdsBounded() {
        ExecutorService ex = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "flow-recovery-scan");
            t.setDaemon(true);
            return t;
        });
        try {
            Future<List<String>> f = ex.submit(() -> snapshotService.listSnapshotInstanceIds());
            return f.get(scanTimeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException te) {
            log.warn("[Recovery] 快照枚举超时({}ms) ⇒ 本次冷启动恢复跳过（不阻断启动）", scanTimeoutMs);
            return Collections.emptyList();
        } catch (Exception e) {
            log.warn("[Recovery] 快照枚举失败(按空处理): {}", e.toString());
            return Collections.emptyList();
        } finally {
            ex.shutdownNow();
        }
    }

    /** ★ 2026-10-11（E2E 加固）：**有界再水化** —— 单实例超时按失败计，不拖垮整体。 */
    private ProcessInstance rehydrateBounded(String id) {
        ExecutorService ex = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "flow-recovery-rehydrate");
            t.setDaemon(true);
            return t;
        });
        try {
            Future<ProcessInstance> f = ex.submit(() -> snapshotService.rehydrate(id));
            return f.get(rehydrateTimeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException te) {
            log.warn("[Recovery] 实例再水化超时({}ms, 跳过): instId={}", rehydrateTimeoutMs, id);
            return null;
        } catch (Exception e) {
            log.warn("[Recovery] 实例再水化失败(跳过): instId={}, err={}", id, e.toString());
            return null;
        } finally {
            ex.shutdownNow();
        }
    }

    /** ★ 2026-10-11（历史快照迁移）：**有界**的一次性索引回填（超时/异常跳过，绝不阻断启动）。 */
    private int backfillIndexBounded() {
        ExecutorService ex = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "flow-recovery-backfill");
            t.setDaemon(true);
            return t;
        });
        try {
            Future<Integer> f = ex.submit(() -> snapshotService.backfillSnapshotIndex());
            int added = f.get(backfillTimeoutMs, TimeUnit.MILLISECONDS);
            log.info("[Recovery] 历史快照索引回填: 新登记 {} 个实例", added);
            return added;
        } catch (TimeoutException te) {
            log.warn("[Recovery] 历史快照索引回填超时({}ms) ⇒ 本次跳过（不阻断启动）", backfillTimeoutMs);
            return 0;
        } catch (Exception e) {
            log.warn("[Recovery] 历史快照索引回填失败(跳过): {}", e.toString());
            return 0;
        } finally {
            ex.shutdownNow();
        }
    }

    /** 终态判定：不再自动恢复的状态。 */
    private static boolean isTerminal(ProcessStatus s) {
        return s == ProcessStatus.COMPLETED
            || s == ProcessStatus.CANCELLED
            || s == ProcessStatus.ARCHIVED
            || s == ProcessStatus.ERROR
            || s == ProcessStatus.FAILED;
    }
}
