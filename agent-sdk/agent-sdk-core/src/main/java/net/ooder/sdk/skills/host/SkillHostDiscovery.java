package net.ooder.sdk.skills.host;

import net.ooder.sdk.agentdir.AgentInfo;
import net.ooder.sdk.agentdir.registry.AgentRegistry;
import net.ooder.skills.api.SkillDefinition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public class SkillHostDiscovery {

    private static final Logger log = LoggerFactory.getLogger(SkillHostDiscovery.class);

    private final SkillHostRegistry localRegistry;
    private final AgentRegistry agentRegistry;

    private final Map<String, RemoteSkillEntry> remoteSkillCache = new ConcurrentHashMap<>();
    private final Map<String, Long> lastDiscoveryTime = new ConcurrentHashMap<>();
    private final ScheduledExecutorService discoveryScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "skill-discovery");
        t.setDaemon(true);
        return t;
    });

    private static final long DISCOVERY_INTERVAL_MS = 30000;
    private static final long CACHE_TTL_MS = 120000;
    private final AtomicBoolean running = new AtomicBoolean(false);

    private DiscoveryMode mode = DiscoveryMode.HYBRID;

    public SkillHostDiscovery(SkillHostRegistry localRegistry, AgentRegistry agentRegistry) {
        this.localRegistry = localRegistry;
        this.agentRegistry = agentRegistry;
    }

    public void start() {
        if (!running.compareAndSet(false, true)) return;
        discoveryScheduler.scheduleAtFixedRate(this::discoverRemoteSkills,
                5, DISCOVERY_INTERVAL_MS / 1000, TimeUnit.SECONDS);
        log.info("[SkillDiscovery] Started, mode={} interval={}ms", mode, DISCOVERY_INTERVAL_MS);
    }

    public void stop() {
        if (!running.compareAndSet(true, false)) return;
        discoveryScheduler.shutdown();
        log.info("[SkillDiscovery] Stopped");
    }

    private void discoverRemoteSkills() {
        if (agentRegistry == null) return;
        try {
            AgentRegistry.DiscoveryCriteria criteria = new AgentRegistry.DiscoveryCriteria();
            CompletableFuture<List<AgentInfo>> future = agentRegistry.discoverAgents(criteria);
            List<AgentInfo> agents = future.get(10, TimeUnit.SECONDS);

            for (AgentInfo agent : agents) {
                discoverSkillsFromAgent(agent);
            }
        } catch (Exception e) {
            log.debug("[SkillDiscovery] Discovery cycle failed: {}", e.getMessage());
        }
    }

    private void discoverSkillsFromAgent(AgentInfo agent) {
        if (agent == null || agent.getEndpoint() == null) return;

        try {
            String skillEndpoint = agent.getEndpoint() + "/api/skills";
            java.net.URL url = new java.net.URL(skillEndpoint);
            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(5000);

            if (conn.getResponseCode() == 200) {
                String response = readResponse(conn);
                parseAndCacheSkills(agent.getAgentId(), response);
            }
        } catch (Exception e) {
            log.debug("[SkillDiscovery] Failed to discover skills from agent {}: {}", agent.getAgentId(), e.getMessage());
        }
    }

    private void parseAndCacheSkills(String agentId, String jsonResponse) {
        try {
            com.alibaba.fastjson2.JSONArray skills = com.alibaba.fastjson2.JSON.parseArray(jsonResponse);
            if (skills == null) return;

            for (int i = 0; i < skills.size(); i++) {
                com.alibaba.fastjson2.JSONObject skillObj = skills.getJSONObject(i);
                String skillId = skillObj.getString("skillId");
                if (skillId == null) continue;

                RemoteSkillEntry entry = new RemoteSkillEntry();
                entry.setSkillId(skillId);
                entry.setAgentId(agentId);
                entry.setName(skillObj.getString("name"));
                entry.setDescription(skillObj.getString("description"));
                entry.setType(skillObj.getString("type"));
                entry.setVersion(skillObj.getString("version"));

                com.alibaba.fastjson2.JSONObject epObj = skillObj.getJSONObject("endpoint");
                if (epObj != null) {
                    entry.setEndpointUrl(epObj.getString("url"));
                } else {
                    entry.setEndpointUrl(skillObj.getString("endpoint"));
                }

                entry.setProtocol(skillObj.getString("protocol"));
                entry.setStatus(skillObj.getString("status"));
                entry.setDiscoveredAt(System.currentTimeMillis());

                remoteSkillCache.put(agentId + ":" + skillId, entry);
            }

            lastDiscoveryTime.put(agentId, System.currentTimeMillis());
        } catch (Exception e) {
            log.debug("[SkillDiscovery] Failed to parse skills from agent {}: {}", agentId, e.getMessage());
        }
    }

    public List<RemoteSkillEntry> searchRemoteSkills(String query) {
        cleanupExpiredEntries();

        if (query == null || query.isEmpty()) {
            return new ArrayList<>(remoteSkillCache.values());
        }

        String lowerQuery = query.toLowerCase();
        List<RemoteSkillEntry> results = new ArrayList<>();
        for (RemoteSkillEntry entry : remoteSkillCache.values()) {
            boolean match = (entry.getName() != null && entry.getName().toLowerCase().contains(lowerQuery))
                    || (entry.getSkillId() != null && entry.getSkillId().toLowerCase().contains(lowerQuery))
                    || (entry.getDescription() != null && entry.getDescription().toLowerCase().contains(lowerQuery))
                    || (entry.getType() != null && entry.getType().toLowerCase().contains(lowerQuery));
            if (match) results.add(entry);
        }
        return results;
    }

    public List<RemoteSkillEntry> searchByCapability(String capabilityId) {
        cleanupExpiredEntries();
        List<RemoteSkillEntry> results = new ArrayList<>();
        for (RemoteSkillEntry entry : remoteSkillCache.values()) {
            if (entry.getCapabilities() != null && entry.getCapabilities().contains(capabilityId)) {
                results.add(entry);
            }
        }
        return results;
    }

    public List<RemoteSkillEntry> searchByAgent(String agentId) {
        cleanupExpiredEntries();
        List<RemoteSkillEntry> results = new ArrayList<>();
        for (Map.Entry<String, RemoteSkillEntry> mapEntry : remoteSkillCache.entrySet()) {
            if (mapEntry.getKey().startsWith(agentId + ":")) {
                results.add(mapEntry.getValue());
            }
        }
        return results;
    }

    public SkillEndpoint resolveEndpoint(String skillId) {
        HostedSkill local = localRegistry.getHostedSkill(skillId);
        if (local != null && localRegistry.isAlive(skillId)) {
            return local.getEndpoint();
        }

        for (RemoteSkillEntry entry : remoteSkillCache.values()) {
            if (skillId.equals(entry.getSkillId()) && entry.getEndpointUrl() != null) {
                return SkillEndpoint.http(entry.getEndpointUrl());
            }
        }
        return null;
    }

    private void cleanupExpiredEntries() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, RemoteSkillEntry>> it = remoteSkillCache.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, RemoteSkillEntry> entry = it.next();
            if (now - entry.getValue().getDiscoveredAt() > CACHE_TTL_MS) {
                it.remove();
            }
        }
    }

    private String readResponse(java.net.HttpURLConnection conn) throws Exception {
        try (java.io.InputStream is = conn.getInputStream();
             java.io.BufferedReader reader = new java.io.BufferedReader(
                     new java.io.InputStreamReader(is, "UTF-8"))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
            return sb.toString();
        }
    }

    public Map<String, Object> getDiscoveryStats() {
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("mode", mode);
        stats.put("running", running.get());
        stats.put("remoteSkillsCached", remoteSkillCache.size());
        stats.put("agentsDiscovered", lastDiscoveryTime.size());
        stats.put("localSkills", localRegistry.getHostedCount());
        return stats;
    }

    public void setMode(DiscoveryMode mode) {
        this.mode = mode;
    }

    public DiscoveryMode getMode() {
        return mode;
    }

    public enum DiscoveryMode {
        LOCAL_ONLY, REMOTE_ONLY, HYBRID
    }

    public static class RemoteSkillEntry {
        private String skillId;
        private String agentId;
        private String name;
        private String description;
        private String type;
        private String version;
        private String endpointUrl;
        private String protocol;
        private String status;
        private List<String> capabilities;
        private long discoveredAt;

        public String getSkillId() { return skillId; }
        public void setSkillId(String skillId) { this.skillId = skillId; }
        public String getAgentId() { return agentId; }
        public void setAgentId(String agentId) { this.agentId = agentId; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public String getVersion() { return version; }
        public void setVersion(String version) { this.version = version; }
        public String getEndpointUrl() { return endpointUrl; }
        public void setEndpointUrl(String endpointUrl) { this.endpointUrl = endpointUrl; }
        public String getProtocol() { return protocol; }
        public void setProtocol(String protocol) { this.protocol = protocol; }
        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
        public List<String> getCapabilities() { return capabilities; }
        public void setCapabilities(List<String> capabilities) { this.capabilities = capabilities; }
        public long getDiscoveredAt() { return discoveredAt; }
        public void setDiscoveredAt(long discoveredAt) { this.discoveredAt = discoveredAt; }
    }
}
