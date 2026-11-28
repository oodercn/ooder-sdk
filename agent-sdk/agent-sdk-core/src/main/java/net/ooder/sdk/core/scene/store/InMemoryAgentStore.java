package net.ooder.sdk.core.scene.store;

import net.ooder.sdk.api.scene.store.AgentRegistration;
import net.ooder.sdk.api.scene.store.AgentStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

public class InMemoryAgentStore implements AgentStore {

    private static final Logger log = LoggerFactory.getLogger(InMemoryAgentStore.class);

    private final Map<String, AgentRegistration> store = new ConcurrentHashMap<>();
    private final Map<String, Long> heartbeatMap = new ConcurrentHashMap<>();

    @Override
    public void saveAgent(AgentRegistration registration) {
        if (registration == null || registration.getAgentId() == null) {
            throw new IllegalArgumentException("Registration or agentId is null");
        }
        store.put(registration.getAgentId(), registration);
        heartbeatMap.put(registration.getAgentId(), registration.getLastHeartbeat());
        log.debug("[AgentStore] Saved agent: id={}", registration.getAgentId());
    }

    @Override
    public AgentRegistration loadAgent(String agentId) {
        return store.get(agentId);
    }

    @Override
    public void deleteAgent(String agentId) {
        store.remove(agentId);
        heartbeatMap.remove(agentId);
        log.debug("[AgentStore] Deleted agent: id={}", agentId);
    }

    @Override
    public List<AgentRegistration> listAgents(String sceneId) {
        if (sceneId == null) {
            return new ArrayList<>(store.values());
        }
        return store.values().stream()
                .filter(r -> sceneId.equals(r.getSceneId()))
                .collect(Collectors.toList());
    }

    @Override
    public List<AgentRegistration> listAgentsByGroup(String sceneId, String groupId) {
        return store.values().stream()
                .filter(r -> (sceneId == null || sceneId.equals(r.getSceneId()))
                        && (groupId == null || groupId.equals(r.getGroupId())))
                .collect(Collectors.toList());
    }

    @Override
    public List<AgentRegistration> listAgentsByRole(String sceneId, String role) {
        return store.values().stream()
                .filter(r -> (sceneId == null || sceneId.equals(r.getSceneId()))
                        && (role == null || role.equals(r.getRole())))
                .collect(Collectors.toList());
    }

    @Override
    public boolean agentExists(String agentId) {
        return store.containsKey(agentId);
    }

    @Override
    public void updateAgentHeartbeat(String agentId, long timestamp) {
        AgentRegistration registration = store.get(agentId);
        if (registration != null) {
            registration.setLastHeartbeat(timestamp);
            heartbeatMap.put(agentId, timestamp);
        }
    }

    @Override
    public Long getAgentLastHeartbeat(String agentId) {
        return heartbeatMap.get(agentId);
    }

    @Override
    public void updateAgentStatus(String agentId, String status) {
        AgentRegistration registration = store.get(agentId);
        if (registration != null) {
            registration.setStatus(status);
        }
    }

    @Override
    public void updateAgentRole(String agentId, String role) {
        AgentRegistration registration = store.get(agentId);
        if (registration != null) {
            registration.setRole(role);
        }
    }
}
