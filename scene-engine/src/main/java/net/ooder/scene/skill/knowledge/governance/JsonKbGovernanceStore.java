package net.ooder.scene.skill.knowledge.governance;

import com.alibaba.fastjson2.JSON;
import net.ooder.scene.skill.knowledge.KbEvalRun;
import net.ooder.scene.skill.knowledge.KbGapReport;
import net.ooder.scene.skill.knowledge.KbHitLog;
import net.ooder.scene.skill.knowledge.KnowledgeCandidate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 知识治理存储的 JSON 文件实现。
 *
 * <p>存储布局（{@code basePath} 由 {@link KbGovernanceStoreFactory} 指定）：</p>
 * <pre>
 * &lt;basePath&gt;/
 *   ├── candidates.json   候选池
 *   ├── gaps.json         知识缺口
 *   ├── eval_runs.json    评测运行
 *   └── hit_logs.json     检索命中日志（按最大条数淘汰最旧）
 * </pre>
 *
 * <p>写入策略与 {@code JsonKnowledgeRepository} 一致：内存为主 + 脏标记 + 定时 flush（默认 5s），
 * {@link #close()} 时强制落盘。命中日志为非关键路径数据，超过 {@link #MAX_HIT_LOGS} 条时按创建时间淘汰最旧，
 * 防止无限增长。</p>
 *
 * @author ooder
 * @since 2.4 (T1-1)
 */
public class JsonKbGovernanceStore implements KbGovernanceStore {

    private static final Logger log = LoggerFactory.getLogger(JsonKbGovernanceStore.class);

    /** 存储类型标识 */
    public static final String TYPE_JSON = "json";

    /** 命中日志保留上限（超出淘汰最旧） */
    public static final int MAX_HIT_LOGS = 5000;

    private static final String CANDIDATES_FILE = "candidates.json";
    private static final String GAPS_FILE = "gaps.json";
    private static final String EVAL_RUNS_FILE = "eval_runs.json";
    private static final String HIT_LOGS_FILE = "hit_logs.json";

    private final String basePath;
    private final boolean autoSave;
    private final long saveIntervalMs;

    /** candidateId → 候选 */
    private final Map<String, KnowledgeCandidate> candidates = new ConcurrentHashMap<>();
    /** gapId → 缺口 */
    private final Map<String, KbGapReport> gaps = new ConcurrentHashMap<>();
    /** runId → 评测运行 */
    private final Map<String, KbEvalRun> evalRuns = new ConcurrentHashMap<>();
    /** hitId → 命中日志 */
    private final Map<String, KbHitLog> hitLogs = new ConcurrentHashMap<>();
    /** messageId → hitId（反馈桥接主查询路径的索引） */
    private final Map<String, String> hitLogByMessage = new ConcurrentHashMap<>();

    private ScheduledExecutorService scheduler;
    private volatile boolean dirty = false;
    private volatile boolean initialized = false;

    public JsonKbGovernanceStore(String basePath) {
        this(basePath, true, 5000);
    }

    public JsonKbGovernanceStore(String basePath, boolean autoSave, long saveIntervalMs) {
        this.basePath = basePath;
        this.autoSave = autoSave;
        this.saveIntervalMs = saveIntervalMs;
    }

    @Override
    public String getStorageType() {
        return TYPE_JSON;
    }

    @Override
    public synchronized void initialize() {
        if (initialized) {
            return;
        }
        log.info("[KbGovernanceStore] 初始化: basePath={}", basePath);
        try {
            Path baseDir = Paths.get(basePath);
            if (!Files.exists(baseDir)) {
                Files.createDirectories(baseDir);
            }
            loadAll();
            pruneHitLogs();
            if (autoSave) {
                startAutoSave();
            }
            initialized = true;
            log.info("[KbGovernanceStore] 初始化完成: 候选={}, 缺口={}, 评测={}, 命中日志={}",
                    candidates.size(), gaps.size(), evalRuns.size(), hitLogs.size());
        } catch (IOException e) {
            throw new IllegalStateException("[KbGovernanceStore] 初始化失败: " + e.getMessage(), e);
        }
    }

    @Override
    public synchronized void close() {
        if (scheduler != null && !scheduler.isShutdown()) {
            scheduler.shutdown();
            try {
                if (!scheduler.awaitTermination(10, TimeUnit.SECONDS)) {
                    scheduler.shutdownNow();
                }
            } catch (InterruptedException e) {
                scheduler.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
        if (dirty) {
            saveAll();
        }
        initialized = false;
        log.info("[KbGovernanceStore] 已关闭");
    }

    // ==================== 候选池 ====================

    @Override
    public void saveCandidate(KnowledgeCandidate candidate) {
        if (candidate == null || isBlank(candidate.getCandidateId())) {
            throw new IllegalArgumentException("candidate / candidateId 不能为空");
        }
        candidate.setUpdatedAt(System.currentTimeMillis());
        candidates.put(candidate.getCandidateId(), candidate);
        markDirty();
    }

    @Override
    public KnowledgeCandidate findCandidateById(String candidateId) {
        return isBlank(candidateId) ? null : candidates.get(candidateId);
    }

    @Override
    public List<KnowledgeCandidate> findCandidatesByState(String state) {
        List<KnowledgeCandidate> out = new ArrayList<>();
        for (KnowledgeCandidate c : candidates.values()) {
            if (isBlank(state) || state.equalsIgnoreCase(c.getState())) {
                out.add(c);
            }
        }
        return sortByCreatedDesc(out, KnowledgeCandidate::getCreatedAt);
    }

    @Override
    public List<KnowledgeCandidate> findCandidatesByKb(String kbId) {
        List<KnowledgeCandidate> out = new ArrayList<>();
        if (isBlank(kbId)) {
            return out;
        }
        for (KnowledgeCandidate c : candidates.values()) {
            if (kbId.equals(c.getKbId())) {
                out.add(c);
            }
        }
        return sortByCreatedDesc(out, KnowledgeCandidate::getCreatedAt);
    }

    @Override
    public List<KnowledgeCandidate> findCandidatesBySource(String sourceType, String sourceRef) {
        List<KnowledgeCandidate> out = new ArrayList<>();
        for (KnowledgeCandidate c : candidates.values()) {
            boolean typeOk = isBlank(sourceType) || sourceType.equals(c.getSourceType());
            boolean refOk = isBlank(sourceRef) || sourceRef.equals(c.getSourceRef());
            if (typeOk && refOk) {
                out.add(c);
            }
        }
        return sortByCreatedDesc(out, KnowledgeCandidate::getCreatedAt);
    }

    @Override
    public List<KnowledgeCandidate> findAllCandidates() {
        return sortByCreatedDesc(new ArrayList<>(candidates.values()), KnowledgeCandidate::getCreatedAt);
    }

    @Override
    public void deleteCandidate(String candidateId) {
        if (isBlank(candidateId)) {
            return;
        }
        if (candidates.remove(candidateId) != null) {
            markDirty();
        }
    }

    @Override
    public int countCandidatesByState(String state) {
        if (isBlank(state)) {
            return candidates.size();
        }
        int n = 0;
        for (KnowledgeCandidate c : candidates.values()) {
            if (state.equalsIgnoreCase(c.getState())) {
                n++;
            }
        }
        return n;
    }

    // ==================== 知识缺口 ====================

    @Override
    public void saveGap(KbGapReport gap) {
        if (gap == null || isBlank(gap.getGapId())) {
            throw new IllegalArgumentException("gap / gapId 不能为空");
        }
        gaps.put(gap.getGapId(), gap);
        markDirty();
    }

    @Override
    public KbGapReport findGapById(String gapId) {
        return isBlank(gapId) ? null : gaps.get(gapId);
    }

    @Override
    public KbGapReport findGapByQueryAndScene(String query, String sceneId) {
        if (isBlank(query)) {
            return null;
        }
        String normalizedScene = sceneId != null ? sceneId : "";
        for (KbGapReport g : gaps.values()) {
            if (query.equals(g.getQuery()) && normalizedScene.equals(g.getSceneId() != null ? g.getSceneId() : "")) {
                return g;
            }
        }
        return null;
    }

    @Override
    public List<KbGapReport> findGapsByState(String state) {
        List<KbGapReport> out = new ArrayList<>();
        for (KbGapReport g : gaps.values()) {
            if (isBlank(state) || state.equalsIgnoreCase(g.getState())) {
                out.add(g);
            }
        }
        return sortByCreatedDesc(out, KbGapReport::getLastSeenAt);
    }

    @Override
    public List<KbGapReport> findAllGaps() {
        return sortByCreatedDesc(new ArrayList<>(gaps.values()), KbGapReport::getLastSeenAt);
    }

    @Override
    public void deleteGap(String gapId) {
        if (isBlank(gapId)) {
            return;
        }
        if (gaps.remove(gapId) != null) {
            markDirty();
        }
    }

    // ==================== 评测运行 ====================

    @Override
    public void saveEvalRun(KbEvalRun run) {
        if (run == null || isBlank(run.getRunId())) {
            throw new IllegalArgumentException("run / runId 不能为空");
        }
        evalRuns.put(run.getRunId(), run);
        markDirty();
    }

    @Override
    public KbEvalRun findEvalRunById(String runId) {
        return isBlank(runId) ? null : evalRuns.get(runId);
    }

    @Override
    public List<KbEvalRun> findEvalRunsByKb(String kbId) {
        List<KbEvalRun> out = new ArrayList<>();
        if (isBlank(kbId)) {
            return out;
        }
        for (KbEvalRun r : evalRuns.values()) {
            if (kbId.equals(r.getKbId())) {
                out.add(r);
            }
        }
        return sortByCreatedDesc(out, KbEvalRun::getCreatedAt);
    }

    @Override
    public List<KbEvalRun> findAllEvalRuns() {
        return sortByCreatedDesc(new ArrayList<>(evalRuns.values()), KbEvalRun::getCreatedAt);
    }

    // ==================== 命中日志 ====================

    @Override
    public synchronized void saveHitLog(KbHitLog hitLog) {
        if (hitLog == null || isBlank(hitLog.getHitId())) {
            throw new IllegalArgumentException("hitLog / hitId 不能为空");
        }
        hitLogs.put(hitLog.getHitId(), hitLog);
        if (!isBlank(hitLog.getMessageId())) {
            hitLogByMessage.put(hitLog.getMessageId(), hitLog.getHitId());
        }
        pruneHitLogs();
        markDirty();
    }

    @Override
    public KbHitLog findHitLogByMessageId(String messageId) {
        if (isBlank(messageId)) {
            return null;
        }
        String hitId = hitLogByMessage.get(messageId);
        return hitId != null ? hitLogs.get(hitId) : null;
    }

    @Override
    public List<KbHitLog> findHitLogsByConversation(String conversationId) {
        List<KbHitLog> out = new ArrayList<>();
        if (isBlank(conversationId)) {
            return out;
        }
        for (KbHitLog h : hitLogs.values()) {
            if (conversationId.equals(h.getConversationId())) {
                out.add(h);
            }
        }
        return sortByCreatedDesc(out, KbHitLog::getCreatedAt);
    }

    @Override
    public List<KbHitLog> findAllHitLogs() {
        return sortByCreatedDesc(new ArrayList<>(hitLogs.values()), KbHitLog::getCreatedAt);
    }

    @Override
    public void deleteHitLogsByConversation(String conversationId) {
        if (isBlank(conversationId)) {
            return;
        }
        boolean removed = false;
        for (KbHitLog h : new ArrayList<>(hitLogs.values())) {
            if (conversationId.equals(h.getConversationId())) {
                hitLogs.remove(h.getHitId());
                if (!isBlank(h.getMessageId())) {
                    hitLogByMessage.remove(h.getMessageId());
                }
                removed = true;
            }
        }
        if (removed) {
            markDirty();
        }
    }

    // ==================== 内部：持久化 ====================

    private void loadAll() throws IOException {
        candidates.clear();
        gaps.clear();
        evalRuns.clear();
        hitLogs.clear();
        hitLogByMessage.clear();

        for (KnowledgeCandidate c : readList(CANDIDATES_FILE, KnowledgeCandidate.class)) {
            if (c != null && !isBlank(c.getCandidateId())) {
                candidates.put(c.getCandidateId(), c);
            }
        }
        for (KbGapReport g : readList(GAPS_FILE, KbGapReport.class)) {
            if (g != null && !isBlank(g.getGapId())) {
                gaps.put(g.getGapId(), g);
            }
        }
        for (KbEvalRun r : readList(EVAL_RUNS_FILE, KbEvalRun.class)) {
            if (r != null && !isBlank(r.getRunId())) {
                evalRuns.put(r.getRunId(), r);
            }
        }
        for (KbHitLog h : readList(HIT_LOGS_FILE, KbHitLog.class)) {
            if (h != null && !isBlank(h.getHitId())) {
                hitLogs.put(h.getHitId(), h);
                if (!isBlank(h.getMessageId())) {
                    hitLogByMessage.put(h.getMessageId(), h.getHitId());
                }
            }
        }
    }

    private <T> List<T> readList(String fileName, Class<T> type) throws IOException {
        Path file = Paths.get(basePath, fileName);
        if (!Files.exists(file)) {
            return new ArrayList<>();
        }
        String json = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        if (json.trim().isEmpty()) {
            return new ArrayList<>();
        }
        try {
            List<T> list = JSON.parseArray(json, type);
            return list != null ? list : new ArrayList<>();
        } catch (Exception e) {
            // 解析失败必须抛出：静默返回空会导致存量治理数据被下一次 flush 覆盖丢失
            throw new IOException("[KbGovernanceStore] 解析 " + fileName + " 失败: " + e.getMessage(), e);
        }
    }

    private void markDirty() {
        this.dirty = true;
    }

    private void startAutoSave() {
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "kb-governance-saver");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(() -> {
            if (dirty) {
                try {
                    saveAll();
                } catch (Exception e) {
                    log.error("[KbGovernanceStore] 定时保存失败: {}", e.getMessage(), e);
                }
            }
        }, saveIntervalMs, saveIntervalMs, TimeUnit.MILLISECONDS);
    }

    private synchronized void saveAll() {
        try {
            writeList(CANDIDATES_FILE, new ArrayList<>(candidates.values()));
            writeList(GAPS_FILE, new ArrayList<>(gaps.values()));
            writeList(EVAL_RUNS_FILE, new ArrayList<>(evalRuns.values()));
            writeList(HIT_LOGS_FILE, new ArrayList<>(hitLogs.values()));
            dirty = false;
        } catch (IOException e) {
            throw new IllegalStateException("[KbGovernanceStore] 保存失败: " + e.getMessage(), e);
        }
    }

    private void writeList(String fileName, List<?> data) throws IOException {
        Path file = Paths.get(basePath, fileName);
        String json = JSON.toJSONString(data);
        Files.write(file, json.getBytes(StandardCharsets.UTF_8));
    }

    /** 淘汰最旧的命中日志，维持 {@link #MAX_HIT_LOGS} 上限。 */
    private void pruneHitLogs() {
        if (hitLogs.size() <= MAX_HIT_LOGS) {
            return;
        }
        List<KbHitLog> sorted = new ArrayList<>(hitLogs.values());
        sorted.sort(Comparator.comparingLong(KbHitLog::getCreatedAt));
        int removeCount = hitLogs.size() - MAX_HIT_LOGS;
        for (int i = 0; i < removeCount; i++) {
            KbHitLog oldest = sorted.get(i);
            hitLogs.remove(oldest.getHitId());
            if (!isBlank(oldest.getMessageId())) {
                hitLogByMessage.remove(oldest.getMessageId());
            }
        }
        log.info("[KbGovernanceStore] 命中日志超限，淘汰最旧 {} 条", removeCount);
    }

    private static <T> List<T> sortByCreatedDesc(List<T> list, java.util.function.ToLongFunction<T> timeGetter) {
        list.sort((a, b) -> Long.compare(timeGetter.applyAsLong(b), timeGetter.applyAsLong(a)));
        return list;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
