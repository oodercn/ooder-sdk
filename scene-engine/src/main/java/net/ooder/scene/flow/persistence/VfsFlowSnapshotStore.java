package net.ooder.scene.flow.persistence;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * ★★★ B5（2026-09-13）：{@link FlowSnapshotStore} 的 VFS 实现。
 *
 * <p>落点遵循既有 VFS 布局（{@link VfsFolder#processInst(String)}）：
 * {@code process-inst/{processInstId}/instance-snapshot.json}
 * —— 与同目录下 {@code context/}、{@code activities/} 并列，不新增目录语义。</p>
 *
 * <p>读写均 fail-soft：快照属"尽力而为"的恢复证据，其失败不得阻断主链
 * （与 {@code ResumeService} 中 WORKING 层持久化的既定处置一致）。</p>
 *
 * @author ooder
 * @since 2.3
 */
@Component
public class VfsFlowSnapshotStore implements FlowSnapshotStore {

    private static final Logger log = LoggerFactory.getLogger(VfsFlowSnapshotStore.class);

    /**
     * ★ 2026-10-11（冷启动恢复）：**快照索引目录名**（位于 {@code process-inst/} 下）。
     *
     * <p>用途：写入快照时在同级索引目录落一个以 {@code processInstId} 命名的标记文件，
     * 使冷启动恢复的"快照枚举"只读<b>索引目录</b>（O(有快照实例数)），
     * 不再全量枚举 {@code process-inst/}（实测该目录 4327 个子目录，远程逐子加载会失败/挂起）。</p>
     */
    public static final String SNAPSHOT_INDEX_DIR = ".snapshot-index";

    @Autowired(required = false)
    private UnifiedVFSManager vfsManager;

    @Override
    public void write(String processInstId, String fileName, String content) {
        if (vfsManager == null) {
            throw new IllegalStateException("UnifiedVFSManager 不可用，无法写入流程实例快照");
        }
        vfsManager.writeFileString(VfsFolder.processInst(processInstId), fileName, content);
        // ★ 冷启动恢复索引：登记实例 ID（fail-soft，登记失败仅告警，不影响快照本身）
        indexSnapshot(processInstId, fileName);
    }

    /**
     * ★ 2026-10-11（冷启动恢复）：把"存在快照的实例 ID"登记到 {@link #SNAPSHOT_INDEX_DIR} 索引目录。
     *
     * <p>仅对快照文件登记；fail-soft：索引登记失败 → WARN（枚举可能漏该实例，但快照本身完好）。</p>
     */
    private void indexSnapshot(String processInstId, String fileName) {
        if (processInstId == null || processInstId.isEmpty()) {
            return;
        }
        if (!FILE_INSTANCE_SNAPSHOT.equals(fileName)) {
            return;
        }
        ensureIndexed(processInstId);
    }

    /**
     * ★ 写索引标记（幂等）：已存在则跳过；返回 true 表示本次**新登记**。
     * fail-soft：写入失败 → WARN 并返回 false（快照本身完好，仅枚举可能漏该实例）。
     */
    private boolean ensureIndexed(String processInstId) {
        try {
            // 复用 processInst(.snapshot-index) 得到路径 process-inst/.snapshot-index（类型 PROCESS_INST，可写）
            VfsFolder idx = VfsFolder.processInst(SNAPSHOT_INDEX_DIR);
            if (vfsManager.exists(idx, processInstId)) {
                return false;
            }
            vfsManager.writeFileString(idx, processInstId, "1");
            return true;
        } catch (Exception e) {
            log.warn("[B5] 快照索引登记失败(非致命, 恢复枚举可能漏该实例): instId={}, err={}",
                processInstId, e.getMessage());
            return false;
        }
    }

    /**
     * ★ 2026-10-11（历史快照迁移）：一次性回填 —— 扫描 {@code process-inst/} 下**确有快照但无索引标记**
     * 的实例并补登记。幂等（已登记不计入）；fail-soft。
     *
     * <p>注：回填依赖对 {@code process-inst/} 的枚举；实例规模极大时可能超时（由调用方有界超时兜底），
     * 此时可改用等价的一次性 SQL 清单（{@code VFS_FILE}/{@code VFS_FOLDER} 直查）后走同一登记通道。</p>
     *
     * @return 本次新登记的实例数
     */
    @Override
    public int backfillIndex() {
        if (vfsManager == null) {
            return 0;
        }
        int added = 0;
        try {
            java.util.List<String> children = vfsManager.listFiles(VfsFolder.DIR_PROCESS_INST);
            if (children == null) {
                return 0;
            }
            for (String name : children) {
                if (name == null || name.isEmpty() || name.startsWith(".")) {
                    continue;
                }
                try {
                    if (exists(name, FILE_INSTANCE_SNAPSHOT) && ensureIndexed(name)) {
                        added++;
                    }
                } catch (Exception ignore) {
                    // 单实例失败不影响其余
                }
            }
        } catch (Exception e) {
            log.warn("[B5] 历史快照索引回填失败(非致命): {}", e.getMessage());
        }
        if (added > 0) {
            log.info("[B5] 历史快照索引回填完成: 新登记 {} 个实例", added);
        }
        return added;
    }

    @Override
    public String read(String processInstId, String fileName) {
        if (vfsManager == null) {
            return null;
        }
        try {
            return vfsManager.readFileString(VfsFolder.processInst(processInstId), fileName);
        } catch (Exception e) {
            log.debug("[B5] 读取快照失败(非致命): instId={}, file={}, err={}",
                processInstId, fileName, e.getMessage());
            return null;
        }
    }

    /**
     * ★ 2026-10-11（冷启动恢复 E2E 修复）：存在性判定**只查元数据，绝不下载内容**。
     *
     * <p>接口默认实现 {@code exists = read() != null} 会触发**整份快照内容下载**；
     * {@link #listInstanceIds()} 对每个实例目录调用一次 ⇒ O(N) 次远程内容下载，
     * 单次阻塞即导致冷启动恢复**永久挂起**（实测 jstack 卡在
     * {@code CtCacheManager.downLoadByObjectId → RemoteResultModel.get}，
     * 恢复完成日志永不打印，违背 {@code FlowRecoveryService} 声明的 best-effort/有界契约）。</p>
     *
     * <p>改用 {@link UnifiedVFSManager#exists(VfsFolder, String)}（底层 {@code getFileByPath}
     * 元数据查），与内容读取解耦：枚举"有无快照"不再受内容可达性/带宽影响。</p>
     */
    @Override
    public boolean exists(String processInstId, String fileName) {
        if (vfsManager == null) {
            return false;
        }
        try {
            return vfsManager.exists(VfsFolder.processInst(processInstId), fileName);
        } catch (Exception e) {
            log.debug("[B5] 快照存在性判定失败(非致命): instId={}, file={}, err={}",
                processInstId, fileName, e.getMessage());
            return false;
        }
    }

    /**
     * ★ 2026-10-11（冷启动恢复）：枚举**存在快照**的流程实例 ID —— 只读 {@link #SNAPSHOT_INDEX_DIR} 索引目录。
     *
     * <p><b>为什么不再全量枚举 {@code process-inst/}</b>：该目录含全部流程实例 + {@code artifacts/{scope}}，
     * 实测本集群有 4327 个子目录；{@code CtFolder.getChildrenList()} 会逐个远程加载子目录，
     * 规模一大即失败/挂起（E2E jstack 实锤）。改为只枚举索引目录（仅含"有快照"的实例），
     * 规模为 O(有快照实例数)，与实例总量解耦。</p>
     *
     * <p>索引条目由 {@link #write} → {@link #indexSnapshot} 落盘，与快照同生命周期。
     * fail-soft：VFS 不可用/异常 → 空列表。</p>
     */
    @Override
    public java.util.List<String> listInstanceIds() {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (vfsManager == null) {
            return out;
        }
        try {
            java.util.List<String> names = vfsManager.listFiles(VfsFolder.processInst(SNAPSHOT_INDEX_DIR));
            if (names == null) {
                return out;
            }
            for (String name : names) {
                if (name == null || name.isEmpty() || name.startsWith(".")) {
                    continue;   // 过滤空名与 VFS 侧车（如 .vfs-meta.json）
                }
                out.add(name);
            }
        } catch (Exception e) {
            log.warn("[B5] 枚举快照索引失败(按空处理): err={}", e.getMessage());
        }
        return out;
    }
}
