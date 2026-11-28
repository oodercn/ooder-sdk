package net.ooder.sdk.context;

import java.util.List;

/**
 * 基于路径的存储后端骨架。
 *
 * <p>把「逻辑地址 → 物理路径」的解析固定在 {@link ContextAddress#toPath(String)} 一处：
 * 子类只实现按路径的字节读写（{@code do*} 钩子），无法绕过唯一映射，
 * 从而在结构上保证「全仓只有一处拼 VFS 路径」。</p>
 */
public abstract class PathBasedContextStorage implements ContextStorage {

    private final String root;

    protected PathBasedContextStorage(String root) {
        this.root = root == null ? "" : root;
    }

    /** 唯一路径解析入口。 */
    public final String pathOf(ContextAddress address) {
        return address.toPath(root);
    }

    @Override
    public final ContextView load(ContextAddress address) {
        return doLoad(pathOf(address));
    }

    @Override
    public final void save(ContextAddress address, ContextView view, WriteSemantics semantics) {
        doSave(pathOf(address), view, semantics);
    }

    @Override
    public final boolean exists(ContextAddress address) {
        return doExists(pathOf(address));
    }

    @Override
    public final List<String> children(ContextAddress folder) {
        return doChildren(pathOf(folder));
    }

    protected abstract ContextView doLoad(String path);

    protected abstract void doSave(String path, ContextView view, WriteSemantics semantics);

    protected abstract boolean doExists(String path);

    protected abstract List<String> doChildren(String folderPath);
}
