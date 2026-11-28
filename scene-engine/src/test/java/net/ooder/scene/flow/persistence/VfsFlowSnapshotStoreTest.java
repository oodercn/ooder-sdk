package net.ooder.scene.flow.persistence;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ 2026-10-11（冷启动恢复）：{@link VfsFlowSnapshotStore#listInstanceIds()} 回归用例。
 *
 * <p>冷启动恢复的第一步是"枚举存在快照的实例"，其中 {@code process-inst/} 下还混有
 * {@code artifacts} 等**无快照**的同级目录 —— 本用例锁定"只返回含 {@code instance-snapshot.json} 的实例"。</p>
 *
 * <p>用 {@link UnifiedVFSManager} 的内存子类（覆写读写/列目录）验证，不依赖真 JDS/VFS。</p>
 */
class VfsFlowSnapshotStoreTest {

    /** 内存 VFS：path → content（模拟 CtVfsService 归一能力）。 */
    private static final class InMemoryVfs extends UnifiedVFSManager {
        final Map<String, String> files = new ConcurrentHashMap<>();

        @Override
        public void writeFileString(VfsFolder folder, String fileName, String content) {
            files.put(folder.file(fileName), content);
        }

        @Override
        public String readFileString(VfsFolder folder, String fileName) {
            return files.get(folder.file(fileName));
        }

        /** ★ 2026-10-11（E2E 修复）：存在性判定走元数据（不下载内容）——内存实现按 key 判定。 */
        @Override
        public boolean exists(VfsFolder folder, String fileName) {
            return files.containsKey(folder.file(fileName));
        }

        @Override
        public List<String> listFiles(String dirPath) {
            String prefix = dirPath.endsWith("/") ? dirPath : dirPath + "/";
            List<String> names = new ArrayList<>();
            for (String p : files.keySet()) {
                if (p.startsWith(prefix)) {
                    String rest = p.substring(prefix.length());
                    int slash = rest.indexOf('/');
                    String name = slash >= 0 ? rest.substring(0, slash) : rest;
                    if (!name.isEmpty() && !names.contains(name)) {
                        names.add(name);
                    }
                }
            }
            return names;
        }
    }

    @Test
    @DisplayName("VFS-1 listInstanceIds 只返回含 instance-snapshot.json 的实例（过滤 artifacts 等无快照目录）")
    void listInstanceIdsFiltersNonInstanceDirs() {
        InMemoryVfs vfs = new InMemoryVfs();
        VfsFlowSnapshotStore store = new VfsFlowSnapshotStore();
        setField(store, vfs);

        // 两个真实实例快照 + 一个无快照的同级目录（artifacts）
        store.write("pi-1", FlowSnapshotStore.FILE_INSTANCE_SNAPSHOT, "{\"instanceId\":\"pi-1\"}");
        store.write("pi-2", FlowSnapshotStore.FILE_INSTANCE_SNAPSHOT, "{\"instanceId\":\"pi-2\"}");
        vfs.writeFileString(VfsFolder.artifacts("designer"), "keep.txt", "x");

        List<String> ids = store.listInstanceIds();

        assertEquals(2, ids.size(), "应只返回含快照的实例: " + ids);
        assertTrue(ids.contains("pi-1") && ids.contains("pi-2"));
        assertFalse(ids.contains("artifacts"), "无快照目录不得被当作实例");
    }

    @Test
    @DisplayName("VFS-2 未装配 VFS ⇒ 空列表（fail-soft，不抛）")
    void listInstanceIdsFailSoftWhenNoVfs() {
        VfsFlowSnapshotStore store = new VfsFlowSnapshotStore();   // vfsManager 为 null
        assertTrue(store.listInstanceIds().isEmpty());
        assertEquals(null, store.read("pi-x", FlowSnapshotStore.FILE_INSTANCE_SNAPSHOT));
    }

    @Test
    @DisplayName("VFS-3 历史快照迁移：旧快照（无索引标记）经 backfillIndex 补登记后可被枚举")
    void backfillIndexMigratesLegacySnapshots() {
        InMemoryVfs vfs = new InMemoryVfs();
        VfsFlowSnapshotStore store = new VfsFlowSnapshotStore();
        setField(store, vfs);

        // "旧快照"：直接落到 process-inst/ 下（模拟索引机制引入前落盘，无 .snapshot-index 标记）
        vfs.files.put("process-inst/pi-legacy/instance-snapshot.json", "{\"instanceId\":\"pi-legacy\"}");
        // 无快照的同级目录不应被登记
        vfs.files.put("process-inst/designer/artifacts/keep.txt", "x");

        // 迁移前：索引为空 ⇒ 枚举不到
        assertTrue(store.listInstanceIds().isEmpty(), "索引尚未回填，应枚举不到");

        // 回填：仅对确有快照者登记
        assertEquals(1, store.backfillIndex(), "应新登记 1 个旧实例");
        // 幂等：再回填不重复登记
        assertEquals(0, store.backfillIndex(), "重复回填应为 0（幂等）");

        List<String> ids = store.listInstanceIds();
        assertTrue(ids.contains("pi-legacy"), "回填后应能枚举到旧实例: " + ids);
        assertFalse(ids.contains("designer"), "无快照目录不得被登记");
    }

    private static void setField(Object target, Object value) {
        try {
            java.lang.reflect.Field f = target.getClass().getDeclaredField("vfsManager");
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
