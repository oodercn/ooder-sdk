package net.ooder.scene.autoconfigure;

import net.ooder.sdk.llm.service.UnifiedLlmService;
import net.ooder.scene.agent.persistence.JsonMessagePersistence;
import net.ooder.scene.agent.persistence.MessagePersistence;
import net.ooder.scene.core.context.persistence.VfsFileStore;
import net.ooder.scene.skill.conversation.ConversationService;
import net.ooder.scene.skill.conversation.impl.ConversationServiceImpl;
import net.ooder.scene.skill.conversation.storage.ConversationStorageService;
import net.ooder.scene.skill.conversation.storage.impl.FileConversationStorageService;
import net.ooder.scene.skill.knowledge.*;
import net.ooder.scene.skill.knowledge.governance.FeedbackKbBridge;
import net.ooder.scene.skill.knowledge.governance.FlowKnowledgeRefiner;
import net.ooder.scene.skill.knowledge.governance.KbGovernanceStore;
import net.ooder.scene.skill.knowledge.governance.KbGovernanceStoreFactory;
import net.ooder.scene.skill.knowledge.governance.KnowledgeCandidateService;
import net.ooder.scene.skill.knowledge.governance.KnowledgeCandidateServiceImpl;
import net.ooder.scene.skill.knowledge.governance.KnowledgeEvalService;
import net.ooder.scene.skill.knowledge.governance.KnowledgeEvalServiceImpl;
import net.ooder.scene.skill.knowledge.governance.KnowledgeGapService;
import net.ooder.scene.skill.knowledge.governance.KnowledgeGapServiceImpl;
import net.ooder.scene.skill.knowledge.governance.KnowledgeSearchService;
import net.ooder.scene.skill.knowledge.governance.KnowledgeSearchServiceImpl;
import net.ooder.scene.skill.knowledge.impl.*;
import net.ooder.scene.skill.knowledge.persistence.KnowledgeRepository;
import net.ooder.scene.skill.vector.SceneEmbeddingService;
import net.ooder.scene.skill.vector.VectorStore;
import net.ooder.scene.skill.rag.RagApi;
import net.ooder.scene.skill.tool.ToolOrchestrator;
import net.ooder.scene.skill.tool.ToolRegistry;
import net.ooder.scene.skill.tool.impl.ToolOrchestratorImpl;
import net.ooder.scene.skill.tool.impl.ToolRegistryImpl;
import net.ooder.scene.skill.SkillControllerFactory;
import net.ooder.scene.spi.SceneServices;
import net.ooder.scene.spi.SceneServiceFactory;
import net.ooder.scene.spi.impl.DefaultSceneServiceFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;

/**
 * Scene Engine 自动配置类
 * <p>将 SE 核心服务暴露为 Spring Bean，供 Skill 插件使用</p>
 * <p>SE 只提供接口和扩展点，具体实现由 Skill 插件提供</p>
 *
 * <p>默认禁用，需要通过配置显式启用：</p>
 * <pre>
 * scene.engine.enabled: true
 * </pre>
 *
 * @author ooder Team
 * @since 2.3.1
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "scene.engine.enabled", havingValue = "true", matchIfMissing = false)
@EnableConfigurationProperties(SceneEngineProperties.class)
public class SceneEngineAutoConfiguration {

    // 服务字段，用于 @PostConstruct 方法
    private ConversationStorageService storageService;
    private ConversationService conversationService;
    private KnowledgeBaseService knowledgeService;
    private TerminologyService terminologyService;
    private InteractionFeedbackService interactionFeedbackService;
    private ToolRegistry toolRegistry;
    private ToolOrchestrator toolOrchestrator;
    private KbGovernanceStore governanceStore;

    /** 容器引用：用于 @PostConstruct 阶段兜底解析 Bean（见 resolveKnowledgeServiceForFactory）。 */
    @Autowired(required = false)
    private org.springframework.context.ApplicationContext applicationContext;

    private static final Logger log = LoggerFactory.getLogger(SceneEngineAutoConfiguration.class);

    /**
     * 对话存储服务
     * <p>SE 提供默认的文件存储实现</p>
     */
    @Bean
    @ConditionalOnMissingBean(ConversationStorageService.class)
    public ConversationStorageService conversationStorageService(SceneEngineProperties properties) {
        this.storageService = new FileConversationStorageService(properties.getConversation().getStorage().getPath());
        return this.storageService;
    }

    /**
     * 工具注册表
     * <p>SE 提供默认实现</p>
     */
    @Bean
    @ConditionalOnMissingBean(ToolRegistry.class)
    public ToolRegistry toolRegistry() {
        this.toolRegistry = new ToolRegistryImpl();
        // ★ KB-2(2026-09-11): 注册内置知识卡片工具 —— 此前 KnowledgeCardTool 全仓零实例化（死代码）。
        //   默认走 classpath 缓存种子；宿主（studio）可另行注册 DB+VFS 权威源版本覆盖同名工具。
        try {
            this.toolRegistry.register(new net.ooder.scene.skill.tool.builtin.KnowledgeCardTool());
        } catch (Exception e) {
            log.warn("[SceneEngine] 注册 knowledge_cards 工具失败: {}", e.getMessage());
        }
        return this.toolRegistry;
    }

    /**
     * 默认 LLM 服务
     * <p>当没有实际的 LlmService 实现时，提供空实现</p>
     * <p>避免因缺少 LlmService Bean 导致启动失败</p>
     */
    @Bean
    @ConditionalOnMissingBean(UnifiedLlmService.class)
    public UnifiedLlmService defaultLlmService() {
        return new net.ooder.sdk.llm.service.impl.UnifiedLlmServiceImpl(
                new net.ooder.sdk.llm.config.LlmSdkConfig());
    }

    /**
     * 工具编排器
     * <p>SE 提供默认实现</p>
     */
    @Bean
    @ConditionalOnMissingBean(ToolOrchestrator.class)
    public ToolOrchestrator toolOrchestrator(ToolRegistry toolRegistry) {
        this.toolOrchestrator = new ToolOrchestratorImpl(toolRegistry);
        return this.toolOrchestrator;
    }

    /**
     * 知识治理存储（候选池 / 知识缺口 / 评测运行 / 检索命中日志）。
     *
     * <p>★ T1-1(2026-09-14)：与 KB 主存储解耦 —— 独立 Bean，不受
     * {@code scene.knowledge.persistence.enabled} 开关影响，保证「审核闸门 / 缺口 / 评测 / 反馈」
     * 四类治理数据始终可持久化。</p>
     *
     * <p>路径解析：显式覆盖项 {@link KbGovernanceStoreFactory#PATH_PROPERTY} 优先；
     * 否则取 KB 持久化 basePath 下的 {@code governance/} 子目录（同根便于统一备份）。</p>
     */
    @Bean
    @ConditionalOnMissingBean(KbGovernanceStore.class)
    public KbGovernanceStore kbGovernanceStore(SceneEngineProperties properties) {
        String basePath = resolveGovernanceBasePath(properties);
        KbGovernanceStoreFactory.configure(basePath);
        this.governanceStore = KbGovernanceStoreFactory.getStore();
        log.info("[SceneEngineAutoConfiguration] 知识治理存储已就绪: path={}", basePath);
        return this.governanceStore;
    }

    /** 解析治理数据根目录：显式覆盖项 > KB 持久化 basePath/governance > 同根默认值。 */
    private String resolveGovernanceBasePath(SceneEngineProperties properties) {
        String explicit = System.getProperty(KbGovernanceStoreFactory.PATH_PROPERTY);
        if (explicit == null || explicit.trim().isEmpty()) {
            explicit = System.getenv(KbGovernanceStoreFactory.PATH_PROPERTY);
        }
        if (explicit != null && !explicit.trim().isEmpty()) {
            return explicit.trim();
        }
        String kbBasePath = properties != null && properties.getKnowledge() != null
                && properties.getKnowledge().getPersistence() != null
                ? properties.getKnowledge().getPersistence().getBasePath() : null;
        if (kbBasePath != null && !kbBasePath.trim().isEmpty()) {
            return kbBasePath.trim() + "/governance";
        }
        return KbGovernanceStoreFactory.resolveBasePath();
    }

    /**
     * 文档分块器（KB 文档入库的前置依赖）。
     */
    @Bean
    @ConditionalOnMissingBean(DocumentChunker.class)
    public DocumentChunker documentChunker() {
        return new FixedSizeDocumentChunker();
    }

    /**
     * 知识库管理服务（KB 中枢核心）。
     *
     * <p>★ T1-3(2026-09-14)：此前全仓**无该 Bean 定义** → {@code SceneServices.getKnowledgeService()} 恒为 null，
     * 控制台 KB 页、/api/v1/knowledge/{kbId}/documents 与 GuideTrainingKnowledgeInitializer 全部空转
     * （启动日志实证：{@code [GuideTrainingKnowledge] KnowledgeBaseService not available, skip init}）。此处补齐装配。</p>
     *
     * <p>各依赖按可用性降级（不因缺依赖导致启动失败）：</p>
     * <ul>
     *   <li>{@code KnowledgeRepository} —— 仅在 {@code scene.knowledge.persistence.enabled=true} 时存在；
     *       缺失则服务可用但不落盘（与既有实现 {@code if (repository != null)} 语义一致）</li>
     *   <li>{@code SceneEmbeddingService} / {@code VectorStore} —— 由向量存储配置或宿主提供</li>
     * </ul>
     */
    @Bean
    @ConditionalOnMissingBean(KnowledgeBaseService.class)
    public KnowledgeBaseService knowledgeBaseService(
            org.springframework.beans.factory.ObjectProvider<KnowledgeRepository> repositoryProvider,
            DocumentChunker documentChunker,
            org.springframework.beans.factory.ObjectProvider<SceneEmbeddingService> embeddingProvider,
            org.springframework.beans.factory.ObjectProvider<VectorStore> vectorStoreProvider,
            @org.springframework.beans.factory.annotation.Value("${ooder.knowledge.search.mock-threshold:0.01}")
            float mockSearchThreshold,
            @org.springframework.beans.factory.annotation.Value("${ooder.knowledge.search.vector-weight:0.6}")
            float vectorWeight,
            @org.springframework.beans.factory.annotation.Value("${ooder.knowledge.search.keyword-weight:0.4}")
            float keywordWeight,
            @org.springframework.beans.factory.annotation.Value("${ooder.knowledge.search.rrf-k:60}")
            int rrfK,
            @org.springframework.beans.factory.annotation.Value("${ooder.knowledge.search.candidate-topk:20}")
            int candidateTopK,
            @org.springframework.beans.factory.annotation.Value("${ooder.knowledge.search.hybrid-enabled:true}")
            boolean hybridEnabled) {
        KnowledgeRepository repository = repositoryProvider.getIfAvailable();
        SceneEmbeddingService embeddingService = embeddingProvider.getIfAvailable();
        VectorStore vectorStore = vectorStoreProvider.getIfAvailable();
        KnowledgeBaseServiceImpl impl = new KnowledgeBaseServiceImpl(repository, documentChunker, embeddingService, vectorStore);
        // ★ 2026-09-26：Mock 嵌入下放松相似度阈值（否则默认 0.7 会把 0.0x 量纲的真实命中全部滤掉）。
        impl.setMockSearchThreshold(mockSearchThreshold);
        // ★ P0(2026-11-02)：关键词通道 + 加权 RRF（默认 0.6/0.4/60/20）。
        impl.setHybridParams(vectorWeight, keywordWeight, rrfK, candidateTopK, hybridEnabled);
        this.knowledgeService = impl;
        log.info("[SceneEngineAutoConfiguration] KnowledgeBaseService 已装配: repository={}, embedding={}, vectorStore={}",
                repository != null ? repository.getStorageType() : "none(未启用持久化)",
                embeddingService != null ? embeddingService.getClass().getSimpleName() : "none",
                vectorStore != null ? vectorStore.getClass().getSimpleName() : "none");
        return this.knowledgeService;
    }

    /**
     * 知识候选池状态机服务（★ T1-2：审核闸门）。
     *
     * <p>依赖治理存储（必需）+ 知识库服务（可选：决定能否语义去重与发布）。</p>
     */
    @Bean
    @ConditionalOnMissingBean(KnowledgeCandidateService.class)
    public KnowledgeCandidateService knowledgeCandidateService(
            KbGovernanceStore governanceStore,
            org.springframework.beans.factory.ObjectProvider<KnowledgeBaseService> kbServiceProvider) {
        KnowledgeBaseService kbService = kbServiceProvider.getIfAvailable();
        KnowledgeCandidateService service = new KnowledgeCandidateServiceImpl(governanceStore, kbService);
        log.info("[SceneEngineAutoConfiguration] KnowledgeCandidateService 已装配: 知识库服务={}",
                kbService != null ? "可用" : "不可用（去重/发布将留痕或抛错）");
        return service;
    }

    /**
     * 知识缺口服务（★ T1-3：缺口登记/聚合/状态流转，T2-2 自动缺口联动的落点）。
     */
    @Bean
    @ConditionalOnMissingBean(KnowledgeGapService.class)
    public KnowledgeGapService knowledgeGapService(KbGovernanceStore governanceStore) {
        return new KnowledgeGapServiceImpl(governanceStore);
    }

    /**
     * 知识检索服务（★ T1-3：统一检索 + 命中日志，T4-2 反馈调分的数据基础）。
     */
    @Bean
    @ConditionalOnMissingBean(KnowledgeSearchService.class)
    public KnowledgeSearchService knowledgeSearchService(
            KbGovernanceStore governanceStore,
            org.springframework.beans.factory.ObjectProvider<KnowledgeBaseService> kbServiceProvider) {
        return new KnowledgeSearchServiceImpl(governanceStore, kbServiceProvider.getIfAvailable());
    }

    /**
     * 知识库评测服务（★ T4-1：hitRate@1/@3 报告 + 低分文档标记 + 缺口登记）。
     *
     * <p>知识库服务缺失时仍装配（运行时 {@code run} 明确置 FAILED 并写明原因），
     * 避免"评测静默通过"的假象。</p>
     */
    @Bean
    @ConditionalOnMissingBean(KnowledgeEvalService.class)
    public KnowledgeEvalService knowledgeEvalService(
            KbGovernanceStore governanceStore,
            org.springframework.beans.factory.ObjectProvider<KnowledgeBaseService> kbServiceProvider,
            org.springframework.beans.factory.ObjectProvider<KnowledgeGapService> gapServiceProvider) {
        return new KnowledgeEvalServiceImpl(governanceStore, kbServiceProvider.getIfAvailable(),
                gapServiceProvider.getIfAvailable());
    }

    /**
     * ★ T4-2(2026-09-15)：反馈 → 质量分桥接（chat 点赞/点踩回写 KbHitLog 命中文档）。
     *
     * <p>知识库/候选服务缺失时仍装配：桥接侧把「未回写」的原因写进 outcome.notes，
     * 避免反馈静默丢失。</p>
     */
    @Bean
    @ConditionalOnMissingBean(FeedbackKbBridge.class)
    public FeedbackKbBridge feedbackKbBridge(
            KbGovernanceStore governanceStore,
            org.springframework.beans.factory.ObjectProvider<KnowledgeBaseService> kbServiceProvider,
            org.springframework.beans.factory.ObjectProvider<KnowledgeCandidateService> candidateServiceProvider) {
        return new FeedbackKbBridge(governanceStore, kbServiceProvider.getIfAvailable(),
                candidateServiceProvider.getIfAvailable());
    }

    /**
     * ★ T5(2026-09-15)：飞轮回流知识提炼器（流程归档出口分流 → flow_archive 候选）。
     *
     * <p>LLM 缺失时仍装配：提炼器按「LLM 不可用」留痕跳过，不产候选也不静默。</p>
     */
    @Bean
    @ConditionalOnMissingBean(FlowKnowledgeRefiner.class)
    public FlowKnowledgeRefiner flowKnowledgeRefiner(
            KbGovernanceStore governanceStore,
            org.springframework.beans.factory.ObjectProvider<KnowledgeCandidateService> candidateServiceProvider,
            org.springframework.beans.factory.ObjectProvider<UnifiedLlmService> llmServiceProvider) {
        return new FlowKnowledgeRefiner(governanceStore, candidateServiceProvider.getIfAvailable(),
                llmServiceProvider.getIfAvailable());
    }

    /**
     * 术语服务
     * <p>SE 提供默认实现</p>
     */
    @Bean
    @ConditionalOnMissingBean(TerminologyService.class)
    public TerminologyService terminologyService() {
        this.terminologyService = new TerminologyServiceImpl();
        return this.terminologyService;
    }

    /**
     * 对话服务
     * <p>只有在 LlmService Bean 存在时才创建</p>
     * <p>LlmService 由 skill-llm 插件提供</p>
     */
    @Bean
    @ConditionalOnBean(UnifiedLlmService.class)
    @ConditionalOnMissingBean(ConversationService.class)
    public ConversationService conversationService(
            UnifiedLlmService llmService,
            ConversationStorageService storageService,
            ToolRegistry toolRegistry,
            ToolOrchestrator toolOrchestrator,
            @org.springframework.beans.factory.annotation.Autowired(required = false)
            net.ooder.scene.spi.SceneDataEngine dataEngine) {

        ConversationServiceImpl service = new ConversationServiceImpl(
                null,  // knowledgeBaseService - 可选
                null,  // ragPipeline - 可选
                toolRegistry,
                toolOrchestrator,
                llmService,
                null,  // auditService - 可选
                storageService,
                null   // feedbackService - 可选
        );
        // ★ 解耦方案1(2026-07-25): 注入 SceneDataEngine SPI — 通过引擎层统一管理对话历史。
        // 实现方仍为 ooder-pro 的 EngineSpringBridge 暴露的 DBDataEngine Spring Bean
        // （DBDataEngine 同时 implements DataEngine 与 SceneDataEngine，0 行为实现改动）。
        if (dataEngine != null) {
            service.setDataEngine(dataEngine);
        }
        this.conversationService = service;
        return service;
    }

    /**
     * 交互反馈服务
     * <p>只有在 ConversationService Bean 存在时才创建</p>
     */
    @Bean
    @ConditionalOnBean(ConversationService.class)
    @ConditionalOnMissingBean(InteractionFeedbackService.class)
    public InteractionFeedbackService interactionFeedbackService(
            TerminologyService terminologyService,
            ConversationService conversationService,
            @org.springframework.beans.factory.annotation.Value("${scene.engine.vfs.feedback.enabled:false}") boolean vfsEnabled) {
        this.interactionFeedbackService = new InteractionFeedbackServiceImpl(
                null,  // knowledgeBaseService - 可选
                terminologyService,
                conversationService
        );
        if (vfsEnabled) {
            ((InteractionFeedbackServiceImpl) this.interactionFeedbackService).setFeedbackStore(
                new VfsFileStore("~/.ooder/feedback", "feedback", "system", true));
            log.info("[SceneEngineAutoConfiguration] 反馈记录已启用 VFS 存储 (feedback 私有盘)");
        }
        return this.interactionFeedbackService;
    }

    /**
     * 消息持久化（修复空桩：此前 MessagePersistence 接口被 SecureAgentMessageBus/MessageQueueServiceImpl
     * 注入但无 Bean 注册，导致消息持久化静默失效）。注册 JsonMessagePersistence 使其真实可用。
     */
    @Bean
    @ConditionalOnMissingBean(MessagePersistence.class)
    public MessagePersistence messagePersistence() {
        log.info("[SceneEngineAutoConfiguration] 注册 MessagePersistence (JsonMessagePersistence)，修复消息持久化空桩");
        JsonMessagePersistence persistence = new JsonMessagePersistence();
        try {
            persistence.init();
        } catch (Exception e) {
            log.warn("[SceneEngineAutoConfiguration] JsonMessagePersistence 初始化失败: {}", e.getMessage());
        }
        return persistence;
    }

    /**
     * 初始化 SceneServices 静态入口
     * <p>在 SE 启动时初始化，供 Skill 插件使用</p>
     */
    @PostConstruct
    public void initSceneServices() {
        SceneServiceFactory factory = new DefaultSceneServiceFactory(
                storageService,
                conversationService,
                resolveKnowledgeServiceForFactory(),
                terminologyService,
                interactionFeedbackService,
                toolRegistry,
                toolOrchestrator
        );

        SceneServices.setFactory(factory);

        // 初始化 SkillControllerFactory
        SkillControllerFactory.initialize();
    }

    /**
     * 组装 {@code SceneServices} 时解析 {@link KnowledgeBaseService}。
     *
     * <p>Bean 方法赋值（{@link #knowledgeBaseService}）与 {@code @PostConstruct} 的相对时序不受保证，
     * 故字段为空时回退容器查找，避免 {@code SceneServices.getKnowledgeService()} 静默为 null。</p>
     */
    private KnowledgeBaseService resolveKnowledgeServiceForFactory() {
        if (knowledgeService != null) {
            return knowledgeService;
        }
        if (applicationContext != null) {
            try {
                knowledgeService = applicationContext.getBeanProvider(KnowledgeBaseService.class).getIfAvailable();
            } catch (Exception e) {
                log.warn("[SceneEngineAutoConfiguration] KnowledgeBaseService 容器查找失败: {}", e.getMessage());
            }
        }
        if (knowledgeService == null) {
            log.warn("[SceneEngineAutoConfiguration] KnowledgeBaseService 缺失 → "
                    + "SceneServices.getKnowledgeService() 将返回 null（控制台 KB 页与候选发布不可用）");
        }
        return knowledgeService;
    }

    /**
     * 关闭知识治理存储（flush 未落盘数据）。
     */
    @PreDestroy
    public void destroy() {
        if (governanceStore != null) {
            try {
                governanceStore.close();
            } catch (Exception e) {
                log.warn("[SceneEngineAutoConfiguration] 关闭知识治理存储失败: {}", e.getMessage());
            }
        }
        KbGovernanceStoreFactory.reset();
    }

}
