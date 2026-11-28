package net.ooder.sdk.skills.host;

import net.ooder.skills.api.SkillDefinition;
import net.ooder.skills.api.SkillService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

public class SkillHostRegistry {

    private static final Logger log = LoggerFactory.getLogger(SkillHostRegistry.class);

    private final Map<String, HostedSkill> hostedSkills = new ConcurrentHashMap<>();
    private final Map<String, SkillEndpoint> endpoints = new ConcurrentHashMap<>();
    private final Map<String, Long> heartbeats = new ConcurrentHashMap<>();

    private static final long HEARTBEAT_TIMEOUT = 120000;

    public String register(SkillDefinition definition, SkillService service, SkillEndpoint endpoint) {
        String skillId = definition.getSkillId();
        if (skillId == null || skillId.isEmpty()) {
            throw new IllegalArgumentException("Skill ID cannot be null or empty");
        }

        HostedSkill hosted = new HostedSkill();
        hosted.setDefinition(definition);
        hosted.setService(service);
        hosted.setEndpoint(endpoint);
        hosted.setRegisteredAt(System.currentTimeMillis());
        hosted.setStatus(HostedSkill.Status.ACTIVE);

        hostedSkills.put(skillId, hosted);
        if (endpoint != null) {
            endpoints.put(skillId, endpoint);
        }
        heartbeats.put(skillId, System.currentTimeMillis());

        log.info("[SkillHost] Registered: id={} type={} endpoint={}",
                skillId, definition.getSkillType(), endpoint != null ? endpoint.getUrl() : "local");
        return skillId;
    }

    public void unregister(String skillId) {
        HostedSkill removed = hostedSkills.remove(skillId);
        endpoints.remove(skillId);
        heartbeats.remove(skillId);
        if (removed != null) {
            log.info("[SkillHost] Unregistered: id={}", skillId);
        }
    }

    public HostedSkill getHostedSkill(String skillId) {
        return hostedSkills.get(skillId);
    }

    public SkillService getService(String skillId) {
        HostedSkill hosted = hostedSkills.get(skillId);
        return hosted != null ? hosted.getService() : null;
    }

    public SkillDefinition getDefinition(String skillId) {
        HostedSkill hosted = hostedSkills.get(skillId);
        return hosted != null ? hosted.getDefinition() : null;
    }

    public SkillEndpoint getEndpoint(String skillId) {
        return endpoints.get(skillId);
    }

    public List<HostedSkill> listHostedSkills() {
        return new ArrayList<>(hostedSkills.values());
    }

    public List<HostedSkill> listByCategory(String category) {
        List<HostedSkill> result = new ArrayList<>();
        for (HostedSkill hosted : hostedSkills.values()) {
            String cat = hosted.getDefinition() != null ? hosted.getDefinition().getSkillType() : null;
            if (category.equals(cat)) {
                result.add(hosted);
            }
        }
        return result;
    }

    public List<HostedSkill> search(String query) {
        if (query == null || query.isEmpty()) {
            return listHostedSkills();
        }
        String lowerQuery = query.toLowerCase();
        List<HostedSkill> result = new ArrayList<>();
        for (HostedSkill hosted : hostedSkills.values()) {
            SkillDefinition def = hosted.getDefinition();
            if (def != null) {
                boolean match = (def.getName() != null && def.getName().toLowerCase().contains(lowerQuery))
                        || (def.getSkillId() != null && def.getSkillId().toLowerCase().contains(lowerQuery))
                        || (def.getDescription() != null && def.getDescription().toLowerCase().contains(lowerQuery));
                if (match) result.add(hosted);
            }
        }
        return result;
    }

    public List<HostedSkill> searchByCapability(String capabilityId) {
        List<HostedSkill> result = new ArrayList<>();
        for (HostedSkill hosted : hostedSkills.values()) {
            SkillDefinition def = hosted.getDefinition();
            if (def != null && def.getCapabilities() != null) {
                if (def.getCapabilities().containsKey(capabilityId)) {
                    result.add(hosted);
                }
            }
        }
        return result;
    }

    public void heartbeat(String skillId) {
        if (hostedSkills.containsKey(skillId)) {
            heartbeats.put(skillId, System.currentTimeMillis());
            HostedSkill hosted = hostedSkills.get(skillId);
            if (hosted != null && hosted.getStatus() != HostedSkill.Status.ACTIVE) {
                hosted.setStatus(HostedSkill.Status.ACTIVE);
            }
        }
    }

    public boolean isAlive(String skillId) {
        Long lastHb = heartbeats.get(skillId);
        return lastHb != null && (System.currentTimeMillis() - lastHb) < HEARTBEAT_TIMEOUT;
    }

    public int getHostedCount() {
        return hostedSkills.size();
    }

    public List<HostedSkill> getActiveSkills() {
        long now = System.currentTimeMillis();
        List<HostedSkill> result = new ArrayList<>();
        for (Map.Entry<String, HostedSkill> entry : hostedSkills.entrySet()) {
            Long lastHb = heartbeats.get(entry.getKey());
            if (lastHb != null && (now - lastHb) < HEARTBEAT_TIMEOUT) {
                result.add(entry.getValue());
            }
        }
        return result;
    }

    public Map<String, Object> getStats() {
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("totalHosted", hostedSkills.size());
        stats.put("activeCount", getActiveSkills().size());
        stats.put("withEndpoint", endpoints.size());
        stats.put("heartbeatTimeout", HEARTBEAT_TIMEOUT);
        return stats;
    }
}
