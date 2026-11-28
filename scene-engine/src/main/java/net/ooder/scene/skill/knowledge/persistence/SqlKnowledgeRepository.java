package net.ooder.scene.skill.knowledge.persistence;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONWriter;
import net.ooder.scene.skill.knowledge.Document;
import net.ooder.scene.skill.knowledge.IndexStatus;
import net.ooder.scene.skill.knowledge.KnowledgeBase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.*;
import java.util.*;

public class SqlKnowledgeRepository implements KnowledgeRepository {

    private static final Logger log = LoggerFactory.getLogger(SqlKnowledgeRepository.class);

    private static final String CREATE_KB_TABLE = 
        "CREATE TABLE IF NOT EXISTS knowledge_bases (" +
        "kb_id VARCHAR(255) PRIMARY KEY, " +
        "name VARCHAR(500) NOT NULL, " +
        "description TEXT, " +
        "owner_id VARCHAR(255), " +
        "embedding_model VARCHAR(255), " +
        "created_at BIGINT, " +
        "updated_at BIGINT, " +
        "metadata TEXT, " +
        // ★ T1-1(2026-09-14)：KB 中枢分层与评测策略
        "category VARCHAR(50), " +
        "tier_key VARCHAR(255), " +
        "eval_policy TEXT" +
        ")";

    private static final String CREATE_DOC_TABLE = 
        "CREATE TABLE IF NOT EXISTS documents (" +
        "doc_id VARCHAR(255) NOT NULL, " +
        "kb_id VARCHAR(255) NOT NULL, " +
        "title VARCHAR(1000), " +
        "content TEXT, " +
        "source VARCHAR(1000), " +
        "doc_type VARCHAR(100), " +
        "created_at BIGINT, " +
        "updated_at BIGINT, " +
        "metadata TEXT, " +
        // ★ T1-1(2026-09-14)：四层知识体系与飞轮治理字段
        "category VARCHAR(50), " +
        "quality_score REAL, " +
        "usage_count INTEGER, " +
        "adopt_count INTEGER, " +
        "version INTEGER, " +
        "lineage TEXT, " +
        "candidate_id VARCHAR(255), " +
        "PRIMARY KEY (doc_id, kb_id), " +
        "FOREIGN KEY (kb_id) REFERENCES knowledge_bases(kb_id) ON DELETE CASCADE" +
        ")";

    private static final String CREATE_INDEX_STATUS_TABLE = 
        "CREATE TABLE IF NOT EXISTS index_status (" +
        "kb_id VARCHAR(255) PRIMARY KEY, " +
        "status VARCHAR(50), " +
        "total_docs INTEGER, " +
        "indexed_docs INTEGER, " +
        "last_index_time BIGINT, " +
        "error_message TEXT, " +
        "FOREIGN KEY (kb_id) REFERENCES knowledge_bases(kb_id) ON DELETE CASCADE" +
        ")";

    private static final String CREATE_PERMISSION_TABLE = 
        "CREATE TABLE IF NOT EXISTS permissions (" +
        "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
        "kb_id VARCHAR(255) NOT NULL, " +
        "user_id VARCHAR(255) NOT NULL, " +
        "permission VARCHAR(50) NOT NULL, " +
        "UNIQUE(kb_id, user_id), " +
        "FOREIGN KEY (kb_id) REFERENCES knowledge_bases(kb_id) ON DELETE CASCADE" +
        ")";

    private final String jdbcUrl;
    private final String username;
    private final String password;
    private Connection connection;
    private boolean initialized = false;

    public SqlKnowledgeRepository(String jdbcUrl) {
        this(jdbcUrl, null, null);
    }

    public SqlKnowledgeRepository(String jdbcUrl, String username, String password) {
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
    }

    @Override
    public void initialize() {
        log.info("Initializing SqlKnowledgeRepository at: {}", jdbcUrl);

        try {
            if (jdbcUrl.contains("sqlite")) {
                Class.forName("org.sqlite.JDBC");
            } else if (jdbcUrl.contains("h2")) {
                Class.forName("org.h2.Driver");
            }

            if (username != null && password != null) {
                connection = DriverManager.getConnection(jdbcUrl, username, password);
            } else {
                connection = DriverManager.getConnection(jdbcUrl);
            }

            createTables();
            initialized = true;
            log.info("SqlKnowledgeRepository initialized successfully");

        } catch (Exception e) {
            throw new RuntimeException("Failed to initialize SqlKnowledgeRepository: " + e.getMessage(), e);
        }
    }

    private void createTables() throws SQLException {
        try (Statement stmt = connection.createStatement()) {
            stmt.execute(CREATE_KB_TABLE);
            stmt.execute(CREATE_DOC_TABLE);
            stmt.execute(CREATE_INDEX_STATUS_TABLE);
            stmt.execute(CREATE_PERMISSION_TABLE);
            log.debug("Database tables created/verified");
        }
        migrateColumns();
    }

    /**
     * ★ T1-1(2026-09-14)：存量库列迁移。
     *
     * <p>{@code CREATE TABLE IF NOT EXISTS} 不会为已存在的表补列，因此 T1-1 新增的
     * 分层/治理字段对存量库必须显式 ALTER，否则 SQL 模式下新字段会被静默丢弃。
     * 通过 JDBC {@link java.sql.DatabaseMetaData} 探测既有列，仅补缺失列（幂等）。</p>
     */
    private void migrateColumns() {
        Map<String, String> kbColumns = new LinkedHashMap<>();
        kbColumns.put("category", "VARCHAR(50)");
        kbColumns.put("tier_key", "VARCHAR(255)");
        kbColumns.put("eval_policy", "TEXT");

        Map<String, String> docColumns = new LinkedHashMap<>();
        docColumns.put("category", "VARCHAR(50)");
        docColumns.put("quality_score", "REAL");
        docColumns.put("usage_count", "INTEGER");
        docColumns.put("adopt_count", "INTEGER");
        docColumns.put("version", "INTEGER");
        docColumns.put("lineage", "TEXT");
        docColumns.put("candidate_id", "VARCHAR(255)");

        ensureColumns("knowledge_bases", kbColumns);
        ensureColumns("documents", docColumns);
    }

    /** 为指定表补齐缺失列（幂等；已存在则跳过）。 */
    private void ensureColumns(String table, Map<String, String> required) {
        Set<String> existing = readExistingColumns(table);
        if (existing.isEmpty()) {
            // 探测失败（驱动/权限差异）时不做 ALTER，避免误判导致重复加列异常
            log.debug("[SqlKnowledgeRepository] 未能探测表 {} 的列信息，跳过迁移", table);
            return;
        }
        for (Map.Entry<String, String> e : required.entrySet()) {
            String column = e.getKey();
            if (existing.contains(column.toLowerCase(Locale.ROOT))) {
                continue;
            }
            String sql = "ALTER TABLE " + table + " ADD COLUMN " + column + " " + e.getValue();
            try (Statement stmt = connection.createStatement()) {
                stmt.execute(sql);
                log.info("[SqlKnowledgeRepository] 已补列: {} ({})", table + "." + column, e.getValue());
            } catch (SQLException ex) {
                // 并发迁移或方言差异：记录后继续，读写侧按列存在性兜底
                log.warn("[SqlKnowledgeRepository] 补列失败 {}.{}: {}", table, column, ex.getMessage());
            }
        }
    }

    /** 读取表既有列名（小写）。探测失败返回空集合。 */
    private Set<String> readExistingColumns(String table) {
        Set<String> columns = new LinkedHashSet<>();
        try (ResultSet rs = getConnection().getMetaData().getColumns(null, null, table, null)) {
            while (rs.next()) {
                String name = rs.getString("COLUMN_NAME");
                if (name != null) {
                    columns.add(name.toLowerCase(Locale.ROOT));
                }
            }
        } catch (SQLException e) {
            log.debug("[SqlKnowledgeRepository] getColumns({}) 失败: {}", table, e.getMessage());
        }
        if (columns.isEmpty()) {
            // 部分方言表名大小写敏感（H2 默认大写），再探测一次大写形式
            try (ResultSet rs = getConnection().getMetaData().getColumns(null, null, table.toUpperCase(Locale.ROOT), null)) {
                while (rs.next()) {
                    String name = rs.getString("COLUMN_NAME");
                    if (name != null) {
                        columns.add(name.toLowerCase(Locale.ROOT));
                    }
                }
            } catch (SQLException e) {
                log.debug("[SqlKnowledgeRepository] getColumns({}) 失败: {}", table.toUpperCase(Locale.ROOT), e.getMessage());
            }
        }
        return columns;
    }

    @Override
    public void close() {
        if (connection != null) {
            try {
                connection.close();
                log.info("SqlKnowledgeRepository closed");
            } catch (SQLException e) {
                log.error("Error closing database connection: {}", e.getMessage());
            }
        }
        initialized = false;
    }

    @Override
    public String getStorageType() {
        return RepositoryConfig.TYPE_SQL;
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
    public void saveKnowledgeBase(KnowledgeBase kb) {
        if (kb == null || kb.getKbId() == null) {
            throw new IllegalArgumentException("KnowledgeBase or kbId cannot be null");
        }

        String sql = "INSERT OR REPLACE INTO knowledge_bases " +
            "(kb_id, name, description, owner_id, embedding_model, created_at, updated_at, metadata, " +
            "category, tier_key, eval_policy) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, kb.getKbId());
            pstmt.setString(2, kb.getName());
            pstmt.setString(3, kb.getDescription());
            pstmt.setString(4, kb.getOwnerId());
            pstmt.setString(5, kb.getEmbeddingModel());
            pstmt.setLong(6, kb.getCreatedAt());
            pstmt.setLong(7, kb.getUpdatedAt());
            pstmt.setString(8, serializeMap(kb.getMetadata()));
            pstmt.setString(9, kb.getCategory());
            pstmt.setString(10, kb.getTierKey());
            pstmt.setString(11, serializeMap(kb.getEvalPolicy()));
            pstmt.executeUpdate();
            log.debug("Saved knowledge base: {}", kb.getKbId());
        } catch (SQLException e) {
            throw new RuntimeException("Failed to save knowledge base: " + e.getMessage(), e);
        }
    }

    @Override
    public KnowledgeBase findKnowledgeBaseById(String kbId) {
        if (kbId == null) {
            return null;
        }

        String sql = "SELECT * FROM knowledge_bases WHERE kb_id = ?";

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, kbId);
            ResultSet rs = pstmt.executeQuery();
            if (rs.next()) {
                return mapResultSetToKnowledgeBase(rs);
            }
            return null;
        } catch (SQLException e) {
            log.error("Failed to find knowledge base: {}", e.getMessage());
            return null;
        }
    }

    @Override
    public List<KnowledgeBase> findAllKnowledgeBases() {
        String sql = "SELECT * FROM knowledge_bases";
        List<KnowledgeBase> result = new ArrayList<>();

        try (Statement stmt = getConnection().createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                result.add(mapResultSetToKnowledgeBase(rs));
            }
        } catch (SQLException e) {
            log.error("Failed to find all knowledge bases: {}", e.getMessage());
        }
        return result;
    }

    @Override
    public List<KnowledgeBase> findKnowledgeBasesByOwner(String ownerId) {
        if (ownerId == null) {
            return new ArrayList<>();
        }

        String sql = "SELECT * FROM knowledge_bases WHERE owner_id = ?";
        List<KnowledgeBase> result = new ArrayList<>();

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, ownerId);
            ResultSet rs = pstmt.executeQuery();
            while (rs.next()) {
                result.add(mapResultSetToKnowledgeBase(rs));
            }
        } catch (SQLException e) {
            log.error("Failed to find knowledge bases by owner: {}", e.getMessage());
        }
        return result;
    }

    @Override
    public boolean existsKnowledgeBase(String kbId) {
        if (kbId == null) {
            return false;
        }

        String sql = "SELECT 1 FROM knowledge_bases WHERE kb_id = ?";

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, kbId);
            return pstmt.executeQuery().next();
        } catch (SQLException e) {
            log.error("Failed to check knowledge base existence: {}", e.getMessage());
            return false;
        }
    }

    @Override
    public void deleteKnowledgeBase(String kbId) {
        if (kbId == null) {
            return;
        }

        String sql = "DELETE FROM knowledge_bases WHERE kb_id = ?";

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, kbId);
            pstmt.executeUpdate();
            log.debug("Deleted knowledge base: {}", kbId);
        } catch (SQLException e) {
            log.error("Failed to delete knowledge base: {}", e.getMessage());
        }
    }

    @Override
    public void saveDocument(Document document) {
        if (document == null || document.getKbId() == null || document.getDocId() == null) {
            throw new IllegalArgumentException("Document, kbId or docId cannot be null");
        }

        String sql = "INSERT OR REPLACE INTO documents " +
            "(doc_id, kb_id, title, content, source, doc_type, created_at, updated_at, metadata, " +
            "category, quality_score, usage_count, adopt_count, version, lineage, candidate_id) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, document.getDocId());
            pstmt.setString(2, document.getKbId());
            pstmt.setString(3, document.getTitle());
            pstmt.setString(4, document.getContent());
            pstmt.setString(5, document.getSource());
            pstmt.setString(6, document.getType());
            pstmt.setLong(7, document.getCreatedAt());
            pstmt.setLong(8, document.getUpdatedAt());
            pstmt.setString(9, serializeMap(document.getMetadata()));
            pstmt.setString(10, document.getCategory());
            pstmt.setDouble(11, document.getQualityScore());
            pstmt.setInt(12, document.getUsageCount());
            pstmt.setInt(13, document.getAdoptCount());
            pstmt.setInt(14, document.getVersion());
            pstmt.setString(15, serializeMap(document.getLineage()));
            pstmt.setString(16, document.getCandidateId());
            pstmt.executeUpdate();
            log.debug("Saved document: {} in kb: {}", document.getDocId(), document.getKbId());
        } catch (SQLException e) {
            throw new RuntimeException("Failed to save document: " + e.getMessage(), e);
        }
    }

    @Override
    public void saveDocuments(List<Document> documentList) {
        if (documentList != null) {
            documentList.forEach(this::saveDocument);
        }
    }

    @Override
    public Document findDocumentById(String kbId, String docId) {
        if (kbId == null || docId == null) {
            return null;
        }

        String sql = "SELECT * FROM documents WHERE kb_id = ? AND doc_id = ?";

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, kbId);
            pstmt.setString(2, docId);
            ResultSet rs = pstmt.executeQuery();
            if (rs.next()) {
                return mapResultSetToDocument(rs);
            }
            return null;
        } catch (SQLException e) {
            log.error("Failed to find document: {}", e.getMessage());
            return null;
        }
    }

    @Override
    public List<Document> findDocumentsByKnowledgeBase(String kbId) {
        if (kbId == null) {
            return new ArrayList<>();
        }

        String sql = "SELECT * FROM documents WHERE kb_id = ?";
        List<Document> result = new ArrayList<>();

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, kbId);
            ResultSet rs = pstmt.executeQuery();
            while (rs.next()) {
                result.add(mapResultSetToDocument(rs));
            }
        } catch (SQLException e) {
            log.error("Failed to find documents by knowledge base: {}", e.getMessage());
        }
        return result;
    }

    @Override
    public void deleteDocument(String kbId, String docId) {
        if (kbId == null || docId == null) {
            return;
        }

        String sql = "DELETE FROM documents WHERE kb_id = ? AND doc_id = ?";

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, kbId);
            pstmt.setString(2, docId);
            pstmt.executeUpdate();
            log.debug("Deleted document: {} from kb: {}", docId, kbId);
        } catch (SQLException e) {
            log.error("Failed to delete document: {}", e.getMessage());
        }
    }

    @Override
    public void deleteDocumentsByKnowledgeBase(String kbId) {
        if (kbId == null) {
            return;
        }

        String sql = "DELETE FROM documents WHERE kb_id = ?";

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, kbId);
            pstmt.executeUpdate();
            log.debug("Deleted all documents from kb: {}", kbId);
        } catch (SQLException e) {
            log.error("Failed to delete documents by knowledge base: {}", e.getMessage());
        }
    }

    @Override
    public void saveIndexStatus(IndexStatus status) {
        if (status == null || status.getKbId() == null) {
            return;
        }

        String sql = "INSERT OR REPLACE INTO index_status " +
            "(kb_id, status, total_docs, indexed_docs, last_index_time, error_message) " +
            "VALUES (?, ?, ?, ?, ?, ?)";

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, status.getKbId());
            pstmt.setString(2, status.getStatus());
            pstmt.setInt(3, status.getTotalDocuments());
            pstmt.setInt(4, status.getIndexedDocuments());
            pstmt.setLong(5, status.getLastUpdated());
            pstmt.setString(6, status.getErrorMessage());
            pstmt.executeUpdate();
            log.debug("Saved index status for kb: {}", status.getKbId());
        } catch (SQLException e) {
            log.error("Failed to save index status: {}", e.getMessage());
        }
    }

    @Override
    public IndexStatus findIndexStatus(String kbId) {
        if (kbId == null) {
            return null;
        }

        String sql = "SELECT * FROM index_status WHERE kb_id = ?";

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, kbId);
            ResultSet rs = pstmt.executeQuery();
            if (rs.next()) {
                IndexStatus status = new IndexStatus();
                status.setKbId(rs.getString("kb_id"));
                status.setStatus(rs.getString("status"));
                status.setTotalDocuments(rs.getInt("total_docs"));
                status.setIndexedDocuments(rs.getInt("indexed_docs"));
                status.setLastUpdated(rs.getLong("last_index_time"));
                status.setErrorMessage(rs.getString("error_message"));
                return status;
            }
            return null;
        } catch (SQLException e) {
            log.error("Failed to find index status: {}", e.getMessage());
            return null;
        }
    }

    @Override
    public void savePermission(String kbId, String userId, String permission) {
        if (kbId == null || userId == null || permission == null) {
            return;
        }

        String sql = "INSERT OR REPLACE INTO permissions (kb_id, user_id, permission) VALUES (?, ?, ?)";

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, kbId);
            pstmt.setString(2, userId);
            pstmt.setString(3, permission);
            pstmt.executeUpdate();
            log.debug("Saved permission: kb={}, user={}, perm={}", kbId, userId, permission);
        } catch (SQLException e) {
            log.error("Failed to save permission: {}", e.getMessage());
        }
    }

    @Override
    public String findPermission(String kbId, String userId) {
        if (kbId == null || userId == null) {
            return null;
        }

        String sql = "SELECT permission FROM permissions WHERE kb_id = ? AND user_id = ?";

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, kbId);
            pstmt.setString(2, userId);
            ResultSet rs = pstmt.executeQuery();
            if (rs.next()) {
                return rs.getString("permission");
            }
            return null;
        } catch (SQLException e) {
            log.error("Failed to find permission: {}", e.getMessage());
            return null;
        }
    }

    @Override
    public Map<String, String> findPermissionsByKnowledgeBase(String kbId) {
        if (kbId == null) {
            return new HashMap<>();
        }

        String sql = "SELECT user_id, permission FROM permissions WHERE kb_id = ?";
        Map<String, String> result = new HashMap<>();

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, kbId);
            ResultSet rs = pstmt.executeQuery();
            while (rs.next()) {
                result.put(rs.getString("user_id"), rs.getString("permission"));
            }
        } catch (SQLException e) {
            log.error("Failed to find permissions by knowledge base: {}", e.getMessage());
        }
        return result;
    }

    @Override
    public void deletePermission(String kbId, String userId) {
        if (kbId == null || userId == null) {
            return;
        }

        String sql = "DELETE FROM permissions WHERE kb_id = ? AND user_id = ?";

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, kbId);
            pstmt.setString(2, userId);
            pstmt.executeUpdate();
            log.debug("Deleted permission: kb={}, user={}", kbId, userId);
        } catch (SQLException e) {
            log.error("Failed to delete permission: {}", e.getMessage());
        }
    }

    @Override
    public void deletePermissionsByKnowledgeBase(String kbId) {
        if (kbId == null) {
            return;
        }

        String sql = "DELETE FROM permissions WHERE kb_id = ?";

        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, kbId);
            pstmt.executeUpdate();
            log.debug("Deleted all permissions for kb: {}", kbId);
        } catch (SQLException e) {
            log.error("Failed to delete permissions by knowledge base: {}", e.getMessage());
        }
    }

    private KnowledgeBase mapResultSetToKnowledgeBase(ResultSet rs) throws SQLException {
        KnowledgeBase kb = new KnowledgeBase();
        kb.setKbId(rs.getString("kb_id"));
        kb.setName(rs.getString("name"));
        kb.setDescription(rs.getString("description"));
        kb.setOwnerId(rs.getString("owner_id"));
        kb.setEmbeddingModel(rs.getString("embedding_model"));
        kb.setCreatedAt(rs.getLong("created_at"));
        kb.setUpdatedAt(rs.getLong("updated_at"));
        kb.setMetadata(deserializeMap(rs.getString("metadata")));
        // ★ T1-1 新增列（按列存在性安全读取，兼容未迁移的存量库）
        kb.setCategory(getStringSafe(rs, "category"));
        kb.setTierKey(getStringSafe(rs, "tier_key"));
        kb.setEvalPolicy(deserializeMapOrNull(getStringSafe(rs, "eval_policy")));
        return kb;
    }

    private Document mapResultSetToDocument(ResultSet rs) throws SQLException {
        Document doc = new Document();
        doc.setDocId(rs.getString("doc_id"));
        doc.setKbId(rs.getString("kb_id"));
        doc.setTitle(rs.getString("title"));
        doc.setContent(rs.getString("content"));
        doc.setSource(rs.getString("source"));
        doc.setType(rs.getString("doc_type"));
        doc.setCreatedAt(rs.getLong("created_at"));
        doc.setUpdatedAt(rs.getLong("updated_at"));
        doc.setMetadata(deserializeMap(rs.getString("metadata")));
        // ★ T1-1 新增列（按列存在性安全读取，兼容未迁移的存量库）
        doc.setCategory(getStringSafe(rs, "category"));
        doc.setQualityScore(getDoubleSafe(rs, "quality_score", Document.DEFAULT_QUALITY_SCORE));
        doc.setUsageCount(getIntSafe(rs, "usage_count", 0));
        doc.setAdoptCount(getIntSafe(rs, "adopt_count", 0));
        int version = getIntSafe(rs, "version", 0);
        doc.setVersion(version > 0 ? version : 1);
        doc.setLineage(deserializeMapOrNull(getStringSafe(rs, "lineage")));
        doc.setCandidateId(getStringSafe(rs, "candidate_id"));
        return doc;
    }

    /** 列缺失时返回 null（存量库未迁移场景不抛异常）。 */
    private String getStringSafe(ResultSet rs, String column) {
        try {
            return rs.getString(column);
        } catch (SQLException e) {
            return null;
        }
    }

    /** 列缺失时返回默认值。 */
    private int getIntSafe(ResultSet rs, String column, int defaultValue) {
        try {
            int v = rs.getInt(column);
            return rs.wasNull() ? defaultValue : v;
        } catch (SQLException e) {
            return defaultValue;
        }
    }

    /** 列缺失时返回默认值。 */
    private double getDoubleSafe(ResultSet rs, String column, double defaultValue) {
        try {
            double v = rs.getDouble(column);
            return rs.wasNull() ? defaultValue : v;
        } catch (SQLException e) {
            return defaultValue;
        }
    }

    private String serializeMap(Map<String, Object> map) {
        if (map == null || map.isEmpty()) {
            return null;
        }
        try {
            return JSON.toJSONString(map);
        } catch (Exception e) {
            log.warn("Failed to serialize map: {}", e.getMessage());
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> deserializeMap(String json) {
        if (json == null || json.isEmpty()) {
            return new HashMap<>();
        }
        try {
            return JSON.parseObject(json, Map.class);
        } catch (Exception e) {
            log.warn("Failed to deserialize map: {}", e.getMessage());
            return new HashMap<>();
        }
    }

    /** 反序列化可空 Map：输入为空返回 null（区别于 {@link #deserializeMap} 的空 Map）。 */
    @SuppressWarnings("unchecked")
    private Map<String, Object> deserializeMapOrNull(String json) {
        if (json == null || json.trim().isEmpty()) {
            return null;
        }
        try {
            Map<String, Object> map = JSON.parseObject(json, Map.class);
            return map == null || map.isEmpty() ? null : map;
        } catch (Exception e) {
            log.warn("Failed to deserialize nullable map: {}", e.getMessage());
            return null;
        }
    }

    public int getKnowledgeBaseCount() {
        String sql = "SELECT COUNT(*) FROM knowledge_bases";
        try (Statement stmt = getConnection().createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            if (rs.next()) {
                return rs.getInt(1);
            }
        } catch (SQLException e) {
            log.error("Failed to get knowledge base count: {}", e.getMessage());
        }
        return 0;
    }

    public int getDocumentCount(String kbId) {
        String sql = "SELECT COUNT(*) FROM documents WHERE kb_id = ?";
        try (PreparedStatement pstmt = getConnection().prepareStatement(sql)) {
            pstmt.setString(1, kbId);
            ResultSet rs = pstmt.executeQuery();
            if (rs.next()) {
                return rs.getInt(1);
            }
        } catch (SQLException e) {
            log.error("Failed to get document count: {}", e.getMessage());
        }
        return 0;
    }

    @Override
    public int countSceneBindings(String kbId) {
        return 0;
    }

    @Override
    public List<String> findBoundScenes(String kbId) {
        return new ArrayList<>();
    }
}
