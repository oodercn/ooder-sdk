package net.ooder.scene.flow.internal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

import net.ooder.scene.llm.config.SceneLlmConfigManager;

/**
 * ★ LLM Provider 委托工厂 — 阶段8重构(2026-07-25) 从 {@code SkillFlowEngine.resolveLlmProvider()} 抽取。
 *
 * <p>承担 SPI {@link net.ooder.scene.spi.LlmProvider} 的解析职责：</p>
 * <ul>
 *   <li>优先使用注入的 {@link net.ooder.sdk.llm.service.UnifiedLlmService}，
 *       包装为 {@link UnifiedLlmServiceSpiAdapter}（UnifiedLlmService → SPI LlmProvider 适配器）。</li>
 *   <li>当 UnifiedLlmService 不可用时，返回不可用的 Provider 占位实现，
 *       保证调用方拿到非 null 引用，避免 NPE。</li>
 * </ul>
 *
 * <p><b>重构动机：</b>原 {@code SkillFlowEngine.resolveLlmProvider()} 方法 + 内部静态类
 * {@code UnifiedLlmServiceSpiAdapter} 集中承载 LLM 适配逻辑，与流程引擎主职责无关。
 * 抽取为独立 {@code @Component} 后，SkillFlowEngine 仅保留委托入口
 * {@code resolveLlmProvider()} → {@code llmDelegateFactory.resolveLlmProvider()}，
 * 便于后续替换/测试 LLM 适配层。方法签名与行为保持不变。</p>
 *
 * <p><b>注意：</b>存在两个LlmProvider接口：</p>
 * <ul>
 *   <li>{@link net.ooder.scene.spi.LlmProvider} — SPI接口，LlmAgentDelegateImpl使用（本工厂产出）</li>
 *   <li>{@link net.ooder.scene.skill.llm.LlmProvider} — Skill框架接口，LlmServiceBridge实现（无关）</li>
 * </ul>
 */
@Component
public class LlmDelegateFactory {

    private static final Logger log = LoggerFactory.getLogger(LlmDelegateFactory.class);

    /** ★ 统一LLM服务 - 注入用于创建LlmProvider适配器 */
    @Autowired(required = false)
    private net.ooder.sdk.llm.service.UnifiedLlmService unifiedLlmService;

    /** ★ 2026-09-07 W3-3 接线（spec）：统一 LLM 配置管理器，供适配器按领域/分类/场景组解析中间层覆盖 */
    @Autowired(required = false)
    private SceneLlmConfigManager llmConfigManager;

    /**
     * ★ 解析LlmProvider — 从注入的UnifiedLlmService创建SPI适配器
     *
     * <p>注意：存在两个LlmProvider接口：</p>
     * <ul>
     *   <li>{@link net.ooder.scene.spi.LlmProvider} — SPI接口，LlmAgentDelegateImpl使用</li>
     *   <li>{@link net.ooder.scene.skill.llm.LlmProvider} — Skill框架接口，LlmServiceBridge实现</li>
     * </ul>
     * <p>此方法创建一个适配器，将UnifiedLlmService包装为net.ooder.scene.spi.LlmProvider</p>
     */
    public net.ooder.scene.spi.LlmProvider resolveLlmProvider() {
        // ★ 优先使用注入的UnifiedLlmService
        if (unifiedLlmService != null && unifiedLlmService.isAvailable()) {
            log.info("[LlmDelegateFactory] resolveLlmProvider: 使用UnifiedLlmService创建SPI适配器, model={}",
                unifiedLlmService.getActiveModel());
            return new UnifiedLlmServiceSpiAdapter(unifiedLlmService, llmConfigManager);
        }
        log.warn("[LlmDelegateFactory] resolveLlmProvider: UnifiedLlmService不可用，返回unavailable provider");
        // 返回不可用的Provider
        return new net.ooder.scene.spi.LlmProvider() {
            @Override public String chat(String p, Map<String, Object> m) { return null; }
            @Override public java.util.concurrent.CompletableFuture<String> chatAsync(String p, Map<String, Object> m) { return java.util.concurrent.CompletableFuture.completedFuture(null); }
            @Override public void chatStream(String p, Map<String, Object> m, StreamCallback c) { c.onError(new RuntimeException("LLM不可用")); }
            @Override public String chatWithContext(String p, List<Map<String, String>> ctx, Map<String, Object> m) { return null; }
            @Override public String getModelName() { return "unavailable"; }
            @Override public String getProviderType() { return "none"; }
            @Override public boolean isAvailable() { return false; }
        };
    }
}
