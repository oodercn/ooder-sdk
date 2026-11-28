package net.ooder.a2a.store;

import com.alibaba.fastjson2.JSON;
import net.ooder.a2a.A2AMessage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * ★ 2026-09-12（A2A 落地 Step 4）：A2A 消息持久化（本地 SQLite）。
 *
 * <p><b>为什么需要</b>：L2 协议栈此前消息**全内存**（仅 {@code conversations} 里存历史），进程重启即丢，
 * A2A 消息流面板与"失败可见性"都无从谈起（失败当前只在服务端日志）。本类把每一条出站/入站消息
 * 落到 SQLite，状态随协议主链推进（{@code SENT → LOCAL_CONSUMED / PUBLISHED / UNDELIVERABLE / FAILED}）。</p>
 *
 * <p><b>选型与目录策略</b>：与 {@code net.ooder.studio.chat.flow.FlowDefSqliteCache} 同源，但
 * <b>目录可配置</b>（★ D12 修复，2026-09-18）—— 此前硬编码 {@code {user.dir}/data/studio-db}，
 * 导致<b>同机多实例共用同一份消息库</b>：跨节点投递的两侧 {@code /messages} 返回同一批行、
 * 无法按节点区分归属；且违反部署红线"独立实例必须独立数据目录"。</p>
 *
 * <p><b>目录解析顺序</b>（先命中者生效）：</p>
 * <ol>
 *   <li>{@code setStoreDir(...)} 程序化注入（非 Spring 宿主的显式出口）；</li>
 *   <li>{@code ooder.a2a.store.dir}（{@code -D} 或 yml；经 {@code @Value} 并入）；</li>
 *   <li>{@code studio.instance.data.dir}（全仓既有"实例数据目录"约定 —— 实例只要声明了自己的数据目录，
 *       A2A 消息库即自动随实例隔离，无需额外配置）；</li>
 *   <li>存量默认 {@code {user.dir}/data/studio-db}（<b>零配置零变化</b>）；</li>
 *   <li>不可写时回落 {@code {user.home}/.ooder}。</li>
 * </ol>
 *
 * <p><b>迁移提示</b>：若宿主原先未声明实例数据目录、现改为声明，则 A2A 历史将留在旧库文件
 * （新库从空开始）—— 属预期行为，需要历史时请一并迁移 {@code a2a-message.db}。</p>
 *
 * <p><b>健壮性铁律</b>：持久化是**旁路观测**，任何异常只 WARN、绝不抛出 —— 落库失败不得影响协议主链。</p>
 *
 * @author Ooder Team
 */
@Component
public class A2AMessageStore {

    private static final Logger log = LoggerFactory.getLogger(A2AMessageStore.class);

    private static final String DB_NAME = "a2a-message.db";

    /** ★ D12：显式配置的存储目录（为空则走后续回落链）。 */
    @Value("${ooder.a2a.store.dir:}")
    private String configuredStoreDir;

    /** ★ D12：程序化注入出口（非 Spring 宿主可用；优先级最高）。 */
    private volatile String storeDirOverride;

    private volatile String dbUrl;

    /** 目录来源（仅用于日志取证：回答"这份库到底在哪、为什么在那"）。 */
    private volatile String dirSource = "unresolved";

    /**
     * ★ D12：初始化从构造器移到 {@code @PostConstruct} —— 构造器阶段 {@code @Value} 尚未注入，
     * 配置永远读不到（这正是原实现"看似可配、实则只能硬编码"的根因）。
     */
    @PostConstruct
    public void init() {
        String dir = resolveDir();
        this.dbUrl = "jdbc:sqlite:" + new File(dir, DB_NAME).getAbsolutePath()
            + "?journal_mode=WAL&synchronous=NORMAL&busy_timeout=30000";
        initSchema();
        log.info("[A2AMessageStore] 就绪: {} (dirSource={})", dbUrl, dirSource);
    }

    /** ★ D12：供非 Spring 宿主显式指定存储目录。 */
    public void setStoreDir(String dir) {
        this.storeDirOverride = dir;
    }

    /** 当前库 URL（运维可观测）。 */
    public String getDbUrl() {
        return dbUrl;
    }

    /**
     * 解析存储目录并按需创建/写探测；全程不抛异常（失败降级到 {@code {user.home}/.ooder}）。
     */
    private String resolveDir() {
        String candidate = firstNonBlank(storeDirOverride, configuredStoreDir,
            System.getProperty("ooder.a2a.store.dir"),
            System.getProperty("studio.instance.data.dir"));
        if (candidate == null) {
            candidate = new File(System.getProperty("user.dir"), "data/studio-db").getPath();
            dirSource = "legacy-default";
        } else {
            dirSource = (candidate.equals(storeDirOverride) ? "setter"
                : candidate.equals(configuredStoreDir) ? "ooder.a2a.store.dir" : "studio.instance.data.dir");
        }
        File d = new File(candidate);
        if (!d.isAbsolute()) {
            d = new File(System.getProperty("user.dir", "."), candidate);
        }
        String dir = d.getAbsolutePath();
        if (mkdirAndProbe(dir)) {
            return dir;
        }
        String fallback = new File(System.getProperty("user.home"), ".ooder").getAbsolutePath();
        log.warn("[A2AMessageStore] 目录不可写，回落 {} → {}", dir, fallback);
        dirSource = dirSource + "->fallback";
        mkdirAndProbe(fallback);
        return fallback;
    }

    /** 建目录 + 写探测；返回是否可用。 */
    private static boolean mkdirAndProbe(String dir) {
        File d = new File(dir);
        if (!d.exists() && !d.mkdirs()) {
            return false;
        }
        File probe = new File(d, ".write-probe-" + System.currentTimeMillis());
        try {
            if (!probe.createNewFile()) {
                return false;
            }
            probe.delete();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.trim().isEmpty()) {
                return v.trim();
            }
        }
        return null;
    }

    private void initSchema() {
        try (Connection c = conn(); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS a2a_message ("
                + " id TEXT PRIMARY KEY,"
                + " message_id TEXT,"
                + " conversation_id TEXT,"
                + " scene_group_id TEXT,"
                + " from_agent_id TEXT,"
                + " to_agent_id TEXT,"
                + " target_node_id TEXT,"
                + " message_type TEXT,"
                + " direction TEXT,"
                + " status TEXT,"
                + " error TEXT,"
                + " payload_json TEXT,"
                + " created_at INTEGER,"
                + " updated_at INTEGER)");
            st.execute("CREATE INDEX IF NOT EXISTS idx_a2a_msg_conv ON a2a_message(conversation_id, created_at)");
            st.execute("CREATE INDEX IF NOT EXISTS idx_a2a_msg_agent ON a2a_message(to_agent_id, created_at)");
        } catch (Exception e) {
            log.warn("[A2AMessageStore] 初始化失败(持久化降级，协议主链不受影响): {}", e.getMessage());
        }
    }

    private Connection conn() throws Exception {
        String url = dbUrl;
        if (url == null) {
            // ★ D12：init() 未执行（例如非 Spring 宿主既未托管也未显式初始化）——
            // 显式失败而非 NPE；调用方均已 catch 并 WARN 降级，不影响协议主链。
            throw new IllegalStateException(
                "A2AMessageStore 未初始化：请由 Spring 容器管理，或显式调用 init()/setStoreDir()");
        }
        Class.forName("org.sqlite.JDBC");
        return DriverManager.getConnection(url);
    }

    /**
     * 落一条新消息行（direction/status 为初始态）。
     *
     * @param m         消息
     * @param direction SEND（出站）/ RECV（入站）
     * @param status    初始状态（SENT / RECV）
     * @param error     错误原因（可空）
     */
    public void save(A2AMessage m, String direction, String status, String error) {
        if (m == null) {
            return;
        }
        long now = System.currentTimeMillis();
        try (Connection c = conn();
             PreparedStatement ps = c.prepareStatement(
                 "INSERT OR REPLACE INTO a2a_message(id, message_id, conversation_id, scene_group_id,"
                     + " from_agent_id, to_agent_id, target_node_id, message_type, direction, status,"
                     + " error, payload_json, created_at, updated_at)"
                     + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
            ps.setString(1, UUID.randomUUID().toString().replace("-", ""));
            ps.setString(2, m.getMessageId());
            ps.setString(3, m.getConversationId());
            ps.setString(4, m.getSceneGroupId());
            ps.setString(5, m.getFromAgentId());
            ps.setString(6, m.getToAgentId());
            ps.setString(7, m.getTargetNodeId());
            ps.setString(8, m.getMessageType() != null ? m.getMessageType().name() : null);
            ps.setString(9, direction);
            ps.setString(10, status);
            ps.setString(11, error);
            ps.setString(12, toJson(m.getPayload()));
            ps.setLong(13, now);
            ps.setLong(14, now);
            ps.executeUpdate();
        } catch (Exception e) {
            log.warn("[A2AMessageStore] save 失败(不影响协议主链): messageId={}, err={}", m.getMessageId(), e.getMessage());
        }
    }

    /**
     * 按 messageId（+ direction）推进状态。
     *
     * @param messageId A2A messageId
     * @param direction SEND / RECV（可空 = 不限定方向）
     * @param status    新状态
     * @param error     错误原因（可空）
     */
    public void updateStatus(String messageId, String direction, String status, String error) {
        if (messageId == null) {
            return;
        }
        String sql = "UPDATE a2a_message SET status=?, error=?, updated_at=? WHERE message_id=?";
        if (direction != null && !direction.isEmpty()) {
            sql += " AND direction=?";
        }
        try (Connection c = conn();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, status);
            ps.setString(2, error);
            ps.setLong(3, System.currentTimeMillis());
            ps.setString(4, messageId);
            if (direction != null && !direction.isEmpty()) {
                ps.setString(5, direction);
            }
            ps.executeUpdate();
        } catch (Exception e) {
            log.warn("[A2AMessageStore] updateStatus 失败(不影响协议主链): messageId={}, err={}", messageId, e.getMessage());
        }
    }

    /**
     * 最近消息（倒序）。
     *
     * @param conversationId 会话过滤（可空）
     * @param agentId        执行体过滤（可空）—— 命中 {@code to_agent_id} 或 {@code from_agent_id}
     * @param limit          条数（1..500）
     * @return 行 Map（列名原样，snake_case）；异常返回空列表
     */
    public List<Map<String, Object>> recent(String conversationId, String agentId, int limit) {
        int n = Math.max(1, Math.min(limit, 500));
        List<Map<String, Object>> rows = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT * FROM a2a_message WHERE 1=1");
        List<String> params = new ArrayList<>();
        if (conversationId != null && !conversationId.isEmpty()) {
            sql.append(" AND conversation_id=?");
            params.add(conversationId);
        }
        if (agentId != null && !agentId.isEmpty()) {
            sql.append(" AND (to_agent_id=? OR from_agent_id=?)");
            params.add(agentId);
            params.add(agentId);
        }
        sql.append(" ORDER BY created_at DESC LIMIT ?");
        try (Connection c = conn();
             PreparedStatement ps = c.prepareStatement(sql.toString())) {
            int i = 1;
            for (String p : params) {
                ps.setString(i++, p);
            }
            ps.setInt(i, n);
            try (ResultSet rs = ps.executeQuery()) {
                ResultSetMetaData md = rs.getMetaData();
                int cols = md.getColumnCount();
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int col = 1; col <= cols; col++) {
                        row.put(md.getColumnLabel(col), rs.getObject(col));
                    }
                    rows.add(row);
                }
            }
        } catch (Exception e) {
            log.warn("[A2AMessageStore] recent 失败(返回空): conv={}, agent={}, err={}",
                    conversationId, agentId, e.getMessage());
        }
        return rows;
    }

    /**
     * ★ 2026-09-13（方案 A 收敛 A2A 双持久化）：按 {@code messageId} 取**权威态最新一条**。
     *
     * <p>背景：A2A 记录存在两条持久化链（协议侧 {@code a2a_message} = 状态权威；会话侧
     * {@code channel=a2a_record} = 只读投影）。会话侧改为**仅存引用**后，回读需按 {@code messageId}
     * 从协议侧补全权威 {@code status/error/targetNodeId} —— 本方法是该补全的唯一查询口径。</p>
     *
     * <p>关键点：同一 {@code messageId} 可能有多行（出站 {@code SEND} 与入站 {@code RECV} 各写一行，
     * 状态推进仅就地 UPDATE 原行），故**按 {@code created_at} 倒序取最新**，并在返回行里带
     * {@code direction} 供调用方区分来路。</p>
     *
     * @param messageId A2A 协议侧 messageId
     * @return 行 Map（列名原样 snake_case，含 {@code direction}）；无记录或异常返回 {@code null}
     */
    public Map<String, Object> byMessageId(String messageId) {
        if (messageId == null || messageId.isEmpty()) {
            return null;
        }
        String sql = "SELECT * FROM a2a_message WHERE message_id=? ORDER BY created_at DESC LIMIT 1";
        try (Connection c = conn();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, messageId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                ResultSetMetaData md = rs.getMetaData();
                int cols = md.getColumnCount();
                Map<String, Object> row = new LinkedHashMap<>();
                for (int col = 1; col <= cols; col++) {
                    row.put(md.getColumnLabel(col), rs.getObject(col));
                }
                return row;
            }
        } catch (Exception e) {
            log.warn("[A2AMessageStore] byMessageId 失败(返回 null): messageId={}, err={}", messageId, e.getMessage());
            return null;
        }
    }

    private String toJson(Object payload) {
        if (payload == null) {
            return null;
        }
        try {
            return JSON.toJSONString(payload);
        } catch (Exception e) {
            return String.valueOf(payload);
        }
    }
}
