package net.ooder.scene.group.persistence;

import com.alibaba.fastjson2.JSON;
import net.ooder.scene.group.SceneGroup;
import net.ooder.scene.participant.Participant;
import net.ooder.scene.skill.knowledge.KnowledgeBinding;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 基于 SQL 的 SceneGroup 持久化实现。
 * 替代 YAML 文件存储，将 SceneGroup 核心数据存储到关系型数据库中。
 * 支持 SQLite / H2 / MySQL。
 */
public class SqlSceneGroupPersistence implements SceneGroupPersistence {

    private static final Logger log = LoggerFactory.getLogger(SqlSceneGroupPersistence.class);

    private final String jdbcUrl;
    private final String jdbcUser;
    private final String jdbcPassword;
    private Connection connection;

    public SqlSceneGroupPersistence(String jdbcUrl, String jdbcUser, String jdbcPassword) {
        this.jdbcUrl = jdbcUrl;
        this.jdbcUser = jdbcUser;
        this.jdbcPassword = jdbcPassword;
        initConnection();
        createTablesIfNotExists();
    }

    public SqlSceneGroupPersistence(String jdbcUrl) {
        this(jdbcUrl, null, null);
    }

    // ==================== Connection Management ====================

    private void initConnection() {
        try {
            String driverClass = jdbcUrl.contains("sqlite") ? "org.sqlite.JDBC"
                    : jdbcUrl.contains("h2") ? "org.h2.Driver"
                    : "com.mysql.cj.jdbc.Driver";
            Class.forName(driverClass);
            this.connection = DriverManager.getConnection(jdbcUrl, jdbcUser, jdbcPassword);
            //log.info("[SqlSGPersistence] 数据库连接成功: {}", jdbcUrl);
        } catch (Exception e) {
            throw new RuntimeException("数据库连接失败: " + jdbcUrl, e);
        }
    }

    private Connection getConnection() throws SQLException {
        if (connection == null || connection.isClosed()) {
            initConnection();
        }
        return connection;
    }

    // ==================== DDL ====================

    private void createTablesIfNotExists() {
        try (Connection conn = getConnection(); Statement stmt = conn.createStatement()) {
            String autoIncrement = jdbcUrl.contains("mysql") ? "AUTO_INCREMENT" : "";
            String textType = jdbcUrl.contains("mysql") ? "MEDIUMTEXT" : "TEXT";

            stmt.executeUpdate("CREATE TABLE IF NOT EXISTS scene_groups ("
                    + "scene_group_id VARCHAR(255) PRIMARY KEY,"
                    + "template_id VARCHAR(255),"
                    + "name VARCHAR(500),"
                    + "description " + textType + ","
                    + "status VARCHAR(50) NOT NULL DEFAULT 'CREATING',"
                    + "creator_id VARCHAR(255),"
                    + "creator_type VARCHAR(50),"
                    + "create_time VARCHAR(100),"
                    + "last_update_time VARCHAR(100),"
                    + "config_json " + textType + ","
                    + "llm_config_json " + textType
                    + ")");

            stmt.executeUpdate("CREATE TABLE IF NOT EXISTS scene_group_participants ("
                    + "id INTEGER PRIMARY KEY " + (jdbcUrl.contains("mysql") ? autoIncrement : "AUTOINCREMENT") + ","
                    + "scene_group_id VARCHAR(255) NOT NULL,"
                    + "participant_id VARCHAR(255),"
                    + "user_id VARCHAR(255),"
                    + "name VARCHAR(255),"
                    + "role VARCHAR(50),"
                    + "type VARCHAR(50),"
                    + "status VARCHAR(50),"
                    + "join_time VARCHAR(100)"
                    + ")");

            // ★ 参与者姓名补列(2026-09-11): 原表缺 name → 回读时以 participant_id 冒充姓名，
            //   场景组成员在选人弹窗显示为内部 id（不可读）。已存在的库走幂等 ALTER（列已存在则忽略）。
            try {
                stmt.executeUpdate("ALTER TABLE scene_group_participants ADD COLUMN name VARCHAR(255)");
            } catch (SQLException ignored) {
            }

            stmt.executeUpdate("CREATE TABLE IF NOT EXISTS scene_group_capabilities ("
                    + "id INTEGER PRIMARY KEY " + (jdbcUrl.contains("mysql") ? autoIncrement : "AUTOINCREMENT") + ","
                    + "scene_group_id VARCHAR(255) NOT NULL,"
                    + "capability_id VARCHAR(255),"
                    + "capability_name VARCHAR(500),"
                    + "status VARCHAR(50)"
                    + ")");

            stmt.executeUpdate("CREATE TABLE IF NOT EXISTS scene_group_knowledge_bindings ("
                    + "id INTEGER PRIMARY KEY " + (jdbcUrl.contains("mysql") ? autoIncrement : "AUTOINCREMENT") + ","
                    + "scene_group_id VARCHAR(255) NOT NULL,"
                    + "kb_id VARCHAR(255),"
                    + "kb_name VARCHAR(500),"
                    + "scope VARCHAR(50),"
                    + "layer VARCHAR(50),"
                    + "priority INTEGER,"
                    + "bind_time VARCHAR(100),"
                    + "activity_def_id VARCHAR(255),"
                    + "activity_inst_id VARCHAR(255),"
                    + "activity_history_id VARCHAR(255)"
                    + ")");

            // 索引
            try {
                stmt.executeUpdate("CREATE INDEX IF NOT EXISTS idx_sgp_sg ON scene_group_participants(scene_group_id)");
            } catch (SQLException ignored) {
            }
            try {
                stmt.executeUpdate("CREATE INDEX IF NOT EXISTS idx_sgc_sg ON scene_group_capabilities(scene_group_id)");
            } catch (SQLException ignored) {
            }
            try {
                stmt.executeUpdate("CREATE INDEX IF NOT EXISTS idx_sgkb_sg ON scene_group_knowledge_bindings(scene_group_id)");
            } catch (SQLException ignored) {
            }
            try {
                stmt.executeUpdate("CREATE INDEX IF NOT EXISTS idx_sg_status ON scene_groups(status)");
            } catch (SQLException ignored) {
            }

            // DDL迁移：为旧表添加activity_def_id等列
            try {
                // 检查列是否存在，不存在则添加
                try (ResultSet cols = conn.getMetaData().getColumns(null, null, "scene_group_knowledge_bindings", "activity_def_id")) {
                    if (!cols.next()) {
                        stmt.executeUpdate("ALTER TABLE scene_group_knowledge_bindings ADD COLUMN activity_def_id VARCHAR(255)");
                        stmt.executeUpdate("ALTER TABLE scene_group_knowledge_bindings ADD COLUMN activity_inst_id VARCHAR(255)");
                        stmt.executeUpdate("ALTER TABLE scene_group_knowledge_bindings ADD COLUMN activity_history_id VARCHAR(255)");
                        log.info("[SqlSGPersistence] DDL迁移完成: 添加activity_def_id/inst_id/history_id列");
                    }
                }
            } catch (SQLException e) {
                log.warn("[SqlSGPersistence] DDL迁移检查失败: {}", e.getMessage());
            }

            log.info("[SqlSGPersistence] 表结构初始化完成");
        } catch (SQLException e) {
            log.error("[SqlSGPersistence] 表结构初始化失败: {}", e.getMessage());
            throw new RuntimeException("表结构初始化失败", e);
        }
    }

    // ==================== SceneGroupPersistence Interface ====================

    @Override
    public void save(SceneGroup group) throws IOException {
        try (Connection conn = getConnection()) {
            // UPSERT scene_groups
            String upsertSql = jdbcUrl.contains("mysql")
                    ? "INSERT INTO scene_groups (scene_group_id, template_id, name, description, status, creator_id, creator_type, create_time, last_update_time, config_json, llm_config_json) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE template_id=VALUES(template_id), name=VALUES(name), description=VALUES(description), "
                    + "status=VALUES(status), creator_id=VALUES(creator_id), creator_type=VALUES(creator_type), "
                    + "last_update_time=VALUES(last_update_time), config_json=VALUES(config_json), llm_config_json=VALUES(llm_config_json)"
                    : "INSERT OR REPLACE INTO scene_groups (scene_group_id, template_id, name, description, status, creator_id, creator_type, create_time, last_update_time, config_json, llm_config_json) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

            try (PreparedStatement ps = conn.prepareStatement(upsertSql)) {
                ps.setString(1, group.getSceneGroupId());
                ps.setString(2, group.getTemplateId());
                ps.setString(3, group.getName());
                ps.setString(4, group.getDescription());
                ps.setString(5, group.getStatus().name());
                ps.setString(6, group.getCreatorId());
                ps.setString(7, group.getCreatorType().name());
                ps.setString(8, group.getCreateTime() != null ? group.getCreateTime().toString() : null);
                ps.setString(9, group.getLastUpdateTime() != null ? group.getLastUpdateTime().toString() : null);
                ps.setString(10, JSON.toJSONString(group.getAllConfig()));
                ps.setString(11, JSON.toJSONString(group.getAllLlmConfig()));
                ps.executeUpdate();
            }

            // 替换 participants
            try (PreparedStatement delPs = conn.prepareStatement("DELETE FROM scene_group_participants WHERE scene_group_id = ?")) {
                delPs.setString(1, group.getSceneGroupId());
                delPs.executeUpdate();
            }
            List<Participant> participants = group.getAllParticipants();
            if (participants != null && !participants.isEmpty()) {
                try (PreparedStatement insPs = conn.prepareStatement(
                        "INSERT INTO scene_group_participants (scene_group_id, participant_id, user_id, name, role, type, status, join_time) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
                    for (Participant p : participants) {
                        insPs.setString(1, group.getSceneGroupId());
                        insPs.setString(2, p.getParticipantId());
                        insPs.setString(3, p.getUserId());
                        insPs.setString(4, p.getName());
                        insPs.setString(5, p.getRole() != null ? p.getRole().name() : null);
                        insPs.setString(6, p.getType() != null ? p.getType().name() : null);
                        insPs.setString(7, p.getStatus() != null ? p.getStatus().name() : null);
                        insPs.setString(8, p.getJoinTime() != null ? p.getJoinTime().toString() : null);
                        insPs.addBatch();
                    }
                    insPs.executeBatch();
                }
            }

            // 替换 capabilities
            try (PreparedStatement delPs = conn.prepareStatement("DELETE FROM scene_group_capabilities WHERE scene_group_id = ?")) {
                delPs.setString(1, group.getSceneGroupId());
                delPs.executeUpdate();
            }
            var capabilities = group.getAllCapabilityBindings();
            if (capabilities != null && !capabilities.isEmpty()) {
                try (PreparedStatement insPs = conn.prepareStatement(
                        "INSERT INTO scene_group_capabilities (scene_group_id, capability_id, capability_name, status) VALUES (?, ?, ?, ?)")) {
                    for (var cap : capabilities) {
                        insPs.setString(1, group.getSceneGroupId());
                        insPs.setString(2, cap.getBindingId());
                        insPs.setString(3, cap.getCapName());
                        insPs.setString(4, cap.getStatus() != null ? cap.getStatus().name() : null);
                        insPs.addBatch();
                    }
                    insPs.executeBatch();
                }
            }

            // 替换 knowledge_bindings
            try (PreparedStatement delPs = conn.prepareStatement("DELETE FROM scene_group_knowledge_bindings WHERE scene_group_id = ?")) {
                delPs.setString(1, group.getSceneGroupId());
                delPs.executeUpdate();
            }
            List<KnowledgeBinding> kbBindings = group.getAllKnowledgeBindings();
            if (kbBindings != null && !kbBindings.isEmpty()) {
                try (PreparedStatement insPs = conn.prepareStatement(
                        "INSERT INTO scene_group_knowledge_bindings (scene_group_id, kb_id, kb_name, scope, layer, priority, bind_time, activity_def_id, activity_inst_id, activity_history_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                    for (KnowledgeBinding kb : kbBindings) {
                        insPs.setString(1, group.getSceneGroupId());
                        insPs.setString(2, kb.getKnowledgeBaseId());
                        insPs.setString(3, kb.getKnowledgeBaseName());
                        insPs.setString(4, kb.getLayer());
                        insPs.setString(5, kb.getLayer());
                        insPs.setInt(6, kb.getPriority());
                        insPs.setString(7, String.valueOf(kb.getBindTime()));
                        insPs.setString(8, kb.getActivityDefId());
                        insPs.setString(9, kb.getActivityInstId());
                        insPs.setString(10, kb.getActivityHistoryId());
                        insPs.addBatch();
                    }
                    insPs.executeBatch();
                }
            }

            log.debug("[SqlSGPersistence] 保存SceneGroup: {}", group.getSceneGroupId());
        } catch (SQLException e) {
            throw new IOException("保存SceneGroup失败: " + group.getSceneGroupId(), e);
        }
    }

    @Override
    public Optional<SceneGroup> load(String sceneGroupId) throws IOException {
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT * FROM scene_groups WHERE scene_group_id = ?")) {
            ps.setString(1, sceneGroupId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return Optional.empty();

                // 重建 SceneGroup
                SceneGroup group = new SceneGroup(
                        rs.getString("scene_group_id"),
                        rs.getString("template_id"),
                        rs.getString("creator_id"),
                        SceneGroup.CreatorType.valueOf(rs.getString("creator_type"))
                );
                group.setName(rs.getString("name"));
                group.setDescription(rs.getString("description"));

                // 恢复 Status
                String statusStr = rs.getString("status");
                if (statusStr != null) {
                    try {
                        SceneGroup.Status savedStatus = SceneGroup.Status.valueOf(statusStr);
                        if (savedStatus == SceneGroup.Status.ACTIVE) group.activate();
                        else if (savedStatus == SceneGroup.Status.SUSPENDED) group.suspend();
                        else if (savedStatus == SceneGroup.Status.ARCHIVED) group.archive();
                    } catch (IllegalArgumentException e) {
                        log.warn("[SqlSceneGroupPersistence] 恢复Status失败: {}", e.getMessage());
                    }
                }

                // 恢复 config
                String configJson = rs.getString("config_json");
                if (configJson != null && !configJson.isEmpty()) {
                    try {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> config = JSON.parseObject(configJson, Map.class);
                        if (config != null) {
                            for (Map.Entry<String, Object> entry : config.entrySet()) {
                                group.setConfig(entry.getKey(), entry.getValue());
                            }
                        }
                    } catch (Exception e) {
                        log.warn("[SqlSGPersistence] 恢复config失败: {}, error={}", sceneGroupId, e.getMessage());
                    }
                }

                // 恢复 llmConfig
                String llmConfigJson = rs.getString("llm_config_json");
                if (llmConfigJson != null && !llmConfigJson.isEmpty()) {
                    try {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> llmConfig = JSON.parseObject(llmConfigJson, Map.class);
                        if (llmConfig != null) {
                            for (Map.Entry<String, Object> entry : llmConfig.entrySet()) {
                                group.setLlmConfig(entry.getKey(), entry.getValue());
                            }
                        }
                    } catch (Exception e) {
                        log.warn("[SqlSGPersistence] 恢复llmConfig失败: {}, error={}", sceneGroupId, e.getMessage());
                    }
                }

                // 恢复 participants
                loadParticipantsIntoGroup(conn, group);

                // 恢复 knowledge_bindings
                try (PreparedStatement kbPs = conn.prepareStatement(
                        "SELECT kb_id, kb_name, scope, layer, priority, bind_time, activity_def_id, activity_inst_id, activity_history_id FROM scene_group_knowledge_bindings WHERE scene_group_id = ?")) {
                    kbPs.setString(1, sceneGroupId);
                    try (ResultSet kbRs = kbPs.executeQuery()) {
                        while (kbRs.next()) {
                            KnowledgeBinding kb = new KnowledgeBinding();
                            kb.setKnowledgeBaseId(kbRs.getString("kb_id"));
                            kb.setKnowledgeBaseName(kbRs.getString("kb_name"));
                            kb.setLayer(kbRs.getString("layer"));
                            kb.setPriority(kbRs.getInt("priority"));
                            kb.setActivityDefId(kbRs.getString("activity_def_id"));
                            kb.setActivityInstId(kbRs.getString("activity_inst_id"));
                            kb.setActivityHistoryId(kbRs.getString("activity_history_id"));
                            group.addKnowledgeBinding(kb);
                        }
                    }
                } catch (SQLException e) {
                    log.warn("[SqlSGPersistence] 恢复knowledge_bindings失败: {}, error={}", sceneGroupId, e.getMessage());
                }

                // 恢复 capabilities
                try (PreparedStatement capPs = conn.prepareStatement(
                        "SELECT capability_id, capability_name, status FROM scene_group_capabilities WHERE scene_group_id = ?")) {
                    capPs.setString(1, sceneGroupId);
                    try (ResultSet capRs = capPs.executeQuery()) {
                        while (capRs.next()) {
                            // 使用 group 的 addCapabilityBinding 方法（如果有的话），或跳过
                            log.debug("[SqlSGPersistence] 恢复capability: sg={}, cap={}", sceneGroupId, capRs.getString("capability_name"));
                        }
                    }
                } catch (SQLException e) {
                    log.warn("[SqlSGPersistence] 恢复capabilities失败: {}, error={}", sceneGroupId, e.getMessage());
                }

                return Optional.of(group);
            }
        } catch (SQLException e) {
            throw new IOException("加载SceneGroup失败: " + sceneGroupId, e);
        }
    }

    @Override
    public void delete(String sceneGroupId) throws IOException {
        try (Connection conn = getConnection()) {
            // 按 FK 顺序删除（如果数据库支持 CASCADE 则自动处理）
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM scene_group_knowledge_bindings WHERE scene_group_id = ?")) {
                ps.setString(1, sceneGroupId);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM scene_group_capabilities WHERE scene_group_id = ?")) {
                ps.setString(1, sceneGroupId);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM scene_group_participants WHERE scene_group_id = ?")) {
                ps.setString(1, sceneGroupId);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM scene_groups WHERE scene_group_id = ?")) {
                ps.setString(1, sceneGroupId);
                ps.executeUpdate();
            }
            log.info("[SqlSGPersistence] 删除SceneGroup: {}", sceneGroupId);
        } catch (SQLException e) {
            throw new IOException("删除SceneGroup失败: " + sceneGroupId, e);
        }
    }

    @Override
    public List<String> listAllSceneGroupIds() throws IOException {
        List<String> ids = new ArrayList<>();
        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT scene_group_id FROM scene_groups")) {
            while (rs.next()) {
                ids.add(rs.getString("scene_group_id"));
            }
        } catch (SQLException e) {
            throw new IOException("列出SceneGroup失败", e);
        }
        return ids;
    }

    @Override
    public void saveParticipants(String sceneGroupId, List<Participant> participants) throws IOException {
        try (Connection conn = getConnection()) {
            try (PreparedStatement delPs = conn.prepareStatement("DELETE FROM scene_group_participants WHERE scene_group_id = ?")) {
                delPs.setString(1, sceneGroupId);
                delPs.executeUpdate();
            }
            if (participants != null && !participants.isEmpty()) {
                try (PreparedStatement insPs = conn.prepareStatement(
                        "INSERT INTO scene_group_participants (scene_group_id, participant_id, user_id, name, role, type, status, join_time) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
                    for (Participant p : participants) {
                        insPs.setString(1, sceneGroupId);
                        insPs.setString(2, p.getParticipantId());
                        insPs.setString(3, p.getUserId());
                        insPs.setString(4, p.getName());
                        insPs.setString(5, p.getRole() != null ? p.getRole().name() : null);
                        insPs.setString(6, p.getType() != null ? p.getType().name() : null);
                        insPs.setString(7, p.getStatus() != null ? p.getStatus().name() : null);
                        insPs.setString(8, p.getJoinTime() != null ? p.getJoinTime().toString() : null);
                        insPs.addBatch();
                    }
                    insPs.executeBatch();
                }
            }
        } catch (SQLException e) {
            throw new IOException("保存Participants失败: " + sceneGroupId, e);
        }
    }

    @Override
    public List<Participant> loadParticipants(String sceneGroupId) throws IOException {
        List<Participant> participants = new ArrayList<>();
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT * FROM scene_group_participants WHERE scene_group_id = ?")) {
            ps.setString(1, sceneGroupId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String partId = rs.getString("participant_id");
                    String partName = rs.getString("name");
                    Participant p = new Participant(
                            partId,
                            rs.getString("user_id"),
                            (partName != null && !partName.isEmpty()) ? partName : partId,
                            Participant.Type.valueOf(rs.getString("type"))
                    );
                    String roleStr = rs.getString("role");
                    if (roleStr != null) {
                        try {
                            p.setRole(Participant.Role.valueOf(roleStr));
                        } catch (IllegalArgumentException ignored) {
                        }
                    }
                    participants.add(p);
                }
            }
        } catch (SQLException e) {
            throw new IOException("加载Participants失败: " + sceneGroupId, e);
        }
        return participants;
    }

    // ==================== Internal Helpers ====================

    private void loadParticipantsIntoGroup(Connection conn, SceneGroup group) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM scene_group_participants WHERE scene_group_id = ?")) {
            ps.setString(1, group.getSceneGroupId());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String partId = rs.getString("participant_id");
                    String partName = rs.getString("name");
                    Participant p = new Participant(
                            partId,
                            rs.getString("user_id"),
                            (partName != null && !partName.isEmpty()) ? partName : partId,
                            Participant.Type.valueOf(rs.getString("type"))
                    );
                    String roleStr = rs.getString("role");
                    if (roleStr != null) {
                        try {
                            p.setRole(Participant.Role.valueOf(roleStr));
                        } catch (IllegalArgumentException ignored) {
                        }
                    }
                    group.addParticipant(p);
                }
            }
        }
    }

    /**
     * 关闭数据库连接
     */
    public void close() {
        if (connection != null) {
            try {
                connection.close();
            } catch (SQLException e) {
                log.debug("[SqlSceneGroupPersistence] 关闭数据库连接失败: {}", e.getMessage());
            }
        }
    }
}
