package net.ooder.scene.flow.remote;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.internal.SkillFlowEngineInternalApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 远端 Agent 任务看护器 —— P1-ASYNC：异步（PAUSED + 回填 resume）模式的核心。
 *
 * <p><b>为什么需要它</b>：同步等待（D6）会占用流程线程；长耗时任务（分钟级+）必须异步化。
 * 但异步化引入本项目**最高风险**的失败模式 —— "回填丢失 → 活动永久 PAUSED"。
 * 故本类按方案要求配齐三件套：</p>
 * <ol>
 *   <li><b>台账持久化</b>：每个待回填任务落 {@code {dataDir}/remote-agent-pending.json}（原子替换），
 *       进程重启后可恢复看护（否则重启即永久挂起）；</li>
 *   <li><b>兜底轮询</b>：定时向远端 {@code /status} 取权威状态，不依赖任何推送通道；</li>
 *   <li><b>幂等去重</b>：恢复前先 {@code pending.remove(taskId)} 抢占（成功者唯一），
 *       并在流程上下文写 {@code _remoteAgentResumed=true} 作为第二道闸；重复触发只会 WARN 不再恢复。</li>
 * </ol>
 *
 * <p><b>失败也要恢复</b>：远端终态为 FAILED/CANCELLED/TIMEOUT，或本地超过
 * {@code deadline + grace}，同样写入错误上下文后恢复流程 —— 让流程以"活动失败"收敛，
 * 而不是停在 PAUSED 上等人。</p>
 */
@Component
public class RemoteAgentTaskWatcher {

    private static final Logger log = LoggerFactory.getLogger(RemoteAgentTaskWatcher.class);

    private static final String LEDGER_FILE = "remote-agent-pending.json";

    /** 上下文键：恢复标记（第二道幂等闸） */
    public static final String CTX_RESUMED = "_remoteAgentResumed";
    /** 上下文键：远端结果紧凑视图 */
    public static final String CTX_RESULT = "_remoteAgentResult";
    /** 上下文键：远端产物 */
    public static final String CTX_OUTPUT = "_remoteAgentOutput";
    /** 上下文键：远端错误 */
    public static final String CTX_ERROR = "_remoteAgentError";
    /** 上下文键：远端任务 ID */
    public static final String CTX_TASK_ID = "_remoteAgentTaskId";

    @Autowired
    private RemoteTaskAdapter remoteTaskAdapter;

    @Autowired(required = false)
    private RemoteResumePort resumePort;

    /** 取流程实例以写入回填上下文（与 LlmAgentDelegateImpl 同口径）。 */
    @Autowired(required = false)
    @Lazy
    private SkillFlowEngineInternalApi engineCallback;

    @Value("${ooder.northbound.watch.enabled:true}")
    private boolean watchEnabled;

    @Value("${ooder.northbound.watch.interval-ms:5000}")
    private long watchIntervalMs;

    /** 超过任务 deadline 后的宽限期（ms）：给远端一点收敛时间，避免边界抖动被误判超时。 */
    @Value("${ooder.northbound.watch.grace-ms:10000}")
    private long graceMs;

    @Value("${ooder.northbound.watch.max-pending:1000}")
    private int maxPending;

    @Value("${studio.instance.data.dir:data/studio-db}")
    private String dataDir;

    private final Map<String, Pending> pending = new ConcurrentHashMap<>();
    private ScheduledExecutorService scheduler;
    private volatile File ledgerFile;

    @PostConstruct
    public void start() {
        try {
            File dir = new File(dataDir);
            if (!dir.isAbsolute()) {
                dir = new File(System.getProperty("user.dir", "."), dataDir);
            }
            if (!dir.exists()) {
                dir.mkdirs();
            }
            ledgerFile = new File(dir, LEDGER_FILE);
        } catch (Exception e) {
            log.warn("[RemoteWatch] 台账路径解析失败(降级为纯内存): {}", e.getMessage());
        }
        recoverFromLedger();
        if (!watchEnabled) {
            log.warn("[RemoteWatch] 看护已显式关闭（ooder.northbound.watch.enabled=false）："
                    + "ASYNC 模式下活动将无人回填，仅限单测使用");
            return;
        }
        ThreadFactory tf = new ThreadFactory() {
            private final AtomicInteger seq = new AtomicInteger(0);

            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "remote-agent-watch-" + seq.incrementAndGet());
                t.setDaemon(true);
                return t;
            }
        };
        scheduler = Executors.newSingleThreadScheduledExecutor(tf);
        long interval = watchIntervalMs > 0 ? watchIntervalMs : 5000L;
        scheduler.scheduleWithFixedDelay(this::safeTick, interval, interval, TimeUnit.MILLISECONDS);
        log.info("[RemoteWatch] 就绪: intervalMs={}, graceMs={}, 恢复待回填={}",
                interval, graceMs, pending.size());
    }

    @PreDestroy
    public void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        log.info("[RemoteWatch] 已停止");
    }

    // ==================== 注册 / 查询 ====================

    /**
     * 登记一个待回填任务（ASYNC 分支提交成功后调用）。
     *
     * @param taskId            远端任务 ID
     * @param processInstanceId 流程实例 ID
     * @param activityId        活动定义 ID（仅用于日志与台账取证）
     * @param timeoutMs         远端任务超时（用于计算本地兜底 deadline）
     */
    public void register(String taskId, String processInstanceId, String activityId, long timeoutMs) {
        register(taskId, processInstanceId, activityId, timeoutMs, null);
    }

    /**
     * ★ 2026-10-11（按节点寻址）：{@code baseUrl} 非空 ⇒ 看护轮询打到该节点（须与 submit 的节点一致）；
     * 空 ⇒ 回落全局北向基址。该值随台账持久化，重启后仍能正确回查。
     *
     * @param baseUrl           提交该任务的节点可达基址（可空）
     */
    public void register(String taskId, String processInstanceId, String activityId, long timeoutMs,
                         String baseUrl) {
        if (taskId == null || processInstanceId == null) {
            log.warn("[RemoteWatch] 登记被忽略（taskId/processInstanceId 为空）: taskId={}, pid={}",
                    taskId, processInstanceId);
            return;
        }
        if (pending.size() >= maxPending) {
            log.warn("[RemoteWatch] 待回填队列已达上限 {}，拒绝登记: taskId={}（该活动需人工介入）",
                    maxPending, taskId);
            return;
        }
        long deadline = System.currentTimeMillis() + (timeoutMs > 0 ? timeoutMs : 120000L);
        pending.put(taskId, new Pending(taskId, processInstanceId, activityId, deadline, baseUrl));
        persistLedger();
        log.info("[RemoteWatch] 已登记待回填: taskId={}, pid={}, activity={}, deadlineIn={}ms, base={}",
                taskId, processInstanceId, activityId, timeoutMs,
                (baseUrl != null && !baseUrl.trim().isEmpty()) ? baseUrl : "(global)");
    }

    /** 当前待回填数量（运维/验收可观测）。 */
    public int pendingCount() {
        return pending.size();
    }

    /** 待回填快照（运维/验收可观测）。 */
    public List<Map<String, Object>> snapshot() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Pending p : pending.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("taskId", p.taskId);
            m.put("processInstanceId", p.processInstanceId);
            m.put("activityId", p.activityId);
            m.put("deadlineMs", p.deadlineMs);
            m.put("baseUrl", p.baseUrl);
            out.add(m);
        }
        return out;
    }

    // ==================== 轮询与回填 ====================

    private void safeTick() {
        try {
            tick();
        } catch (Throwable t) {
            log.warn("[RemoteWatch] 轮询异常(不影响下一轮): {}", t.getMessage(), t);
        }
    }

    /** 单轮处理（包级可见，供验证程序直接驱动，无需等待定时器）。 */
    void tick() {
        if (pending.isEmpty()) {
            return;
        }
        for (Pending p : new ArrayList<>(pending.values())) {
            try {
                handleOne(p);
            } catch (Exception e) {
                log.warn("[RemoteWatch] 单任务处理异常(保留待下轮): taskId={}, err={}", p.taskId, e.getMessage());
            }
        }
    }

    private void handleOne(Pending p) {
        RemoteTaskAdapter.Status st = remoteTaskAdapter.status(p.taskId, p.baseUrl);
        if (st == null) {
            // 远端瞬断：留给下一轮；若已超过 deadline+grace 则按超时收敛
            if (isExpired(p)) {
                finish(p, false, null, "REMOTE_WATCH_TIMEOUT",
                        "本地看护超时（远端状态不可读），deadline=" + p.deadlineMs);
            }
            return;
        }
        if (st.isTerminal()) {
            if ("COMPLETED".equals(st.getState())) {
                RemoteTaskAdapter.Result r = remoteTaskAdapter.result(p.taskId, p.baseUrl);
                if (r != null) {
                    finish(p, r.isSuccess(), r.getOutput(), r.getErrorCode(), r.getErrorMessage());
                } else {
                    finish(p, false, null, "REMOTE_RESULT_UNAVAILABLE",
                            "远端已完成但结果体不可取");
                }
            } else {
                finish(p, false, null, "REMOTE_" + st.getState(),
                        st.getMessage() != null ? st.getMessage() : ("远端终态=" + st.getState()));
            }
            return;
        }
        if (isExpired(p)) {
            finish(p, false, null, "REMOTE_WATCH_TIMEOUT",
                    "本地看护超时（远端仍为 " + st.getState() + "），deadline=" + p.deadlineMs);
        }
    }

    private boolean isExpired(Pending p) {
        return System.currentTimeMillis() > p.deadlineMs + Math.max(0, graceMs);
    }

    /**
     * 收敛一个待回填任务：**先抢占再恢复**，保证恰好恢复一次。
     */
    private void finish(Pending p, boolean success, Object output, String errorCode, String errorMessage) {
        // ★ 幂等闸①：抢占成功者唯一
        if (pending.remove(p.taskId) == null) {
            log.warn("[RemoteWatch] 重复收敛被忽略（已被处理）: taskId={}", p.taskId);
            return;
        }
        persistLedger();

        Map<String, Object> view = new LinkedHashMap<>();
        view.put("taskId", p.taskId);
        view.put("success", success);
        if (errorCode != null) {
            view.put("errorCode", errorCode);
        }
        if (errorMessage != null) {
            view.put("errorMessage", errorMessage);
        }
        String reason;
        if (success) {
            reason = "REMOTE_AGENT_COMPLETED";
        } else if ("REMOTE_WATCH_TIMEOUT".equals(errorCode)) {
            reason = "REMOTE_AGENT_TIMEOUT";
        } else {
            reason = "REMOTE_AGENT_FAILED";
        }

        // ★ 写入流程上下文（供后续节点消费）—— 必须在 resume 之前
        boolean contextWritten = writeContext(p, success, output, view, errorCode, errorMessage, reason);
        if (!contextWritten) {
            log.warn("[RemoteWatch] 流程上下文写入失败（流程实例不可达），仍尝试恢复: taskId={}, pid={}",
                    p.taskId, p.processInstanceId);
        }

        Map<String, Object> resumeInput = new LinkedHashMap<>();
        resumeInput.put(CTX_TASK_ID, p.taskId);
        resumeInput.put(CTX_RESUMED, true);
        resumeInput.put(CTX_RESULT, view);
        resumeInput.put("resumeReason", reason);

        if (resumePort == null) {
            log.warn("[RemoteWatch] RemoteResumePort 未装配，恢复未执行（活动将保持 PAUSED，需人工介入）: "
                    + "taskId={}, pid={}", p.taskId, p.processInstanceId);
            return;
        }
        boolean ok = resumePort.resume(p.processInstanceId, resumeInput);
        log.info("[RemoteWatch] 回填完成: taskId={}, pid={}, success={}, reason={}, resumed={}",
                p.taskId, p.processInstanceId, success, reason, ok);
    }

    /** 写回填上下文（含幂等闸②：已恢复过则不再写/不再恢复）。 */
    private boolean writeContext(Pending p, boolean success, Object output, Map<String, Object> view,
                                 String errorCode, String errorMessage, String reason) {
        if (engineCallback == null) {
            return false;
        }
        ProcessInstance inst = null;
        try {
            inst = engineCallback.getProcessInstance(p.processInstanceId);
        } catch (Exception e) {
            log.warn("[RemoteWatch] 取流程实例异常: pid={}, err={}", p.processInstanceId, e.getMessage());
        }
        if (inst == null || inst.getContext() == null) {
            return false;
        }
        Map<String, Object> ctx = inst.getContext();
        Object already = ctx.get(CTX_RESUMED);
        if (already != null && Boolean.parseBoolean(String.valueOf(already))) {
            log.warn("[RemoteWatch] 上下文已标记恢复（幂等闸②），跳过重复回填: taskId={}", p.taskId);
            return false;
        }
        ctx.put(CTX_RESULT, view);
        ctx.put("_remoteAgentResumeReason", reason);
        if (success && output != null) {
            ctx.put(CTX_OUTPUT, output);
        }
        if (!success) {
            ctx.put(CTX_ERROR, (errorCode != null ? errorCode + ": " : "")
                    + (errorMessage != null ? errorMessage : reason));
        }
        ctx.put(CTX_RESUMED, true);
        return true;
    }

    // ==================== 台账 ====================

    /** 把待回填集合整体写盘（原子替换）。 */
    private void persistLedger() {
        if (ledgerFile == null) {
            return;
        }
        try {
            JSONArray arr = new JSONArray();
            for (Pending p : pending.values()) {
                JSONObject o = new JSONObject();
                o.put("taskId", p.taskId);
                o.put("processInstanceId", p.processInstanceId);
                o.put("activityId", p.activityId);
                o.put("deadlineMs", p.deadlineMs);
                o.put("baseUrl", p.baseUrl);
                o.put("registeredAt", p.registeredAt);
                arr.add(o);
            }
            File tmp = new File(ledgerFile.getAbsolutePath() + ".tmp");
            Files.write(tmp.toPath(), arr.toJSONString().getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), ledgerFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            log.warn("[RemoteWatch] 台账写盘失败(非致命): {}", e.getMessage());
        }
    }

    /** 启动恢复：读台账重新登记，使重启后仍能回填（否则活动永久 PAUSED）。 */
    private void recoverFromLedger() {
        if (ledgerFile == null || !ledgerFile.isFile()) {
            return;
        }
        try {
            String text = new String(Files.readAllBytes(ledgerFile.toPath()), StandardCharsets.UTF_8);
            JSONArray arr = JSON.parseArray(text);
            int recovered = 0;
            for (int i = 0; i < arr.size(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Pending p = new Pending(o.getString("taskId"), o.getString("processInstanceId"),
                        o.getString("activityId"), o.getLongValue("deadlineMs"), o.getString("baseUrl"));
                if (p.taskId != null && p.processInstanceId != null) {
                    pending.put(p.taskId, p);
                    recovered++;
                }
            }
            if (recovered > 0) {
                log.warn("[RemoteWatch] 从台账恢复 {} 个未完成远端任务（将立即开始兜底轮询回填）: {}",
                        recovered, ledgerFile.getAbsolutePath());
            }
        } catch (Exception e) {
            log.warn("[RemoteWatch] 台账恢复失败(非致命): {}", e.getMessage());
        }
    }

    /** 待回填项。 */
    private static final class Pending {
        final String taskId;
        final String processInstanceId;
        final String activityId;
        final long deadlineMs;
        /** ★ 按节点寻址：提交该任务的节点可达基址（可空 ⇒ 回落全局）。 */
        final String baseUrl;
        final long registeredAt = System.currentTimeMillis();

        Pending(String taskId, String processInstanceId, String activityId, long deadlineMs, String baseUrl) {
            this.taskId = taskId;
            this.processInstanceId = processInstanceId;
            this.activityId = activityId;
            this.deadlineMs = deadlineMs;
            this.baseUrl = baseUrl;
        }
    }
}
