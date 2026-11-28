package net.ooder.sdk.agent.installation.impl;

import net.ooder.sdk.agent.installation.InstallationSyncApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * InstallationSyncApi 实现类
 * 
 * @author Agent-SDK Team
 * @version 2.3.1
 * @since 2.3.1
 */
public class InstallationSyncApiImpl implements InstallationSyncApi {

    private static final Logger logger = LoggerFactory.getLogger(InstallationSyncApiImpl.class);

    private final Map<String, InstallationStatus> installationStatuses = new ConcurrentHashMap<>();
    private final Map<String, InstallationStatusListener> listeners = new ConcurrentHashMap<>();

    public InstallationSyncApiImpl() {
        logger.info("InstallationSyncApiImpl initialized");
    }

    @Override
    public CompletableFuture<Boolean> broadcastInstallationStatus(String sceneId, InstallationStatus status) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                logger.debug("Broadcasting installation status for scene: {}", sceneId);
                
                installationStatuses.put(sceneId, status);
                
                // 通知所有监听器
                for (InstallationStatusListener listener : listeners.values()) {
                    try {
                        listener.onStatusChanged(sceneId, status);
                    } catch (Exception e) {
                        logger.error("Error notifying listener for scene: {}", sceneId, e);
                    }
                }
                
                logger.info("Successfully broadcasted installation status for scene: {}", sceneId);
                return true;
            } catch (Exception e) {
                logger.error("Failed to broadcast installation status for scene: {}", sceneId, e);
                return false;
            }
        });
    }

    @Override
    public CompletableFuture<String> subscribeInstallationStatus(String sceneId, InstallationStatusListener listener) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                logger.debug("Subscribing to installation status for scene: {}", sceneId);
                
                String subscriptionId = "sub_" + System.currentTimeMillis();
                listeners.put(subscriptionId, listener);
                
                logger.info("Successfully subscribed to installation status for scene: {}, subscriptionId: {}", sceneId, subscriptionId);
                return subscriptionId;
            } catch (Exception e) {
                logger.error("Failed to subscribe to installation status for scene: {}", sceneId, e);
                throw new RuntimeException("Subscription failed", e);
            }
        });
    }

    @Override
    public CompletableFuture<Boolean> unsubscribeInstallationStatus(String subscriptionId) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                logger.debug("Unsubscribing from installation status: {}", subscriptionId);
                
                listeners.remove(subscriptionId);
                
                logger.info("Successfully unsubscribed from installation status: {}", subscriptionId);
                return true;
            } catch (Exception e) {
                logger.error("Failed to unsubscribe from installation status: {}", subscriptionId, e);
                return false;
            }
        });
    }

    @Override
    public CompletableFuture<Boolean> syncInstallationStatus(String sceneId, String targetAgentId) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                logger.debug("Syncing installation status for scene: {} to agent: {}", sceneId, targetAgentId);
                
                InstallationStatus status = installationStatuses.get(sceneId);
                if (status == null) {
                    logger.warn("No installation status found for scene: {}", sceneId);
                    return false;
                }

                // ★ L3 执行体目录层（2026-09-11 A2A 跨层重构）：A2AClient 已随协议层下沉/删除，
                //   本方法不再具备跨 Agent 同步能力，显式降级为未实现，避免静默假成功。
                // TODO: 待 L2 协议层（net.ooder.a2a）提供对外发送端口后重新接线。
                logger.warn("Installation status sync not implemented: sceneId={}, targetAgentId={}",
                        sceneId, targetAgentId);
                return false;
            } catch (Exception e) {
                logger.error("Failed to sync installation status for scene: {} to agent: {}", sceneId, targetAgentId, e);
                return false;
            }
        });
    }

    @Override
    public CompletableFuture<InstallationStatus> getInstallationStatus(String sceneId) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                logger.debug("Getting installation status for scene: {}", sceneId);
                
                InstallationStatus status = installationStatuses.getOrDefault(sceneId, createDefaultStatus(sceneId));
                
                logger.debug("Retrieved installation status for scene: {}", sceneId);
                return status;
            } catch (Exception e) {
                logger.error("Failed to get installation status for scene: {}", sceneId, e);
                throw new RuntimeException("Failed to get installation status", e);
            }
        });
    }

    private InstallationStatus createDefaultStatus(String sceneId) {
        InstallationStatus status = new InstallationStatus();
        status.setSceneId(sceneId);
        status.setState("UNKNOWN");
        status.setProgress(0);
        status.setTimestamp(System.currentTimeMillis());
        return status;
    }
}
