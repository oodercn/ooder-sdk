package net.ooder.scene.skill.knowledge;

/**
 * ★ P1-7: VFS 配置文件读取器接口 (scene-engine 侧抽象)
 *
 * <p><b>架构定位:</b></p>
 * <blockquote>
 * scene-engine 模块不能直接依赖 ooder-pro, 故在此定义抽象接口,
 * 由 ooder-pro 提供归一实现 (经 SceneEngineVfsConfigReaderAdapter → CtVfsFactory.getCtVfsService() → AIServer VFS 库表)。
 * </blockquote>
 *
 * <p>实现方通过 Spring @Component 自动注入到 SceneGroupKnowledgeServiceImpl,
 * 并传递给 JsonSceneGroupKnowledgeSource 作为首选读取源。</p>
 *
 * @since P1-7 (2026-07-25)
 */
public interface VfsConfigReader {

    /**
     * 读取 VFS 中托管的配置文件文本内容。
     *
     * @param vfsPath VFS 路径 (如 "knowledge/orchestration-patterns.json")
     * @return 文件文本内容; 若 VFS 未启用 / 文件不存在 / 调用失败则返回 null
     */
    String readConfigFile(String vfsPath);

    /**
     * 全量覆盖写入配置文件 (用于首次迁移)。
     *
     * @param vfsPath VFS 路径
     * @param content 文本内容 (UTF-8)
     * @return true=写入成功; false=失败
     */
    boolean writeConfigFile(String vfsPath, String content);

    /**
     * 检查文件在 VFS 中是否存在。
     */
    boolean exists(String vfsPath);

    /**
     * VFS 是否启用 (供调用方判断是否走 VFS 路径)
     */
    boolean isEnabled();
}
