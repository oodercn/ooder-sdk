package net.ooder.scene.flow.persistence;

/**
 * ★★★ B5（2026-09-13）：流程实例快照的**存储契约**。
 *
 * <h4>为什么需要这一层</h4>
 * <p>审计 B5 原文："制造中断 → {@code resumeActivity} → 从**持久化快照**恢复
 * （发现**仅认内存**，{@code snapshot} 从未回填）"。</p>
 *
 * <p>根因有两处：</p>
 * <ol>
 *   <li>{@code ProcessInstance.saveCheckpoint()} 只写<b>内存</b> {@code snapshot} Map，
 *       全仓无任何"落盘 / 读回"点 → 进程重启后不可用；</li>
 *   <li>{@code SkillFlowEngine.resumeFromPersisted()} 与 {@code ResumeService.resumeActivity()}
 *       都<b>先要求实例已在内存</b>（{@code instances.get(id) == null} 即失败），
 *       持久化内容只被用来补 context 层，实例/泳道/令牌图**从不回填**。</li>
 * </ol>
 *
 * <p>本接口把"快照存在哪里"抽象出来，使**再水化服务**可被确定性单测（内存实现），
 * 生产环境用 VFS 实现（见 {@link VfsFlowSnapshotStore}）。</p>
 *
 * <p><b>只读用途约束</b>：本契约只负责"存取"，不负责"接管"。再水化出的实例不得被
 * 自动注册为运行实例（由调用方显式决定），以免一份旧快照静默覆盖活跃状态。</p>
 *
 * @author ooder
 * @since 2.3
 * @see ProcessInstanceSnapshotService
 * @see VfsFlowSnapshotStore
 */
public interface FlowSnapshotStore {

    /** 快照文件名（唯一来源，全仓不得再写字面量）。路径: {@code process-inst/{instId}/instance-snapshot.json} */
    String FILE_INSTANCE_SNAPSHOT = "instance-snapshot.json";

    /**
     * 写入快照内容。
     *
     * @param processInstId 流程实例 ID
     * @param fileName      文件名（见 {@link #FILE_INSTANCE_SNAPSHOT}）
     * @param content       已序列化的快照 JSON
     */
    void write(String processInstId, String fileName, String content);

    /**
     * 读取快照内容。
     *
     * @return 快照 JSON；不存在或读取失败返回 {@code null}（fail-soft，不抛）
     */
    String read(String processInstId, String fileName);

    /**
     * 快照是否存在（非空）。
     */
    default boolean exists(String processInstId, String fileName) {
        String c = read(processInstId, fileName);
        return c != null && !c.isEmpty();
    }

    /**
     * ★ 2026-10-11（冷启动恢复）：枚举**存在快照**的流程实例 ID —— 供启动期扫描非终态实例并重调度。
     *
     * <p>默认实现返回空列表（如内存实现）；生产 {@link VfsFlowSnapshotStore} 覆盖为目录枚举。
     * 实现须 fail-soft：不可用时返回空列表，不抛异常。</p>
     */
    default java.util.List<String> listInstanceIds() {
        return new java.util.ArrayList<>();
    }

    /**
     * ★ 2026-10-11（历史快照迁移）：为"索引机制引入**之前**已落盘、但**尚无索引标记**"的快照补登记索引。
     *
     * <p>背景：{@link #listInstanceIds()} 由"全量枚举 {@code process-inst/}"改为"只读索引目录"后，
     * 旧快照不会自动出现——本方法做一次性、幂等回填，使其可被冷启动恢复枚举到。</p>
     *
     * <p>默认实现返回 0（如内存实现）；生产 {@link VfsFlowSnapshotStore} 覆盖为真实回填。</p>
     *
     * @return 本次**新登记**的实例数（已存在的计 0）；fail-soft，不抛
     */
    default int backfillIndex() {
        return 0;
    }
}
