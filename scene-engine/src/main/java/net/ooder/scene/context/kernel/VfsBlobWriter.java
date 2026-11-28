package net.ooder.scene.context.kernel;

import net.ooder.scene.flow.persistence.UnifiedVFSManager;
import net.ooder.sdk.context.ContextAddress;
import net.ooder.sdk.context.ContextBlobWriter;
import net.ooder.sdk.context.ContextContractException;
import net.ooder.sdk.context.ContextRef;
import net.ooder.sdk.context.MergeFunctions;
import net.ooder.sdk.context.VfsSegment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * VFS 大内容落盘实现（L5 引用式的宿主实现）。
 *
 * <p>**内容寻址**：落点 = {@code instart/{scopeKey}/{sha256(正文)}}，同一内容无论写多少次
 * 都落在同一地址、返回同一引用 → 重复写入天然幂等，且引用本身可校验（hash 即完整性指纹）。</p>
 *
 * <p>说明：本类直接使用底层 VFS 通道（不经 {@code ContextStore}），因为它是**内容仓储**
 * 而非上下文层；内容寻址已保证不可改写语义。</p>
 */
public class VfsBlobWriter implements ContextBlobWriter {

    private static final Logger log = LoggerFactory.getLogger(VfsBlobWriter.class);

    private final UnifiedVFSManager vfsManager;
    private final String root;

    public VfsBlobWriter(UnifiedVFSManager vfsManager, String root) {
        if (vfsManager == null) {
            throw new IllegalArgumentException("VfsBlobWriter 需要 UnifiedVFSManager");
        }
        this.vfsManager = vfsManager;
        this.root = root == null ? "" : root;
    }

    @Override
    public ContextRef write(ContextAddress target, String content, String mime) {
        if (content == null) {
            throw new ContextContractException("blob.content_null", "落盘内容不可为空");
        }
        String hash = MergeFunctions.sha256Hex(content);
        String scopeKey = target.keys().isEmpty() ? "_" : target.keys().get(0);
        ContextAddress address = ContextAddress.of(VfsSegment.INST_ART, scopeKey, hash);
        String path = address.toPath(root);

        if (!vfsManager.exists(path)) {
            vfsManager.writeFileString(path, content);
            log.debug("[ContextKernel] 大内容已落盘: {} ({} bytes)", address.toUri(), content.length());
        }
        return new ContextRef(address.toUri(), hash, content.length(), mime);
    }
}
