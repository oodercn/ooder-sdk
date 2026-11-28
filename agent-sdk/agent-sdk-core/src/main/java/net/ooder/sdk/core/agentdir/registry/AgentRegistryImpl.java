package net.ooder.sdk.core.agentdir.registry;

import net.ooder.sdk.agentdir.AgentInfo;
import net.ooder.sdk.agentdir.registry.AgentRegistry;
import net.ooder.sdk.agentdir.registry.AgentRegistry.DiscoveryCriteria;
import net.ooder.sdk.agentdir.registry.AgentRegistry.RegistrationResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * ★ L3 执行体目录层（2026-09-11 A2A 跨层重构）：只做 Agent/能力目录与注册心跳，不含消息协议（协议层见 net.ooder.a2a）。
 */
public class AgentRegistryImpl implements AgentRegistry {

    private static final Logger log = LoggerFactory.getLogger(AgentRegistryImpl.class);

    private static final long HEARTBEAT_TIMEOUT = 120000;

    private final Map<String, AgentInfo> agents = new ConcurrentHashMap<>();
    private final Map<String, Long> heartbeatTimestamps = new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "agent-registry-cleanup");
        t.setDaemon(true);
        return t;
    });

    private volatile boolean running = false;

    public AgentRegistryImpl() {
    }

    public void start() {
        if (!running) {
            running = true;
            scheduler.scheduleAtFixedRate(this::cleanupStaleAgents, 60, 60, TimeUnit.SECONDS);
            log.info("[AgentRegistry] Started with heartbeat timeout {}ms", HEARTBEAT_TIMEOUT);
        }
    }

    public void stop() {
        if (running) {
            running = false;
            scheduler.shutdown();
            log.info("[AgentRegistry] Stopped");
        }
    }

    @Override
    public CompletableFuture<RegistrationResult> register(AgentInfo agentInfo) {
        return CompletableFuture.supplyAsync(() -> {
            RegistrationResult result = new RegistrationResult();
            try {
                if (agentInfo == null || agentInfo.getAgentId() == null) {
                    result.setSuccess(false);
                    result.setErrorMessage("AgentInfo or agentId is null");
                    return result;
                }

                agents.put(agentInfo.getAgentId(), agentInfo);
                heartbeatTimestamps.put(agentInfo.getAgentId(), System.currentTimeMillis());

                result.setSuccess(true);
                result.setAgentId(agentInfo.getAgentId());
                result.setToken(generateToken(agentInfo.getAgentId()));

                log.info("[AgentRegistry] Agent registered: id={} type={} endpoint={}",
                        agentInfo.getAgentId(), agentInfo.getAgentType(), agentInfo.getEndpoint());
            } catch (Exception e) {
                result.setSuccess(false);
                result.setErrorMessage(e.getMessage());
                log.error("[AgentRegistry] Register failed: {}", e.getMessage());
            }
            return result;
        });
    }

    @Override
    public CompletableFuture<Boolean> unregister(String agentId) {
        return CompletableFuture.supplyAsync(() -> {
            AgentInfo removed = agents.remove(agentId);
            heartbeatTimestamps.remove(agentId);
            if (removed != null) {
                log.info("[AgentRegistry] Agent unregistered: id={}", agentId);
                return true;
            }
            log.warn("[AgentRegistry] Agent not found for unregister: id={}", agentId);
            return false;
        });
    }

    @Override
    public CompletableFuture<Boolean> update(AgentInfo agentInfo) {
        return CompletableFuture.supplyAsync(() -> {
            if (agentInfo == null || agentInfo.getAgentId() == null) {
                return false;
            }
            AgentInfo existing = agents.get(agentInfo.getAgentId());
            if (existing == null) {
                log.warn("[AgentRegistry] Agent not found for update: id={}", agentInfo.getAgentId());
                return false;
            }
            agents.put(agentInfo.getAgentId(), agentInfo);
            log.debug("[AgentRegistry] Agent updated: id={}", agentInfo.getAgentId());
            return true;
        });
    }

    @Override
    public CompletableFuture<Boolean> heartbeat(String agentId) {
        return CompletableFuture.supplyAsync(() -> {
            if (agentId == null || !agents.containsKey(agentId)) {
                return false;
            }
            long now = System.currentTimeMillis();
            heartbeatTimestamps.put(agentId, now);

            AgentInfo agent = agents.get(agentId);
            if (agent != null && agent.getStatus() != AgentInfo.AgentStatus.ONLINE) {
                agent.setStatus(AgentInfo.AgentStatus.ONLINE);
                agent.setLastHeartbeat(now);
            } else if (agent != null) {
                agent.setLastHeartbeat(now);
            }
            return true;
        });
    }

    @Override
    public AgentInfo.AgentStatus getAgentStatus(String agentId) {
        AgentInfo agent = agents.get(agentId);
        if (agent == null) {
            return AgentInfo.AgentStatus.OFFLINE;
        }
        Long lastHb = heartbeatTimestamps.get(agentId);
        if (lastHb != null && (System.currentTimeMillis() - lastHb) > HEARTBEAT_TIMEOUT) {
            agent.setStatus(AgentInfo.AgentStatus.OFFLINE);
            return AgentInfo.AgentStatus.OFFLINE;
        }
        return agent.getStatus();
    }

    @Override
    public CompletableFuture<AgentInfo> getAgent(String agentId) {
        return CompletableFuture.supplyAsync(() -> agents.get(agentId));
    }

    @Override
    public CompletableFuture<List<AgentInfo>> discoverAgents(DiscoveryCriteria criteria) {
        return CompletableFuture.supplyAsync(() -> {
            if (criteria == null) {
                return new ArrayList<>(agents.values());
            }

            return agents.values().stream()
                    .filter(agent -> {
                        if (criteria.getAgentType() != null
                                && !criteria.getAgentType().equals(agent.getAgentType())) {
                            return false;
                        }
                        if (criteria.getStatus() != null
                                && criteria.getStatus() != agent.getStatus()) {
                            return false;
                        }
                        if (criteria.getCapabilities() != null && !criteria.getCapabilities().isEmpty()) {
                            if (agent.getCapabilities() == null) {
                                return false;
                            }
                            for (String cap : criteria.getCapabilities()) {
                                if (!agent.getCapabilities().contains(cap)) {
                                    return false;
                                }
                            }
                        }
                        if (criteria.getLastActiveWithin() > 0) {
                            Long lastHb = heartbeatTimestamps.get(agent.getAgentId());
                            if (lastHb == null || (System.currentTimeMillis() - lastHb) > criteria.getLastActiveWithin()) {
                                return false;
                            }
                        }
                        return true;
                    })
                    .collect(Collectors.toList());
        });
    }

    @Override
    public CompletableFuture<List<AgentInfo>> getOnlineAgents() {
        return CompletableFuture.supplyAsync(() -> {
            long now = System.currentTimeMillis();
            return agents.values().stream()
                    .filter(agent -> {
                        Long lastHb = heartbeatTimestamps.get(agent.getAgentId());
                        boolean alive = lastHb != null && (now - lastHb) < HEARTBEAT_TIMEOUT;
                        if (alive && agent.getStatus() != AgentInfo.AgentStatus.ONLINE) {
                            agent.setStatus(AgentInfo.AgentStatus.ONLINE);
                        }
                        return alive;
                    })
                    .collect(Collectors.toList());
        });
    }

    private void cleanupStaleAgents() {
        if (!running) return;
        long now = System.currentTimeMillis();
        List<String> staleIds = new ArrayList<>();
        for (Map.Entry<String, Long> entry : heartbeatTimestamps.entrySet()) {
            if ((now - entry.getValue()) > HEARTBEAT_TIMEOUT) {
                staleIds.add(entry.getKey());
            }
        }
        for (String id : staleIds) {
            AgentInfo agent = agents.get(id);
            if (agent != null) {
                agent.setStatus(AgentInfo.AgentStatus.OFFLINE);
                log.debug("[AgentRegistry] Agent marked offline: id={}", id);
            }
        }
    }

    private String generateToken(String agentId) {
        return agentId + "-" + System.currentTimeMillis();
    }
}
