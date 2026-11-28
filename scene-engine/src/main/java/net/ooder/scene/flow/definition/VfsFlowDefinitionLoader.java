package net.ooder.scene.flow.definition;

/**
 * VFS 流程定义加载器接口 — 用于运行时加载场景模板活动（如 rad-scene）。
 *
 * <p>★ 实现类在 ooder-pro 模块中（net.ooder.studio.chat.flow.VfsFlowDefinitionLoader），
 * 通过 Spring @Autowired(required=false) 注入。若未注入则为 null（调用方需处理 null 情况）。</p>
 *
 * <p>此接口存在于 scene-engine 是为了打破循环依赖：
 * scene-engine 的 SceneGroupExecutionEngine 需要引用加载器，但实际实现在 ooder-pro。
 * 通过接口隔离，scene-engine 只依赖接口，不依赖 ooder-pro 实现。</p>
 */
public interface VfsFlowDefinitionLoader {

    /**
     * 加载流程定义
     *
     * @param definitionId 流程定义ID
     * @return 流程定义对象，若未找到返回 null
     */
    ProcessDefinition loadDefinition(String definitionId);
}
