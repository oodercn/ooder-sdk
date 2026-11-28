package net.ooder.scene.context.kernel;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.alibaba.fastjson2.JSONWriter;
import net.ooder.scene.flow.persistence.UnifiedVFSManager;
import net.ooder.sdk.context.ContextAddress;
import net.ooder.sdk.context.ContextContractException;
import net.ooder.sdk.context.ContextLayer;
import net.ooder.sdk.context.ContextRef;
import net.ooder.sdk.context.ContextView;
import net.ooder.sdk.context.MergeFunctions;
import net.ooder.sdk.context.PathBasedContextStorage;
import net.ooder.sdk.context.VfsSegment;
import net.ooder.sdk.context.WriteSemantics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * VFS 上下文存储后端（scene-engine 侧实现，方案 A）。
 *
 * <p>复用 {@link UnifiedVFSManager} 的底层 VFS 通道（唯一驱动 {@code CtVfsService}），
 * 并通过 {@link PathBasedContextStorage} 强制「逻辑地址 → 物理路径」走唯一映射
 * （{@code ContextAddress.toPath(root)}），本类不自行拼接任何路径。</p>
 *
 * <p>落盘格式自描述（含 segment/keys/name/layer/version/fingerprint/values/refs），
 * 因此可仅凭文件内容重建 {@link ContextView}。</p>
 *
 * <p>幂等台账落在 {@code sys/idem/...} 段，使不变式 I4（重复提交无二次副作用）跨进程成立。</p>
 */
public class VfsContextStorage extends PathBasedContextStorage {

    private static final Logger log = LoggerFactory.getLogger(VfsContextStorage.class);

    private static final int SCHEMA = 1;
    private static final String IDEM_SCOPE = "idem";

    private final UnifiedVFSManager vfsManager;

    /** 本地快路径（减少 exists 往返）；VFS 台账为权威。 */
    private final Set<String> localSeen = ConcurrentHashMap.newKeySet();

    public VfsContextStorage(UnifiedVFSManager vfsManager, String root) {
        super(root);
        if (vfsManager == null) {
            throw new IllegalArgumentException("VfsContextStorage 需要 UnifiedVFSManager");
        }
        this.vfsManager = vfsManager;
        log.info("[ContextKernel] VfsContextStorage 就绪: root='{}' (空 root = VFS 命名空间根)", root == null ? "" : root);
    }

    // ===== PathBasedContextStorage 钩子（路径由基类唯一解析） =====

    @Override
    protected ContextView doLoad(String path) {
        String json = vfsManager.readFileString(path);
        if (json == null || json.isEmpty()) {
            return null;
        }
        return deserialize(path, json);
    }

    @Override
    protected void doSave(String path, ContextView view, WriteSemantics semantics) {
        ContextView existing = doLoad(path);
        enforce(semantics, existing, view, path);
        vfsManager.writeFileString(path, serialize(view));
    }

    @Override
    protected boolean doExists(String path) {
        return vfsManager.exists(path);
    }

    @Override
    protected List<String> doChildren(String folderPath) {
        try {
            List<String> names = vfsManager.listFiles(folderPath);
            return names == null ? Collections.<String>emptyList() : names;
        } catch (RuntimeException e) {
            // 目录不存在/列举失败按"空"处理，不阻断调用方（时间线读取对空目录是合法状态）
            log.warn("[ContextKernel] children 列举失败(按空处理): path={} msg={}", folderPath, e.getMessage());
            return Collections.emptyList();
        }
    }

    // ===== 幂等台账 =====

    @Override
    public boolean seen(String deltaId) {
        if (deltaId == null || deltaId.isEmpty()) {
            return false;
        }
        if (localSeen.contains(deltaId)) {
            return true;
        }
        boolean exists = vfsManager.exists(idempotencyPath(deltaId));
        if (exists) {
            localSeen.add(deltaId);
        }
        return exists;
    }

    @Override
    public void markSeen(String deltaId) {
        if (deltaId == null || deltaId.isEmpty()) {
            return;
        }
        localSeen.add(deltaId);
        vfsManager.writeFileString(idempotencyPath(deltaId), "{\"at\":" + System.currentTimeMillis() + '}');
    }

    /**
     * 幂等台账路径。
     *
     * <p>对 {@code deltaId} 取 SHA-256 后再落地址 —— deltaId 由调用方提供，
     * 可能含任意字符（如路径分隔符、中文、URL），哈希后保证地址段始终合法且唯一。</p>
     */
    private String idempotencyPath(String deltaId) {
        String digest = MergeFunctions.sha256Hex(deltaId);
        return pathOf(ContextAddress.of(VfsSegment.SYS, IDEM_SCOPE, digest.substring(0, 2), digest));
    }

    // ===== 段级写语义（与内存参考实现同构） =====

    private static void enforce(WriteSemantics semantics, ContextView existing, ContextView view, String path) {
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
    }

    // ===== 序列化（自描述） =====

    static String serialize(ContextView view) {
        JSONObject root = new JSONObject();
        root.put("schema", SCHEMA);

        JSONObject address = new JSONObject();
        address.put("segment", view.address().segment().code());
        address.put("keys", view.address().keys());
        address.put("name", view.address().name());
        root.put("address", address);

        root.put("layer", view.layer() == null ? null : view.layer().key());
        root.put("version", view.version());
        root.put("fingerprint", view.fingerprint());
        root.put("exists", view.exists());

        JSONArray refs = new JSONArray();
        for (ContextRef ref : view.refs()) {
            JSONObject item = new JSONObject();
            item.put("uri", ref.uri());
            item.put("hash", ref.hash());
            item.put("size", ref.size());
            item.put("mime", ref.mime());
            refs.add(item);
        }
        root.put("refs", refs);
        // ★ 必须保留 null 值键：REPLACE 是「唯一允许写入 null 的算子」，而 fastjson2 默认**丢弃** null
        //   条目。若不显式开启 WriteNulls，落盘内容会比内存视图少若干键，却仍带着按完整视图算出的
        //   fingerprint —— 读回后「内容与指纹不一致」，进而使「内容未变/replay」判定失真并静默丢键
        //   （B7 影子比对实测暴露：内核 21 键 vs 期望 25 键）。
        root.put("values", new LinkedHashMap<String, Object>(view.values()));
        return JSON.toJSONString(root, JSONWriter.Feature.WriteNulls);
    }

    static ContextView deserialize(String path, String json) {
        JSONObject root = JSON.parseObject(json);
        JSONObject addressObject = root.getJSONObject("address");
        if (addressObject == null) {
            throw new ContextContractException("storage.format_invalid", "缺少 address 段: " + path);
        }
        VfsSegment segment = VfsSegment.fromCode(addressObject.getString("segment"));
        List<String> keys = addressObject.getList("keys", String.class);
        ContextAddress address = ContextAddress.of(segment, keys, addressObject.getString("name"));

        String layerKey = root.getString("layer");
        ContextLayer layer = layerKey == null ? null : ContextLayer.fromKey(layerKey);

        List<ContextRef> refs = new ArrayList<>();
        JSONArray refArray = root.getJSONArray("refs");
        if (refArray != null) {
            for (int i = 0; i < refArray.size(); i++) {
                JSONObject item = refArray.getJSONObject(i);
                refs.add(new ContextRef(item.getString("uri"), item.getString("hash"),
                        item.getLongValue("size", -1L), item.getString("mime")));
            }
        }

        JSONObject valuesObject = root.getJSONObject("values");
        Map<String, Object> values = valuesObject == null
                ? Collections.<String, Object>emptyMap()
                : new LinkedHashMap<>(valuesObject);

        // ★ 指纹必须由「实际读回的内容」导出，而不是沿用落盘时写下的字符串：
        //   上下文可能含 JSON 往返后有损的运行时对象（如 _llmDelegate 这类委托句柄，
        //   落盘前是 POJO、读回后是 JSONObject），此时文件里的旧指纹描述的是**序列化前**的内容，
        //   与读回内容不一致 → 使「内容未变免写 / 幂等重放」判定失真（B7 实测：值不同键=_llmDelegate）。
        //   对 JSON 安全的普通内容，重算结果与落盘值相同，无行为变化。
        String fingerprint = MergeFunctions.fingerprint(values, refs);

        return new ContextView(address, layer, values, refs,
                root.getLongValue("version", ContextView.NO_VERSION),
                fingerprint,
                root.getBooleanValue("exists", true));
    }
}
