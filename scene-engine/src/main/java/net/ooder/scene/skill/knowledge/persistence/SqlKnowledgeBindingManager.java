package net.ooder.scene.skill.knowledge.persistence;

import net.ooder.scene.autoconfigure.SceneEngineProperties;
import net.ooder.scene.core.SceneEngineUnavailableException;
import net.ooder.scene.skill.knowledge.KnowledgeBinding;
import net.ooder.scene.skill.knowledge.KnowledgeBindingManager;
import net.ooder.scene.skill.knowledge.KnowledgeChunk;
import net.ooder.scene.skill.knowledge.KnowledgeTierKeys;
import net.ooder.scene.skill.vector.SceneEmbeddingService;
import net.ooder.scene.skill.vector.SearchResult;
import net.ooder.scene.skill.vector.VectorStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.sql.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * SQL 知识库绑定管理器实现
 *
 * <p>基于 SQLite/MySQL 的知识库绑定持久化存储，支持完整的绑定管理和知识检索。</p>
 *
 * <p><b>版本历史：</b></p>
 * <ul>
 *   <li>3.0.1 - 实现 searchKnowledge 和 crossLayerSearch 向量检索</li>
 *   <li>3.2.0 - 迁移到 net.ooder.scene.skill.knowledge.persistence 包</li>
 *   <li>统一使用 KnowledgeBinding 实体类</li>
 * </ul>
 *
 * <p>支持数据库：</p>
 * <ul>
 *   <li>SQLite: jdbc:sqlite:/path/to/scene.db</li>
 *   <li>MySQL: jdbc:mysql://host:3306/scene_db</li>
 *   <li>H2: jdbc:h2:mem:testdb</li>
 * </ul>
 *
 * @author ooder
 * @version 3.0.1
 * @since 3.1.0
 */
@Component
@ConditionalOnProperty(prefix = "scene.engine.knowledge", name = "storage.type", havingValue = "sql", matchIfMissing = true)
public class SqlKnowledgeBindingManager implements KnowledgeBindingManager {

    private static final Logger log = LoggerFactory.getLogger(SqlKnowledgeBindingManager.class);

    private static final String CREATE_BINDING_TABLE =
        "CREATE TABLE IF NOT EXISTS knowledge_bindings (" +
        "binding_id VARCHAR(255) PRIMARY KEY, " +
        "scene_group_id VARCHAR(255) NOT NULL, " +
        "knowledge_base_id VARCHAR(255) NOT NULL, " +
        "knowledge_base_name VARCHAR(500), " +
        "layer VARCHAR(50), " +
        "priority INTEGER DEFAULT 0, " +
        "bind_time BIGINT, " +
        "bound_by VARCHAR(255), " +
        "status VARCHAR(50), " +
        "config TEXT, " +
        "domain VARCHAR(255), " +
        "classification VARCHAR(255), " +
        "UNIQUE(scene_group_id, knowledge_base_id)" +
        ")";

    private static final String CREATE_INDEXES =
        "CREATE INDEX IF NOT EXISTS idx_kb_scene_group ON knowledge_bindings(scene_group_id);" +
        "CREATE INDEX IF NOT EXISTS idx_kb_kb_id ON knowledge_bindings(knowledge_base_id);" +
        "CREATE INDEX IF NOT EXISTS idx_kb_priority ON knowledge_bindings(priority);" +
        "CREATE INDEX IF NOT EXISTS idx_kb_layer ON knowledge_bindings(layer);" +
        "CREATE INDEX IF NOT EXISTS idx_kb_status ON knowledge_bindings(status);" +
        "CREATE INDEX IF NOT EXISTS idx_kb_domain ON knowledge_bindings(domain);" +
        "CREATE INDEX IF NOT EXISTS idx_kb_classification ON knowledge_bindings(classification)";

    /** ★ W2-3：迁移逻辑 — 为旧表补充 domain/classification 列（SQLite/MySQL/H2 兼容，列存在时忽略） */
    private static final String ALTER_TABLES =
        "ALTER TABLE knowledge_bindings ADD COLUMN domain VARCHAR(255);" +
        "ALTER TABLE knowledge_bindings ADD COLUMN classification VARCHAR(255);";

    private final String jdbcUrl;
    private final String username;
    private final String password;
    private Connection connection;
    private boolean initialized = false;

    @Autowired(required = false)
    private VectorStore vectorStore;

    @Autowired(required = false)
    private SceneEmbeddingService embeddingService;

    @Autowired
    public SqlKnowledgeBindingManager(SceneEngineProperties properties) {
        this(properties.getDatasource().getJdbcUrl(), null, null);
    }

    public SqlKnowledgeBindingManager(String jdbcUrl) {
        this(jdbcUrl, null, null);
    }

    public SqlKnowledgeBindingManager(String jdbcUrl, String username, String password) {
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
    }

    public void setVectorStore(VectorStore vectorStore) {
        this.vectorStore = vectorStore;
    }

    public void setEmbeddingService(SceneEmbeddingService embeddingService) {
        this.embeddingService = embeddingService;
    }

    @PostConstruct
    public void initialize() {
        log.info("Initializing SqlKnowledgeBindingManager at: {}", jdbcUrl);

        try {
            if (jdbcUrl.contains("sqlite")) {
                Class.forName("org.sqlite.JDBC");
            } else if (jdbcUrl.contains("h2")) {
                Class.forName("org.h2.Driver");
            } else if (jdbcUrl.contains("mysql")) {
                Class.forName("com.mysql.cj.jdbc.Driver");
            }

            if (username != null && password != null) {
                connection = DriverManager.getConnection(jdbcUrl, username, password);
            } else {
                connection = DriverManager.getConnection(jdbcUrl);
            }

            createTables();
            initialized = true;
            log.info("SqlKnowledgeBindingManager initialized successfully");

            if (vectorStore != null && embeddingService != null) {
                log.info("Vector search enabled: vectorStore={}, embeddingService={}",
                        vectorStore.getClass().getSimpleName(),
                        embeddingService.getClass().getSimpleName());
            } else {
                log.warn("Vector search disabled: vectorStore={}, embeddingService={}. " +
                        "searchKnowledge and crossLayerSearch will return empty results.",
                        vectorStore != null ? "available" : "null",
                        embeddingService != null ? "available" : "null");
            }

        } catch (Exception e) {
            throw new RuntimeException("Failed to initialize SqlKnowledgeBindingManager: " + e.getMessage(), e);
        }
    }

    @PreDestroy
    public void close() {
        if (connection != null) {
            try {
                connection.close();
                log.info("SqlKnowledgeBindingManager closed");
            } catch (SQLException e) {
                log.error("Error closing database connection: {}", e.getMessage());
            }
        }
        initialized = false;
    }

    private void createTables() throws SQLException {
        try (Statement stmt = connection.createStatement()) {
            stmt.execute(CREATE_BINDING_TABLE);

            // ★ W2-3 迁移必须先于索引创建：旧表先补齐 domain/classification 列，
            //   否则 idx_kb_domain/idx_kb_classification 会因 "no such column" 失败且异常上抛，
            //   导致 Bean 初始化失败、Studio 无法启动（2026-09-07 运行时冒烟发现的 P0）。
            for (String altSql : ALTER_TABLES.split(";")) {
                if (altSql.trim().isEmpty()) continue;
                try {
                    stmt.execute(altSql.trim());
                } catch (SQLException e) {
                    log.debug("Knowledge binding column already exists (migration skipped): {}", e.getMessage());
                }
            }

            for (String indexSql : CREATE_INDEXES.split(";")) {
                if (indexSql.trim().isEmpty()) continue;
                try {
                    stmt.execute(indexSql.trim());
                } catch (SQLException e) {
                    log.debug("Knowledge binding index create skipped: {}", e.getMessage());
                }
            }
            log.debug("Knowledge binding tables created/verified");
        }
    }

    private Connection getConnection() throws SQLException {
        if (connection == null || connection.isClosed()) {
            if (username != null && password != null) {
                connection = DriverManager.getConnection(jdbcUrl, username, password);
            } else {
                connection = DriverManager.getConnection(jdbcUrl);
            }
        }
        return connection;
    }

    @Override
    public String bind(String sceneGroupId, KnowledgeBinding binding) {
        if (sceneGroupId == null || binding == null || binding.getKnowledgeBaseId() == null) {
            throw new IllegalArgumentException("sceneGroupId and binding.knowledgeBaseId are required");
        }

        binding.setSceneGroupId(sceneGroupId);
        binding.setBindTime(System.currentTimeMillis());

        if (binding.getBindingId() == null) {
            binding.setBindingId(java.util.UUID.randomUUID().toString().replace("-", ""));
        }

        String sql = "INSERT OR REPLACE INTO knowledge_bindings " +
            "(binding_id, scene_group_id, knowledge_base_id, knowledge_base_name, layer, priority, bind_time, bound_by, status, config, domain, classification) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, binding.getBindingId());
            pstmt.setString(2, sceneGroupId);
            pstmt.setString(3, binding.getKnowledgeBaseId());
            pstmt.setString(4, binding.getKnowledgeBaseName());
            pstmt.setString(5, binding.getLayer());
            pstmt.setInt(6, binding.getPriority());
            pstmt.setLong(7, binding.getBindTime());
            pstmt.setString(8, binding.getBoundBy());
            pstmt.setString(9, binding.getStatus() != null ? binding.getStatus().name() : "ACTIVE");
            pstmt.setString(10, binding.getConfig() != null ? com.alibaba.fastjson2.JSON.toJSONString(binding.getConfig()) : null);
            pstmt.setString(11, binding.getDomain());
            pstmt.setString(12, binding.getClassification());
            pstmt.executeUpdate();

            log.info("Knowledge base bound: sceneGroupId={}, kbId={}, layer={}, priority={}",
                    sceneGroupId, binding.getKnowledgeBaseId(), binding.getLayer(), binding.getPriority());

            return binding.getBindingId();
        } catch (SQLException e) {
            log.error("Failed to bind knowledge base: {}", e.getMessage());
            throw new RuntimeException("Failed to bind knowledge base: " + e.getMessage(), e);
        }
    }

    @Override
    public String bind(String sceneGroupId, String kbId, String layer, String boundBy) {
        KnowledgeBinding binding = new KnowledgeBinding();
        binding.setKnowledgeBaseId(kbId);
        binding.setLayer(layer);
        binding.setBoundBy(boundBy);
        return bind(sceneGroupId, binding);
    }

    @Override
    public boolean unbind(String sceneGroupId, String kbId) {
        if (sceneGroupId == null || kbId == null) {
            return false;
        }

        String sql = "DELETE FROM knowledge_bindings WHERE scene_group_id = ? AND knowledge_base_id = ?";

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, sceneGroupId);
            pstmt.setString(2, kbId);
            int rows = pstmt.executeUpdate();
            if (rows > 0) {
                log.info("Knowledge base unbound: sceneGroupId={}, kbId={}", sceneGroupId, kbId);
                return true;
            }
        } catch (SQLException e) {
            log.error("Failed to unbind knowledge base: {}", e.getMessage());
        }
        return false;
    }

    @Override
    public List<KnowledgeBinding> getBindings(String sceneGroupId) {
        if (sceneGroupId == null) {
            return new ArrayList<>();
        }

        String sql = "SELECT * FROM knowledge_bindings WHERE scene_group_id = ? ORDER BY priority DESC";
        List<KnowledgeBinding> result = new ArrayList<>();

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, sceneGroupId);
            ResultSet rs = pstmt.executeQuery();
            while (rs.next()) {
                result.add(mapResultSetToBinding(rs));
            }
        } catch (SQLException e) {
            log.error("Failed to get knowledge bindings: {}", e.getMessage());
        }

        return result;
    }

    // ★ W2-3 接线（spec 十二节）：领域/分类中间层绑定查询

    @Override
    public List<KnowledgeBinding> getBindingsByDomain(String domain) {
        if (domain == null) {
            return new ArrayList<>();
        }
        String sql = "SELECT * FROM knowledge_bindings WHERE domain = ? ORDER BY priority DESC";
        List<KnowledgeBinding> result = new ArrayList<>();
        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, domain);
            ResultSet rs = pstmt.executeQuery();
            while (rs.next()) {
                result.add(mapResultSetToBinding(rs));
            }
        } catch (SQLException e) {
            log.error("Failed to get knowledge bindings by domain: {}", e.getMessage());
        }
        return result;
    }

    @Override
    public List<KnowledgeBinding> getBindingsByClassification(String classification) {
        if (classification == null) {
            return new ArrayList<>();
        }
        String sql = "SELECT * FROM knowledge_bindings WHERE classification = ? ORDER BY priority DESC";
        List<KnowledgeBinding> result = new ArrayList<>();
        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, classification);
            ResultSet rs = pstmt.executeQuery();
            while (rs.next()) {
                result.add(mapResultSetToBinding(rs));
            }
        } catch (SQLException e) {
            log.error("Failed to get knowledge bindings by classification: {}", e.getMessage());
        }
        return result;
    }

    @Override
    public KnowledgeBinding getBinding(String sceneGroupId, String kbId) {
        if (sceneGroupId == null || kbId == null) {
            return null;
        }

        String sql = "SELECT * FROM knowledge_bindings WHERE scene_group_id = ? AND knowledge_base_id = ?";

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, sceneGroupId);
            pstmt.setString(2, kbId);
            ResultSet rs = pstmt.executeQuery();
            if (rs.next()) {
                return mapResultSetToBinding(rs);
            }
        } catch (SQLException e) {
            log.error("Failed to get knowledge binding: {}", e.getMessage());
        }

        return null;
    }

    @Override
    public boolean hasBinding(String sceneGroupId, String kbId) {
        if (sceneGroupId == null || kbId == null) {
            return false;
        }

        String sql = "SELECT 1 FROM knowledge_bindings WHERE scene_group_id = ? AND knowledge_base_id = ?";

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, sceneGroupId);
            pstmt.setString(2, kbId);
            return pstmt.executeQuery().next();
        } catch (SQLException e) {
            log.error("Failed to check knowledge binding: {}", e.getMessage());
            return false;
        }
    }

    @Override
    public boolean setPriority(String sceneGroupId, String kbId, int priority) {
        if (sceneGroupId == null || kbId == null) {
            return false;
        }

        String sql = "UPDATE knowledge_bindings SET priority = ? WHERE scene_group_id = ? AND knowledge_base_id = ?";

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setInt(1, priority);
            pstmt.setString(2, sceneGroupId);
            pstmt.setString(3, kbId);
            int rows = pstmt.executeUpdate();
            if (rows > 0) {
                log.info("Binding priority updated: sceneGroupId={}, kbId={}, priority={}",
                        sceneGroupId, kbId, priority);
                return true;
            }
        } catch (SQLException e) {
            log.error("Failed to set binding priority: {}", e.getMessage());
        }
        return false;
    }

    @Override
    public int clearAllBindings(String sceneGroupId) {
        if (sceneGroupId == null) {
            return 0;
        }

        String sql = "DELETE FROM knowledge_bindings WHERE scene_group_id = ?";

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, sceneGroupId);
            int rows = pstmt.executeUpdate();
            log.info("All bindings cleared: sceneGroupId={}, count={}", sceneGroupId, rows);
            return rows;
        } catch (SQLException e) {
            log.error("Failed to clear all bindings: {}", e.getMessage());
        }
        return 0;
    }

    @Override
    public List<KnowledgeChunk> searchKnowledge(String sceneGroupId, String query, int topK) {
        if (!isVectorSearchAvailable()) {
            log.debug("Vector search not available for searchKnowledge. sceneGroupId={}", sceneGroupId);
            return new ArrayList<>();
        }

        if (sceneGroupId == null || query == null || query.trim().isEmpty()) {
            return new ArrayList<>();
        }

        try {
            log.debug("searchKnowledge: sceneGroupId={}, query={}, topK={}", sceneGroupId, query, topK);

            float[] queryVector = embeddingService.embed(query);

            List<KnowledgeBinding> bindings = getBindings(sceneGroupId);
            if (bindings.isEmpty()) {
                log.debug("No bindings found for sceneGroupId={}", sceneGroupId);
                return new ArrayList<>();
            }

            List<String> kbIds = bindings.stream()
                    .map(KnowledgeBinding::getKnowledgeBaseId)
                    .collect(Collectors.toList());

            // ★ 2026-11-14（AP-09 知识点绑定）：向量元数据无 sceneGroupId，仅按绑定 kbId 过滤。
            Map<String, Object> filters = new HashMap<>();
            filters.put("kbId", kbIds);

            List<SearchResult> searchResults = vectorStore.search(queryVector, topK, filters);

            List<KnowledgeChunk> chunks = new ArrayList<>();
            for (SearchResult sr : searchResults) {
                KnowledgeChunk chunk = convertToKnowledgeChunk(sr);
                chunks.add(chunk);
            }

            log.debug("searchKnowledge returned {} results for sceneGroupId={}", chunks.size(), sceneGroupId);
            return chunks;

        } catch (Exception e) {
            log.error("Failed to search knowledge: {}", e.getMessage(), e);
            if (isConnectionFailure(e)) {
                throw new SceneEngineUnavailableException(
                    "Vector search connection failure for sceneGroupId=" + sceneGroupId + ": " + e.getMessage(), e);
            }
            return new ArrayList<>();
        }
    }

    @Override
    public List<KnowledgeChunk> searchKnowledgeTiered(String sceneGroupId, String domain,
            String classification, String query, int topK) {
        // 绑定源按 "场景组 → 领域 → 分类" 递进回退：返回首个命中的绑定源场景组id
        String effectiveSceneGroup = resolveEffectiveSceneGroup(sceneGroupId, domain, classification);
        if (effectiveSceneGroup == null || effectiveSceneGroup.isEmpty()) {
            log.debug("searchKnowledgeTiered: no binding source matched (sg/domain/classification)");
            return new ArrayList<>();
        }
        return searchKnowledge(effectiveSceneGroup, query, topK);
    }

    /**
     * ★ W2-3 绑定源回退：场景组 → 领域 → 分类，返回首个命中的场景组id（虚拟 id 与绑定存储一致）。
     */
    private String resolveEffectiveSceneGroup(String sceneGroupId, String domain, String classification) {
        if (sceneGroupId != null && !sceneGroupId.isEmpty() && !getBindings(sceneGroupId).isEmpty()) {
            return sceneGroupId;
        }
        if (domain != null && !domain.isEmpty() && !getBindingsByDomain(domain).isEmpty()) {
            return KnowledgeTierKeys.domainKey(domain);
        }
        if (classification != null && !classification.isEmpty() && !getBindingsByClassification(classification).isEmpty()) {
            return KnowledgeTierKeys.classificationKey(classification);
        }
        // 全部无绑定：回退到原场景组id（由调用方语义决定；顶层 searchKnowledge 会因空绑定返回空）
        return sceneGroupId;
    }

    @Override
    public List<KnowledgeChunk> crossLayerSearch(String sceneGroupId, String query, List<String> layers, int topK) {
        if (!isVectorSearchAvailable()) {
            log.debug("Vector search not available for crossLayerSearch. sceneGroupId={}", sceneGroupId);
            return new ArrayList<>();
        }

        if (sceneGroupId == null || query == null || query.trim().isEmpty()) {
            return new ArrayList<>();
        }

        if (layers == null || layers.isEmpty()) {
            return searchKnowledge(sceneGroupId, query, topK);
        }

        try {
            log.debug("crossLayerSearch: sceneGroupId={}, query={}, layers={}, topK={}",
                    sceneGroupId, query, layers, topK);

            float[] queryVector = embeddingService.embed(query);

            // ★ 2026-11-14（AP-09 知识点绑定）：向量元数据只有 kbId（无 sceneGroupId / layer），
            //   旧过滤条件恒不命中 ⇒ 绑定成功但检索为空。改为「绑定知识库 ∩ 目标层」的 kbId 过滤；
            //   无绑定时保留旧条件（兼容历史按 sceneGroupId 打标的数据）。
            Map<String, Object> filters = new HashMap<>();
            List<String> boundKbIds = new ArrayList<>();
            try {
                List<KnowledgeBinding> bindings = getBindings(sceneGroupId);
                if (bindings != null) {
                    for (KnowledgeBinding b : bindings) {
                        if (b == null || b.getKnowledgeBaseId() == null) continue;
                        if (layers.contains(b.getLayer()) && !boundKbIds.contains(b.getKnowledgeBaseId())) {
                            boundKbIds.add(b.getKnowledgeBaseId());
                        }
                    }
                }
            } catch (Exception be) {
                log.debug("crossLayerSearch bindings lookup failed: sceneGroupId={}, err={}", sceneGroupId, be.getMessage());
            }
            if (!boundKbIds.isEmpty()) {
                filters.put("kbId", boundKbIds);
            } else {
                filters.put("sceneGroupId", sceneGroupId);
                filters.put("layer", layers);
            }

            List<SearchResult> searchResults = vectorStore.search(queryVector, topK, filters);

            List<KnowledgeChunk> chunks = new ArrayList<>();
            for (SearchResult sr : searchResults) {
                KnowledgeChunk chunk = convertToKnowledgeChunk(sr);
                chunks.add(chunk);
            }

            log.debug("crossLayerSearch returned {} results for sceneGroupId={}, layers={}",
                    chunks.size(), sceneGroupId, layers);
            return chunks;

        } catch (Exception e) {
            log.error("Failed to cross-layer search knowledge: {}", e.getMessage(), e);
            if (isConnectionFailure(e)) {
                throw new SceneEngineUnavailableException(
                    "Vector search connection failure for sceneGroupId=" + sceneGroupId + ", layers=" + layers + ": " + e.getMessage(), e);
            }
            return new ArrayList<>();
        }
    }

    /**
     * 判断异常是否为连接失败类型。
     * 检查异常链中是否包含网络连接相关的异常类型。
     */
    private boolean isConnectionFailure(Throwable e) {
        Throwable current = e;
        while (current != null) {
            if (current instanceof ConnectException
                    || current instanceof SocketException
                    || current instanceof UnknownHostException) {
                return true;
            }
            String msg = current.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase();
                if (lower.contains("connection refused") || lower.contains("connection reset")
                        || lower.contains("broken pipe") || lower.contains("connect timed out")) {
                    return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }

    private boolean isVectorSearchAvailable() {
        return vectorStore != null && embeddingService != null;
    }

    private KnowledgeChunk convertToKnowledgeChunk(SearchResult sr) {
        KnowledgeChunk chunk = new KnowledgeChunk();
        chunk.setChunkId(sr.getId());
        chunk.setContent(sr.getContent());
        chunk.setScore(sr.getScore());

        Map<String, Object> metadata = sr.getMetadata();
        if (metadata != null) {
            chunk.setKbId(getStringFromMetadata(metadata, "kbId"));
            chunk.setLayer(getStringFromMetadata(metadata, "layer"));
            chunk.setSource(getStringFromMetadata(metadata, "source"));

            Object chunkIndex = metadata.get("chunkIndex");
            if (chunkIndex instanceof Number) {
                chunk.setStartIndex(((Number) chunkIndex).intValue());
            }
        }

        return chunk;
    }

    private String getStringFromMetadata(Map<String, Object> metadata, String key) {
        Object value = metadata.get(key);
        return value != null ? String.valueOf(value) : null;
    }

    @Override
    public int getBindingCount(String sceneGroupId) {
        if (sceneGroupId == null) {
            return 0;
        }

        String sql = "SELECT COUNT(*) FROM knowledge_bindings WHERE scene_group_id = ?";

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, sceneGroupId);
            ResultSet rs = pstmt.executeQuery();
            if (rs.next()) {
                return rs.getInt(1);
            }
        } catch (SQLException e) {
            log.error("Failed to get binding count: {}", e.getMessage());
        }

        return 0;
    }

    @Override
    public long getTotalBindingCount() {
        String sql = "SELECT COUNT(*) FROM knowledge_bindings";

        try (Statement stmt = getConnection().createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            if (rs.next()) {
                return rs.getLong(1);
            }
        } catch (SQLException e) {
            log.error("Failed to get total binding count: {}", e.getMessage());
        }

        return 0;
    }

    public List<String> getSceneGroupsByKnowledgeBase(String knowledgeBaseId) {
        if (knowledgeBaseId == null) {
            return new ArrayList<>();
        }

        String sql = "SELECT scene_group_id FROM knowledge_bindings WHERE knowledge_base_id = ?";
        List<String> result = new ArrayList<>();

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, knowledgeBaseId);
            ResultSet rs = pstmt.executeQuery();
            while (rs.next()) {
                result.add(rs.getString("scene_group_id"));
            }
        } catch (SQLException e) {
            log.error("Failed to get scene groups by knowledge base: {}", e.getMessage());
        }

        return result;
    }

    private KnowledgeBinding mapResultSetToBinding(ResultSet rs) throws SQLException {
        KnowledgeBinding binding = new KnowledgeBinding();
        binding.setBindingId(rs.getString("binding_id"));
        binding.setSceneGroupId(rs.getString("scene_group_id"));
        binding.setKnowledgeBaseId(rs.getString("knowledge_base_id"));
        binding.setKnowledgeBaseName(rs.getString("knowledge_base_name"));
        binding.setLayer(rs.getString("layer"));
        binding.setPriority(rs.getInt("priority"));
        binding.setBindTime(rs.getLong("bind_time"));
        binding.setBoundBy(rs.getString("bound_by"));

        // ★ W2-3：读取领域/分类列
        binding.setDomain(rs.getString("domain"));
        binding.setClassification(rs.getString("classification"));

        String statusStr = rs.getString("status");
        if (statusStr != null) {
            try {
                binding.setStatus(KnowledgeBinding.Status.valueOf(statusStr));
            } catch (IllegalArgumentException e) {
                binding.setStatus(KnowledgeBinding.Status.ACTIVE);
            }
        }

        return binding;
    }

    public boolean isInitialized() {
        return initialized;
    }
}
