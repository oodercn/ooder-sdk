package net.ooder.scene.autoconfigure;

import org.springframework.boot.context.properties.ConfigurationProperties;
import net.ooder.scene.SceneServiceLocator;
// T30: illegal upward import removed
// T30: illegal upward import removed

/**
 * Scene Engine 配置属性
 * <p>统一的配置入口，替代分散的 Properties 类</p>
 *
 * @author ooder Team
 * @since 2.3.1
 */
@ConfigurationProperties(prefix = "scene.engine")
public class SceneEngineProperties {

    /**
     * 对话服务配置
     */
    private ConversationProperties conversation = new ConversationProperties();

    /**
     * LLM 配置
     */
    private LlmProperties llm = new LlmProperties();

    /**
     * 知识库配置
     */
    private KnowledgeProperties knowledge = new KnowledgeProperties();

    /**
     * Skill 配置
     */
    private SkillProperties skill = new SkillProperties();

    /**
     * Failover 配置
     */
    private FailoverProperties failover = new FailoverProperties();

    /**
     * Agent Session 配置
     */
    private AgentSessionProperties agentSession = new AgentSessionProperties();

    /**
     * LLM 上下文配置
     */
    private LlmContextProperties llmContext = new LlmContextProperties();

    /**
     * NLP Pipeline 配置
     */
    private NlpPipelineProperties nlpPipeline = new NlpPipelineProperties();

    /**
     * WebSocket 认证配置
     */
    private WebSocketAuthProperties webSocketAuth = new WebSocketAuthProperties();

    /**
     * 设计稿读取器配置（Figma/蓝湖）
     */
    private DesignReaderProperties designReader = new DesignReaderProperties();

    /**
     * 验证步骤配置
     */
    private ValidationProperties validation = new ValidationProperties();

    /**
     * ★ 统一数据源配置（归一化后所有场景引擎组件使用同一数据库）
     * <p>默认与 spring.datasource 指向同一数据库文件，实现多库合一。</p>
     */
    private DatasourceProperties datasource = new DatasourceProperties();

    /**
     * ★ 统一数据源配置内部类
     */
    public static class DatasourceProperties {
        /**
         * JDBC 连接 URL
         * <p>默认: jdbc:sqlite:./data/studio-db/studio.db（统一数据库）</p>
         * <p>归一化后与 spring.datasource.url 指向同一数据库</p>
         */
        private String jdbcUrl = "jdbc:sqlite:./data/studio-db/studio.db";

        public String getJdbcUrl() { return jdbcUrl; }
        public void setJdbcUrl(String jdbcUrl) { this.jdbcUrl = jdbcUrl; }
    }

    public DatasourceProperties getDatasource() { return datasource; }
    public void setDatasource(DatasourceProperties datasource) { this.datasource = datasource; }

    // Getters and Setters
    public ConversationProperties getConversation() {
        return conversation;
    }

    public void setConversation(ConversationProperties conversation) {
        this.conversation = conversation;
    }

    public LlmProperties getLlm() {
        return llm;
    }

    public void setLlm(LlmProperties llm) {
        this.llm = llm;
    }

    public KnowledgeProperties getKnowledge() {
        return knowledge;
    }

    public void setKnowledge(KnowledgeProperties knowledge) {
        this.knowledge = knowledge;
    }

    public SkillProperties getSkill() {
        return skill;
    }

    public void setSkill(SkillProperties skill) {
        this.skill = skill;
    }

    public FailoverProperties getFailover() {
        return failover;
    }

    public void setFailover(FailoverProperties failover) {
        this.failover = failover;
    }

    public AgentSessionProperties getAgentSession() {
        return agentSession;
    }

    public void setAgentSession(AgentSessionProperties agentSession) {
        this.agentSession = agentSession;
    }

    public LlmContextProperties getLlmContext() {
        return llmContext;
    }

    public void setLlmContext(LlmContextProperties llmContext) {
        this.llmContext = llmContext;
    }

    public NlpPipelineProperties getNlpPipeline() {
        return nlpPipeline;
    }

    public void setNlpPipeline(NlpPipelineProperties nlpPipeline) {
        this.nlpPipeline = nlpPipeline;
    }

    public WebSocketAuthProperties getWebSocketAuth() {
        return webSocketAuth;
    }

    public void setWebSocketAuth(WebSocketAuthProperties webSocketAuth) {
        this.webSocketAuth = webSocketAuth;
    }

    public DesignReaderProperties getDesignReader() {
        return designReader;
    }

    public void setDesignReader(DesignReaderProperties designReader) {
        this.designReader = designReader;
    }

    public ValidationProperties getValidation() {
        return validation;
    }

    public void setValidation(ValidationProperties validation) {
        this.validation = validation;
    }

    /**
     * 对话服务配置
     */
    public static class ConversationProperties {
        private boolean enabled = true;
        private StorageProperties storage = new StorageProperties();
        private boolean autoLearn = false;
        private int maxHistory = 100;
        private AuditProperties audit = new AuditProperties();
        private KnowledgeUpdateProperties knowledge = new KnowledgeUpdateProperties();

        // Getters and Setters
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }

        public StorageProperties getStorage() { return storage; }
        public void setStorage(StorageProperties storage) { this.storage = storage; }

        public boolean isAutoLearn() { return autoLearn; }
        public void setAutoLearn(boolean autoLearn) { this.autoLearn = autoLearn; }

        public int getMaxHistory() { return maxHistory; }
        public void setMaxHistory(int maxHistory) { this.maxHistory = maxHistory; }

        public AuditProperties getAudit() { return audit; }
        public void setAudit(AuditProperties audit) { this.audit = audit; }

        public KnowledgeUpdateProperties getKnowledge() { return knowledge; }
        public void setKnowledge(KnowledgeUpdateProperties knowledge) { this.knowledge = knowledge; }
    }

    /**
     * 存储配置
     */
    public static class StorageProperties {
        private String type = "file";
        private String path = System.getProperty("user.home") + "/.ooder/data";
        private String configuredPath;

        public String getType() { return type; }
        public void setType(String type) { this.type = type; }

        public String getPath() {
            if (configuredPath != null && !configuredPath.isEmpty()) {
                return configuredPath;
            }
            return path;
        }
        public void setPath(String path) { this.path = path; }

        public String getConfiguredPath() { return configuredPath; }
        public void setConfiguredPath(String configuredPath) { this.configuredPath = configuredPath; }
    }

    /**
     * 审计配置
     */
    public static class AuditProperties {
        private boolean enabled = true;
        private boolean includeToolCalls = true;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }

        public boolean isIncludeToolCalls() { return includeToolCalls; }
        public void setIncludeToolCalls(boolean includeToolCalls) { this.includeToolCalls = includeToolCalls; }
    }

    /**
     * 知识更新配置
     */
    public static class KnowledgeUpdateProperties {
        private boolean autoUpdate = false;
        private int minContentLength = 50;

        public boolean isAutoUpdate() { return autoUpdate; }
        public void setAutoUpdate(boolean autoUpdate) { this.autoUpdate = autoUpdate; }

        public int getMinContentLength() { return minContentLength; }
        public void setMinContentLength(int minContentLength) { this.minContentLength = minContentLength; }
    }

    /**
     * LLM 配置
     */
    public static class LlmProperties {
        private String provider = "openai";
        private String apiKey;
        private String model = "gpt-4";
        private double temperature = 0.7;
        private int maxTokens = 2000;

        public String getProvider() { return provider; }
        public void setProvider(String provider) { this.provider = provider; }

        public String getApiKey() { return apiKey; }
        public void setApiKey(String apiKey) { this.apiKey = apiKey; }

        public String getModel() { return model; }
        public void setModel(String model) { this.model = model; }

        public double getTemperature() { return temperature; }
        public void setTemperature(double temperature) { this.temperature = temperature; }

        public int getMaxTokens() { return maxTokens; }
        public void setMaxTokens(int maxTokens) { this.maxTokens = maxTokens; }
    }

    /**
     * 知识库配置
     */
    public static class KnowledgeProperties {
        private VectorStoreProperties vectorStore = new VectorStoreProperties();
        private ChunkProperties chunk = new ChunkProperties();
        private PersistenceProperties persistence = new PersistenceProperties();

        public VectorStoreProperties getVectorStore() { return vectorStore; }
        public void setVectorStore(VectorStoreProperties vectorStore) { this.vectorStore = vectorStore; }

        public ChunkProperties getChunk() { return chunk; }
        public void setChunk(ChunkProperties chunk) { this.chunk = chunk; }

        public PersistenceProperties getPersistence() { return persistence; }
        public void setPersistence(PersistenceProperties persistence) { this.persistence = persistence; }
    }

    /**
     * 持久化配置
     */
    public static class PersistenceProperties {
        private String type = "json";
        private String basePath = System.getProperty("user.home") + "/.ooder/data/knowledge";
        private String configuredBasePath;
        private boolean autoSave = true;
        private long saveIntervalMs = 5000;

        public String getType() { return type; }
        public void setType(String type) { this.type = type; }

        public String getBasePath() {
            if (configuredBasePath != null && !configuredBasePath.isEmpty()) {
                return configuredBasePath;
            }
            return basePath;
        }
        public void setBasePath(String basePath) { this.basePath = basePath; }

        public String getConfiguredBasePath() { return configuredBasePath; }
        public void setConfiguredBasePath(String configuredBasePath) { this.configuredBasePath = configuredBasePath; }

        public boolean isAutoSave() { return autoSave; }
        public void setAutoSave(boolean autoSave) { this.autoSave = autoSave; }

        public long getSaveIntervalMs() { return saveIntervalMs; }
        public void setSaveIntervalMs(long saveIntervalMs) { this.saveIntervalMs = saveIntervalMs; }
    }

    /**
     * 向量存储配置
     */
    public static class VectorStoreProperties {
        private String type = "memory";
        private int dimension = 1536;
        private String metricType = "COSINE";

        private String milvusHost = "localhost";
        private int milvusPort = 19530;
        private String milvusDatabase = "default";
        private String milvusCollection = "knowledge_vectors";
        private String milvusToken;

        public String getType() { return type; }
        public void setType(String type) { this.type = type; }

        public int getDimension() { return dimension; }
        public void setDimension(int dimension) { this.dimension = dimension; }

        public String getMetricType() { return metricType; }
        public void setMetricType(String metricType) { this.metricType = metricType; }

        public String getMilvusHost() { return milvusHost; }
        public void setMilvusHost(String milvusHost) { this.milvusHost = milvusHost; }

        public int getMilvusPort() { return milvusPort; }
        public void setMilvusPort(int milvusPort) { this.milvusPort = milvusPort; }

        public String getMilvusDatabase() { return milvusDatabase; }
        public void setMilvusDatabase(String milvusDatabase) { this.milvusDatabase = milvusDatabase; }

        public String getMilvusCollection() { return milvusCollection; }
        public void setMilvusCollection(String milvusCollection) { this.milvusCollection = milvusCollection; }

        public String getMilvusToken() { return milvusToken; }
        public void setMilvusToken(String milvusToken) { this.milvusToken = milvusToken; }
    }

    /**
     * 分块配置
     */
    public static class ChunkProperties {
        private int size = 500;
        private int overlap = 50;

        public int getSize() { return size; }
        public void setSize(int size) { this.size = size; }

        public int getOverlap() { return overlap; }
        public void setOverlap(int overlap) { this.overlap = overlap; }
    }

    /**
     * Skill 配置
     */
    public static class SkillProperties {
        private boolean enabled = true;
        private boolean autoRegister = true;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }

        public boolean isAutoRegister() { return autoRegister; }
        public void setAutoRegister(boolean autoRegister) { this.autoRegister = autoRegister; }
    }

    /**
     * Failover 配置 — 替代 FailoverManagerImpl 中的硬编码
     */
    public static class FailoverProperties {
        /** Agent 超时时间（毫秒），默认 60000 */
        private long timeoutMs = 60_000L;
        /** 心跳检查间隔（毫秒），默认 10000 */
        private long checkIntervalMs = 10_000L;

        public long getTimeoutMs() { return timeoutMs; }
        public void setTimeoutMs(long timeoutMs) { this.timeoutMs = timeoutMs; }

        public long getCheckIntervalMs() { return checkIntervalMs; }
        public void setCheckIntervalMs(long checkIntervalMs) { this.checkIntervalMs = checkIntervalMs; }
    }

    /**
     * Agent Session 配置 — 替代 AgentSessionManagerImpl 中的硬编码
     */
    public static class AgentSessionProperties {
        /** Session 超时时间（毫秒），默认 1800000 (30分钟) */
        private long sessionTimeoutMs = 30 * 60 * 1000L;

        public long getSessionTimeoutMs() { return sessionTimeoutMs; }
        public void setSessionTimeoutMs(long sessionTimeoutMs) { this.sessionTimeoutMs = sessionTimeoutMs; }
    }

    /**
     * LLM 上下文配置 — 替代 LlmContextRegistry/SceneContextInitializerImpl 中的硬编码
     */
    public static class LlmContextProperties {
        /** 上下文默认 TTL（毫秒），默认 1800000 (30分钟) */
        private long defaultTtlMs = 30 * 60 * 1000L;
        /** 上下文默认空闲超时（毫秒），默认 600000 (10分钟) */
        private long defaultIdleTimeoutMs = 10 * 60 * 1000L;

        public long getDefaultTtlMs() { return defaultTtlMs; }
        public void setDefaultTtlMs(long defaultTtlMs) { this.defaultTtlMs = defaultTtlMs; }

        public long getDefaultIdleTimeoutMs() { return defaultIdleTimeoutMs; }
        public void setDefaultIdleTimeoutMs(long defaultIdleTimeoutMs) { this.defaultIdleTimeoutMs = defaultIdleTimeoutMs; }
    }

    /**
     * NLP Pipeline 配置 — 替代 NlpPipeline 中的硬编码
     */
    public static class NlpPipelineProperties {
        /** 并行分组超时时间（毫秒），默认 120000 (2分钟) */
        private long parallelGroupTimeoutMs = 120_000L;
        /** 最大验证循环次数，默认 3 */
        private int maxValidationLoops = 3;

        public long getParallelGroupTimeoutMs() { return parallelGroupTimeoutMs; }
        public void setParallelGroupTimeoutMs(long parallelGroupTimeoutMs) { this.parallelGroupTimeoutMs = parallelGroupTimeoutMs; }

        public int getMaxValidationLoops() { return maxValidationLoops; }
        public void setMaxValidationLoops(int maxValidationLoops) { this.maxValidationLoops = maxValidationLoops; }
    }

    /**
     * WebSocket 认证配置 — 替代 WebSocketAuthServiceImpl 中的硬编码
     */
    public static class WebSocketAuthProperties {
        /** 每用户最大连接数，默认 5 */
        private int maxConnectionsPerUser = 5;
        /** 每场景组最大连接数，默认 100 */
        private int maxConnectionsPerScene = 100;
        /** 空闲超时（毫秒），默认 300000 (5分钟) */
        private long idleTimeoutMs = 300_000L;
        /** Token 默认过期时间（毫秒），默认 3600000 (1小时) */
        private long tokenExpirationMs = 3_600_000L;

        public int getMaxConnectionsPerUser() { return maxConnectionsPerUser; }
        public void setMaxConnectionsPerUser(int maxConnectionsPerUser) { this.maxConnectionsPerUser = maxConnectionsPerUser; }

        public int getMaxConnectionsPerScene() { return maxConnectionsPerScene; }
        public void setMaxConnectionsPerScene(int maxConnectionsPerScene) { this.maxConnectionsPerScene = maxConnectionsPerScene; }

        public long getIdleTimeoutMs() { return idleTimeoutMs; }
        public void setIdleTimeoutMs(long idleTimeoutMs) { this.idleTimeoutMs = idleTimeoutMs; }

        public long getTokenExpirationMs() { return tokenExpirationMs; }
        public void setTokenExpirationMs(long tokenExpirationMs) { this.tokenExpirationMs = tokenExpirationMs; }
    }

    /**
     * 设计稿读取器配置（Figma/蓝湖） — 替代硬编码超时
     */
    public static class DesignReaderProperties {
        /** HTTP 连接超时（毫秒），默认 15000 */
        private int connectTimeoutMs = 15_000;
        /** HTTP 读取超时（毫秒），默认 60000 */
        private int readTimeoutMs = 60_000;

        public int getConnectTimeoutMs() { return connectTimeoutMs; }
        public void setConnectTimeoutMs(int connectTimeoutMs) { this.connectTimeoutMs = connectTimeoutMs; }

        public int getReadTimeoutMs() { return readTimeoutMs; }
        public void setReadTimeoutMs(int readTimeoutMs) { this.readTimeoutMs = readTimeoutMs; }
    }

    /**
     * 验证步骤配置 — 替代 ClsValidationStep/CrudValidationStep 中的硬编码
     */
    public static class ValidationProperties {
        /** CLS 校验最大 LLM 重试次数，默认 1 */
        private int clsMaxLlmRetry = 1;
        /** CRUD 校验最大重试次数，默认 3 */
        private int crudMaxRetry = 3;

        public int getClsMaxLlmRetry() { return clsMaxLlmRetry; }
        public void setClsMaxLlmRetry(int clsMaxLlmRetry) { this.clsMaxLlmRetry = clsMaxLlmRetry; }

        public int getCrudMaxRetry() { return crudMaxRetry; }
        public void setCrudMaxRetry(int crudMaxRetry) { this.crudMaxRetry = crudMaxRetry; }
    }
}
