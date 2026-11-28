package net.ooder.sdk.context.support;

import net.ooder.sdk.context.ContextAddress;
import net.ooder.sdk.context.ContextContractException;
import net.ooder.sdk.context.ContextView;
import net.ooder.sdk.context.PathBasedContextStorage;
import net.ooder.sdk.context.WriteSemantics;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存参考实现（供单测与本地开发）。
 *
 * <p>完整实现段级写语义（CREATE_ONLY / APPEND_ONLY / CAS / MERGE / TTL / READ_ONLY），
 * 可作为 VFS 后端实现的行为基准。</p>
 */
public class InMemoryContextStorage extends PathBasedContextStorage {

    private final Map<String, ContextView> store = new ConcurrentHashMap<>();
    private final Set<String> applied = ConcurrentHashMap.newKeySet();

    public InMemoryContextStorage() {
        super("");
    }

    public InMemoryContextStorage(String root) {
        super(root);
    }

    @Override
    protected ContextView doLoad(String path) {
        ContextView view = store.get(path);
        return view == null ? null : copy(view);
    }

    @Override
    protected void doSave(String path, ContextView view, WriteSemantics semantics) {
        ContextView existing = store.get(path);
        switch (semantics) {
            case READ_ONLY:
                throw new ContextContractException("storage.read_only", "只读段不可写入: " + path);
            case CREATE_ONLY:
                if (existing != null) {
                    throw new ContextContractException("storage.create_only_exists", "已存在，禁止创建: " + path);
                }
                break;
            case APPEND_ONLY:
                if (existing != null) {
                    throw new ContextContractException("storage.append_only_exists", "已存在，禁止追加: " + path);
                }
                break;
            case CAS:
                if (existing != null && view.version() <= existing.version()) {
                    throw new ContextContractException("storage.cas_version",
                            "CAS 版本未推进: " + path + " " + view.version() + "<=" + existing.version());
                }
                break;
            default:
                break;
        }
        store.put(path, copy(view));
    }

    @Override
    protected boolean doExists(String path) {
        return store.containsKey(path);
    }

    @Override
    protected List<String> doChildren(String folderPath) {
        String prefix = (folderPath == null || folderPath.isEmpty()) ? "" : folderPath + "/";
        java.util.Set<String> names = new java.util.LinkedHashSet<>();
        for (String key : store.keySet()) {
            if (!key.startsWith(prefix)) {
                continue;
            }
            String rest = key.substring(prefix.length());
            if (rest.isEmpty()) {
                continue;
            }
            int slash = rest.indexOf('/');
            names.add(slash < 0 ? rest : rest.substring(0, slash));
        }
        List<String> result = new java.util.ArrayList<>(names);
        Collections.sort(result);
        return result;
    }

    @Override
    public boolean seen(String deltaId) {
        return applied.contains(deltaId);
    }

    @Override
    public void markSeen(String deltaId) {
        applied.add(deltaId);
    }

    /** 已落盘的地址数（测试断言用）。 */
    public int size() {
        return store.size();
    }

    /** 按逻辑地址取原始视图（测试断言用）。 */
    public ContextView raw(ContextAddress address) {
        ContextView view = store.get(pathOf(address));
        return view == null ? null : copy(view);
    }

    public void clear() {
        store.clear();
        applied.clear();
    }

    private static ContextView copy(ContextView view) {
        return new ContextView(view.address(), view.layer(), view.values(), view.refs(),
                view.version(), view.fingerprint(), view.exists());
    }
}
