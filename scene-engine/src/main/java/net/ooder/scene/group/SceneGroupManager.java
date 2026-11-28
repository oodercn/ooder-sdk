package net.ooder.scene.group;

import net.ooder.scene.autoconfigure.SceneEngineProperties;
import net.ooder.scene.event.SceneEventPublisher;
import net.ooder.scene.event.SceneEventType;
import net.ooder.scene.event.scenegroup.SceneGroupAuditEvent;
import net.ooder.scene.group.persistence.SceneGroupPersistence;
import net.ooder.scene.participant.Participant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;

/**
 * 场景组管理器
 *
 * <p>SE原生的场景组管理器，负责管理所有场景组的生命周期和状态。</p>
 *
 * <h3>核心职责：</h3>
 * <ul>
 *   <li>场景组的创建、销毁</li>
 *   <li>场景组的激活、暂停</li>
 *   <li>参与者心跳检测</li>
 *   <li>场景组状态维护</li>
 * </ul>
 *
 * @author SE Team
 * @version 2.3.1
 * @since 2.3.1
 */
@Component
@ConditionalOnProperty(prefix = "scene.engine.group", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SceneGroupManager {

    private static final Logger logger = LoggerFactory.getLogger(SceneGroupManager.class);

    /**
     * 场景组存储
     */
    private final Map<String, SceneGroup> sceneGroups = new ConcurrentHashMap<>();

    /**
     * 模板ID索引
     */
    private final Map<String, List<SceneGroup>> templateIndex = new ConcurrentHashMap<>();

    /**
     * 调度器
     */
    private ScheduledExecutorService scheduler;

    /**
     * 事件发布器
     */
    private final SceneEventPublisher eventPublisher;

    /**
     * 持久化接口（可选），启用后 SceneGroup 创建/销毁时自动持久化，启动时自动恢复
     */
    private SceneGroupPersistence persistence;

    /**
     * 心跳检查间隔（秒）
     */
    private int heartbeatCheckInterval = 60;

    /**
     * 心跳超时时间（秒）
     */
    private int heartbeatTimeout = 300;

    public SceneGroupManager(SceneEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    @Autowired(required = false)
    public void setSceneEngineProperties(SceneEngineProperties properties) {
        this.sceneEngineProperties = properties;
    }

    private SceneEngineProperties sceneEngineProperties;

    @PostConstruct
    public void init() {
        logger.info("初始化 SceneGroupManager");

        // 如果持久化接口未被外部注入，按优先级自动创建
        if (persistence == null) {
            // 优先尝试 SQL 持久化
            try {
                String jdbcUrl = null;
                if (sceneEngineProperties != null) {
                    jdbcUrl = sceneEngineProperties.getDatasource().getJdbcUrl();
                }
                if (jdbcUrl == null || jdbcUrl.isEmpty()) {
                    jdbcUrl = System.getProperty("scene.engine.db.url",
                            System.getenv().getOrDefault("SCENE_ENGINE_DB_URL", "jdbc:sqlite:./data/studio-db/studio.db"));
                }
                persistence = new net.ooder.scene.group.persistence.SqlSceneGroupPersistence(jdbcUrl);
                logger.info("[SceneGroupManager] 使用 SQL 持久化: {}", jdbcUrl);
            } catch (Exception sqlEx) {
                logger.warn("[SceneGroupManager] SQL 持久化不可用，降级到 YAML: {}", sqlEx.getMessage());
                try {
                    persistence = new net.ooder.scene.group.persistence.SceneGroupPersistenceImpl();
                    logger.info("[SceneGroupManager] 降级使用 YAML 持久化");
                } catch (Exception yamlEx) {
                    logger.warn("[SceneGroupManager] YAML 持久化也不可用: {}", yamlEx.getMessage());
                }
            }
        }

        // 从持久化恢复 SceneGroup
        restoreFromPersistence();

        scheduler = Executors.newScheduledThreadPool(2, r -> {
            Thread t = new Thread(r, "SceneGroup-Scheduler");
            t.setDaemon(true);
            return t;
        });

        // 启动心跳检测任务
        scheduler.scheduleAtFixedRate(
                this::checkHeartbeats,
                heartbeatCheckInterval,
                heartbeatCheckInterval,
                TimeUnit.SECONDS
        );

        // 启动状态维护任务
        scheduler.scheduleAtFixedRate(
                this::maintainStatus,
                30,
                30,
                TimeUnit.SECONDS
        );
    }

    @PreDestroy
    public void destroy() {
        logger.info("销毁 SceneGroupManager");
        if (scheduler != null) {
            scheduler.shutdown();
            try {
                if (!scheduler.awaitTermination(5, TimeUnit.SECONDS)) {
                    scheduler.shutdownNow();
                }
            } catch (InterruptedException e) {
                scheduler.shutdownNow();
            }
        }

        // 清理所有场景组
        sceneGroups.clear();
        templateIndex.clear();
    }

    // ========== 场景组管理 ==========

    /**
     * 创建场景组
     */
    public SceneGroup createSceneGroup(String sceneGroupId, String templateId, String creatorId,
                                       SceneGroup.CreatorType creatorType) {
        SceneGroup sceneGroup = new SceneGroup(sceneGroupId, templateId, creatorId, creatorType);
        SceneGroup existing = sceneGroups.putIfAbsent(sceneGroupId, sceneGroup);
        if (existing != null) {
            logger.debug("SceneGroup already exists, returning existing: {}", sceneGroupId);
            return existing;
        }

        templateIndex.computeIfAbsent(templateId, k -> new CopyOnWriteArrayList<>()).add(sceneGroup);

        logger.info("Created SceneGroup: {}", sceneGroupId);

        // 持久化
        persistSceneGroup(sceneGroup);

        publishAuditEvent(SceneEventType.SCENE_GROUP_CREATED, sceneGroupId, null, creatorId, null, true);

        return sceneGroup;
    }

    /**
     * 获取场景组
     */
    public SceneGroup getSceneGroup(String sceneGroupId) {
        return sceneGroups.get(sceneGroupId);
    }

    /**
     * 获取所有场景组
     */
    public List<SceneGroup> getAllSceneGroups() {
        return Collections.unmodifiableList(new ArrayList<>(sceneGroups.values()));
    }

    /**
     * 获取模板下的所有场景组
     */
    public List<SceneGroup> getSceneGroupsByTemplate(String templateId) {
        return templateIndex.getOrDefault(templateId, Collections.emptyList());
    }

    /**
     * 激活场景组
     */
    public boolean activateSceneGroup(String sceneGroupId) {
        SceneGroup sceneGroup = sceneGroups.get(sceneGroupId);
        if (sceneGroup == null) {
            return false;
        }

        boolean success = sceneGroup.activate();
        if (success) {
            logger.info("Activated SceneGroup: {}", sceneGroupId);
            persistSceneGroup(sceneGroup);
            publishAuditEvent(SceneEventType.SCENE_GROUP_ACTIVATED, sceneGroupId, null, null, null, true);
        }
        return success;
    }

    /**
     * 暂停场景组
     */
    public boolean suspendSceneGroup(String sceneGroupId) {
        SceneGroup sceneGroup = sceneGroups.get(sceneGroupId);
        if (sceneGroup == null) {
            return false;
        }

        boolean success = sceneGroup.suspend();
        if (success) {
            logger.info("Suspended SceneGroup: {}", sceneGroupId);
            persistSceneGroup(sceneGroup);
            publishAuditEvent(SceneEventType.SCENE_GROUP_SUSPENDED, sceneGroupId, null, null, null, true);
        }
        return success;
    }

    /**
     * 销毁场景组
     */
    public boolean destroySceneGroup(String sceneGroupId) {
        SceneGroup sceneGroup = sceneGroups.get(sceneGroupId);
        if (sceneGroup == null) {
            return false;
        }

        boolean success = sceneGroup.startDestroying();
        if (success) {
            sceneGroup.finishDestroying();
            sceneGroups.remove(sceneGroupId);

            // 持久化删除
            deletePersistedSceneGroup(sceneGroupId);

            List<SceneGroup> groups = templateIndex.get(sceneGroup.getTemplateId());
            if (groups != null) {
                groups.remove(sceneGroup);
            }

            logger.info("Destroyed SceneGroup: {}", sceneGroupId);
            publishAuditEvent(SceneEventType.SCENE_GROUP_DESTROYED, sceneGroupId, null, null, null, true);
        }
        return success;
    }

    // ========== 参与者管理 ==========

    /**
     * 添加参与者
     */
    public boolean addParticipant(String sceneGroupId, Participant participant) {
        SceneGroup sceneGroup = sceneGroups.get(sceneGroupId);
        if (sceneGroup == null) {
            return false;
        }

        boolean success = sceneGroup.addParticipant(participant);
        if (success) {
            logger.info("Added participant {} to SceneGroup {}",
                    participant.getParticipantId(), sceneGroupId);
            publishAuditEvent(SceneEventType.SCENE_GROUP_PARTICIPANT_ADDED,
                    sceneGroupId, null, null, participant.getParticipantId(), true);
        }
        return success;
    }

    /**
     * 移除参与者
     */
    public boolean removeParticipant(String sceneGroupId, String participantId) {
        SceneGroup sceneGroup = sceneGroups.get(sceneGroupId);
        if (sceneGroup == null) {
            return false;
        }

        boolean success = sceneGroup.removeParticipant(participantId);
        if (success) {
            logger.info("Removed participant {} from SceneGroup {}",
                    participantId, sceneGroupId);
            publishAuditEvent(SceneEventType.SCENE_GROUP_PARTICIPANT_REMOVED,
                    sceneGroupId, null, null, participantId, true);
        }
        return success;
    }

    /**
     * 获取参与者
     */
    public Participant getParticipant(String sceneGroupId, String participantId) {
        SceneGroup sceneGroup = sceneGroups.get(sceneGroupId);
        if (sceneGroup == null) {
            return null;
        }
        return sceneGroup.getParticipant(participantId);
    }

    /**
     * 获取场景组事件日志
     *
     * @param sceneGroupId 场景组ID
     * @param limit        限制条数
     * @return 事件日志列表
     */
    public List<SceneGroupEvent> getEventLog(String sceneGroupId, int limit) {
        SceneGroup sceneGroup = sceneGroups.get(sceneGroupId);
        if (sceneGroup == null) {
            return new ArrayList<>();
        }
        return sceneGroup.getEventLog(limit);
    }

    /**
     * 获取用户参与的所有场景组
     *
     * @param userId 用户ID
     * @return 场景组列表
     */
    public List<SceneGroup> getUserSceneGroups(String userId) {
        List<SceneGroup> result = new ArrayList<>();
        for (SceneGroup group : sceneGroups.values()) {
            Participant participant = group.getParticipant(userId);
            if (participant != null) {
                result.add(group);
            }
        }
        return result;
    }

    // ========== 私有方法 ==========

    /**
     * 检查心跳
     */
    private void checkHeartbeats() {
        long now = System.currentTimeMillis() / 1000;

        for (SceneGroup sceneGroup : sceneGroups.values()) {
            for (Participant participant : sceneGroup.getAllParticipants()) {
                if (participant.getStatus() == Participant.Status.ACTIVE) {
                    // 检查是否超时
                    if (!participant.isOnline()) {
                        // 心跳超时，标记为离线
                        logger.warn("Participant {} in SceneGroup {} heartbeat timeout",
                                participant.getParticipantId(), sceneGroup.getSceneGroupId());
                        // 可以在这里触发离线事件
                    }
                }
            }
        }
    }

    /**
     * 维护状态
     */
    private void maintainStatus() {
        long nowEpochSec = System.currentTimeMillis() / 1000;
        // ★ P0-2: 核心场景组白名单（系统级常驻，不参与自动清理）
        java.util.Set<String> coreGroupIds = new java.util.HashSet<>(java.util.Arrays.asList(
            "SG-UNDERSTAND", "SG-DESIGN", "SG-GENERATE", "SG-QUALITY", "SG-INTEGRATE",
            "SG-DICTIONARY", "SG-ORCHESTRATION", "SG-VIEW-DEFAULTS", "SG-INTERACTION"
        ));
        for (SceneGroup sceneGroup : sceneGroups.values()) {
            String gid = sceneGroup.getSceneGroupId();
            // 核心场景组跳过自动清理
            if (coreGroupIds.contains(gid)) continue;
            long lastUpdateSec = (sceneGroup.getLastUpdateTime() != null)
                    ? sceneGroup.getLastUpdateTime().getEpochSecond() : 0;
            long idleSec = nowEpochSec - lastUpdateSec;
            // 检查场景组是否需要清理
            if (sceneGroup.getStatus() == SceneGroup.Status.DESTROYED) {
                // 已经销毁的场景组，从内存中移除
                if (lastUpdateSec < nowEpochSec - 3600) { // 1小时后清理
                    sceneGroups.remove(gid);
                    logger.info("Cleaned up destroyed SceneGroup: {}", gid);
                }
            }
            //  SceneGroup 检测：CREATING 状态超过 30 分钟未激活，自动归档
            else if (sceneGroup.getStatus() == SceneGroup.Status.CREATING) {
                long creatingDurationSec = nowEpochSec - sceneGroup.getCreateTime().getEpochSecond();
                if (creatingDurationSec > 1800) { // 30分钟
                    try {
                        sceneGroup.archive();
                        logger.debug("[SceneGroupManager] CREATING自动归档: id={}, duration={}s", gid, creatingDurationSec);
                    } catch (Exception e) {
                        logger.warn("[SceneGroupManager] 归档失败: id={}, error={}", gid, e.getMessage());
                    }
                }
            }
            // ★ P0-2 新增: ACTIVE 状态超过 2 小时未活动 → 自动暂停（释放运行时资源）
            else if (sceneGroup.getStatus() == SceneGroup.Status.ACTIVE && idleSec > 7200) {
                try {
                    sceneGroup.suspend();
                    logger.info("[P0-2] ACTIVE自动暂停(闲置2h+): id={}, idleSec={}", gid, idleSec);
                } catch (Exception e) {
                    logger.warn("[P0-2] 暂停失败: id={}, error={}", gid, e.getMessage());
                }
            }
            // ★ P0-2 新增: SUSPENDED 状态超过 4 小时未活动 → 自动归档
            else if (sceneGroup.getStatus() == SceneGroup.Status.SUSPENDED && idleSec > 14400) {
                try {
                    sceneGroup.archive();
                    logger.info("[P0-2] SUSPENDED自动归档(闲置4h+): id={}, idleSec={}", gid, idleSec);
                } catch (Exception e) {
                    logger.warn("[P0-2] 归档失败: id={}, error={}", gid, e.getMessage());
                }
            }
            // ★ P0-2 新增: ARCHIVED 状态超过 24 小时 → 自动销毁并清理
            else if (sceneGroup.getStatus() == SceneGroup.Status.ARCHIVED && idleSec > 86400) {
                try {
                    sceneGroup.startDestroying();
                    sceneGroup.finishDestroying();
                    sceneGroups.remove(gid);
                    logger.info("[P0-2] ARCHIVED自动销毁清理(闲置24h+): id={}", gid);
                } catch (Exception e) {
                    logger.warn("[P0-2] 销毁失败: id={}, error={}", gid, e.getMessage());
                }
            }
        }
    }

    // ========== SeSceneGroup 管理 ==========

    private final Map<String, SeSceneGroup> seSceneGroups = new ConcurrentHashMap<>();

    /**
     * 获取 SE 简化版 SceneGroup
     */
    public SeSceneGroup getSeSceneGroupRef(String sceneGroupId) {
        return seSceneGroups.get(sceneGroupId);
    }

    /**
     * 获取或创建 SE 简化版 SceneGroup
     */
    public SeSceneGroup getOrCreateSeSceneGroup(String sdkSceneGroupId, String sceneId) {
        return seSceneGroups.computeIfAbsent(sdkSceneGroupId,
                id -> new SeSceneGroup(id, sceneId));
    }

    /**
     * 移除 SE 简化版 SceneGroup
     */
    public void removeSeSceneGroup(String sceneGroupId) {
        seSceneGroups.remove(sceneGroupId);
    }

    private void publishAuditEvent(SceneEventType eventType, String groupId, String groupName,
                                   String operatorId, String participantId, boolean success) {
        if (eventPublisher != null) {
            SceneGroupAuditEvent event = SceneGroupAuditEvent.builder()
                    .source(this)
                    .eventType(eventType)
                    .groupId(groupId)
                    .groupName(groupName)
                    .operatorId(operatorId)
                    .participantId(participantId)
                    .success(success)
                    .build();
            eventPublisher.publish(event);
        }
    }

    // ========== 持久化方法 ==========

    /**
     * 设置持久化接口（由 Spring 配置或手动注入）
     * 设置后自动触发从持久化恢复 SceneGroup
     */
    public void setPersistence(SceneGroupPersistence persistence) {
        this.persistence = persistence;
        // 延迟注入时，补充触发恢复（@PostConstruct 时 persistence 尚未设置）
        restoreFromPersistence();
    }

    /**
     * 从持久化恢复 SceneGroup（启动时调用）
     */
    private void restoreFromPersistence() {
        if (persistence == null) {
            logger.info("[SceneGroupManager] 持久化接口未设置，跳过恢复");
            return;
        }
        try {
            List<String> ids = persistence.listAllSceneGroupIds();
            if (ids == null || ids.isEmpty()) {
                logger.info("[SceneGroupManager] 持久化中无 SceneGroup 需要恢复");
                return;
            }
            int restored = 0;
            for (String id : ids) {
                try {
                    SceneGroup group = persistence.load(id).orElse(null);
                    if (group != null && !sceneGroups.containsKey(id)) {
                        sceneGroups.put(id, group);
                        templateIndex.computeIfAbsent(group.getTemplateId(), k -> new CopyOnWriteArrayList<>()).add(group);
                        restored++;
                    }
                } catch (Exception e) {
                    logger.warn("[SceneGroupManager] 恢复 SceneGroup 失败: id={}, error={}", id, e.getMessage());
                }
            }
            logger.info("[SceneGroupManager] 从持久化恢复了 {} 个 SceneGroup", restored);
        } catch (Exception e) {
            logger.warn("[SceneGroupManager] 持久化恢复异常: {}", e.getMessage());
        }
    }

    /**
     * 手动持久化指定 SceneGroup（供外部调用者在 config 变更后触发）
     */
    public void saveSceneGroup(String sceneGroupId) {
        SceneGroup group = sceneGroups.get(sceneGroupId);
        if (group != null) {
            persistSceneGroup(group);
        }
    }

    /**
     * 持久化 SceneGroup（创建/更新时调用）
     */
    private void persistSceneGroup(SceneGroup sceneGroup) {
        if (persistence == null) return;
        try {
            persistence.save(sceneGroup);
        } catch (Exception e) {
            logger.warn("[SceneGroupManager] SceneGroup持久化失败: id={}, error={}", sceneGroup.getSceneGroupId(), e.getMessage());
        }
    }

    /**
     * 删除持久化的 SceneGroup（销毁时调用）
     */
    private void deletePersistedSceneGroup(String sceneGroupId) {
        if (persistence == null) return;
        try {
            persistence.delete(sceneGroupId);
        } catch (Exception e) {
            logger.warn("[SceneGroupManager] SceneGroup持久化删除失败: id={}, error={}", sceneGroupId, e.getMessage());
        }
    }
}
