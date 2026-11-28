package net.ooder.domain.spi.knowledge;

import java.util.Map;

/**
 * ★ 2026-10-07（契约迁址）：**LLM 知识地图端口（SPI）** —— 原
 * {@code net.ooder.scene.spi.knowledge.KnowledgeMapPort}。
 *
 * <h3>为什么需要它</h3>
 * <p>宿主内核对知识域存在依赖（驱动 system prompt 里的知识地图）。两处**真正消费的都是 String**
 * （拼进 system prompt）⇒ 端口只返回 String，宿主无需依赖知识服务类型，也无需感知会话上下文。</p>
 *
 * <h3>契约口径</h3>
 * <ul>
 *   <li><b>可缺失</b>：未装载知识模块时取不到实现 ⇒ 调用方按"无知识地图"短路；
 *       {@link #appendKnowledgeMap} 返回**原样 prompt**（不抛异常）。</li>
 *   <li>上下文以 {@code Map} 传入，避免宿主与业务共享模型类型。</li>
 * </ul>
 *
 * <p>实现方：{@code ooder-pro} 的 {@code KnowledgeMapPortProvider}（{@code META-INF/services} 注册）。
 * 本接口零依赖（仅 JDK），由 {@code ooder-domain-spi} 模块承载。</p>
 */
public interface KnowledgeMapPort {

    /**
     * 构建 LLM 知识地图上下文（分层知识体系 + 当前上下文层级 + 检索优先级）。
     *
     * @param entryProfile 入口能力域（权威值，缺失回退 workMode）；可为 null
     * @param workMode     工作模式
     * @param currentStage 当前阶段
     * @param sceneGroupId 场景组
     * @return 知识地图文本；无实现/无内容/异常时返回 {@code null} 或空串
     */
    String buildKnowledgeMapContext(String entryProfile, String workMode, String currentStage, String sceneGroupId);

    /**
     * 把知识地图**追加**到已有 prompt 之后。
     *
     * @param prompt  已有提示语
     * @param context 上下文 Map；可为 null
     * @return 追加后的文本；**无实现或无内容时原样返回 prompt**（保证调用方零改动安全）
     */
    String appendKnowledgeMap(String prompt, Map<String, Object> context);
}
