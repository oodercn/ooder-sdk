package net.ooder.sdk.skills.host;

import net.ooder.skills.api.SkillDefinition;
import net.ooder.skills.api.SkillService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class SkillHostDeploymentManager {

    private static final Logger log = LoggerFactory.getLogger(SkillHostDeploymentManager.class);

    private final SkillHostRegistry registry;
    private final Map<String, DeploymentRecord> deploymentRecords = new ConcurrentHashMap<>();
    private final Map<String, SkillDefinition> pendingDeployments = new ConcurrentHashMap<>();

    public SkillHostDeploymentManager(SkillHostRegistry registry) {
        this.registry = registry;
    }

    public String deploy(SkillDefinition definition, SkillService service, SkillEndpoint endpoint, DeployConfig config) {
        String skillId = definition.getSkillId();
        if (skillId == null || skillId.isEmpty()) {
            throw new IllegalArgumentException("Skill ID cannot be null or empty");
        }

        DeploymentRecord existing = deploymentRecords.get(skillId);
        if (existing != null && existing.getStatus() == DeployStatus.ACTIVE) {
            if (config != null && config.isForceRedeploy()) {
                undeploy(skillId);
            } else {
                log.warn("[Deploy] Skill already deployed: id={}, use forceRedeploy=true to override", skillId);
                return skillId;
            }
        }

        DeploymentRecord record = new DeploymentRecord();
        record.setSkillId(skillId);
        record.setDefinition(definition);
        record.setEndpoint(endpoint);
        record.setConfig(config);
        record.setDeployTime(System.currentTimeMillis());
        record.setStatus(DeployStatus.DEPLOYING);

        try {
            if (service != null && !service.isRunning()) {
                service.start();
            }

            String registeredId = registry.register(definition, service, endpoint);
            record.setStatus(DeployStatus.ACTIVE);
            record.setVersion(definition.getVersion());
            deploymentRecords.put(skillId, record);
            pendingDeployments.remove(skillId);

            log.info("[Deploy] Skill deployed: id={} version={} endpoint={}",
                    skillId, definition.getVersion(), endpoint != null ? endpoint.getUrl() : "local");
            return registeredId;
        } catch (Exception e) {
            record.setStatus(DeployStatus.FAILED);
            record.setErrorMessage(e.getMessage());
            deploymentRecords.put(skillId, record);
            log.error("[Deploy] Deployment failed: id={} error={}", skillId, e.getMessage());
            throw new RuntimeException("Deployment failed: " + e.getMessage(), e);
        }
    }

    public String deployLocal(SkillDefinition definition, SkillService service) {
        return deploy(definition, service, SkillEndpoint.local(), null);
    }

    public String deployRemote(SkillDefinition definition, SkillEndpoint endpoint) {
        return deploy(definition, null, endpoint, null);
    }

    public boolean undeploy(String skillId) {
        DeploymentRecord record = deploymentRecords.get(skillId);
        if (record == null) {
            log.warn("[Deploy] No deployment record for: id={}", skillId);
            return false;
        }

        try {
            SkillService service = registry.getService(skillId);
            if (service != null && service.isRunning()) {
                service.stop();
            }

            registry.unregister(skillId);
            record.setStatus(DeployStatus.UNDEPLOYED);
            record.setUndeployTime(System.currentTimeMillis());

            log.info("[Deploy] Skill undeployed: id={}", skillId);
            return true;
        } catch (Exception e) {
            record.setStatus(DeployStatus.FAILED);
            record.setErrorMessage("Undeploy failed: " + e.getMessage());
            log.error("[Deploy] Undeploy failed: id={} error={}", skillId, e.getMessage());
            return false;
        }
    }

    public boolean upgrade(String skillId, SkillDefinition newDefinition, SkillService newService) {
        DeploymentRecord record = deploymentRecords.get(skillId);
        if (record == null) {
            log.warn("[Deploy] No deployment record for upgrade: id={}", skillId);
            return false;
        }

        String oldVersion = record.getVersion();
        SkillEndpoint existingEndpoint = registry.getEndpoint(skillId);

        try {
            undeploy(skillId);
            deploy(newDefinition, newService, existingEndpoint, null);

            record = deploymentRecords.get(skillId);
            if (record != null) {
                record.setPreviousVersion(oldVersion);
            }

            log.info("[Deploy] Skill upgraded: id={} {} -> {}", skillId, oldVersion, newDefinition.getVersion());
            return true;
        } catch (Exception e) {
            log.error("[Deploy] Upgrade failed: id={} error={}", skillId, e.getMessage());
            rollback(skillId, oldVersion);
            return false;
        }
    }

    public boolean rollback(String skillId, String targetVersion) {
        DeploymentRecord record = deploymentRecords.get(skillId);
        if (record == null) {
            log.warn("[Deploy] No deployment record for rollback: id={}", skillId);
            return false;
        }

        SkillDefinition originalDef = record.getDefinition();
        if (originalDef == null) {
            log.error("[Deploy] Cannot rollback, original definition lost: id={}", skillId);
            return false;
        }

        log.info("[Deploy] Rollback requested: id={} targetVersion={}", skillId, targetVersion);
        return false;
    }

    public DeploymentRecord getDeploymentRecord(String skillId) {
        return deploymentRecords.get(skillId);
    }

    public List<DeploymentRecord> listDeployments() {
        return new ArrayList<>(deploymentRecords.values());
    }

    public List<DeploymentRecord> listByStatus(DeployStatus status) {
        List<DeploymentRecord> result = new ArrayList<>();
        for (DeploymentRecord record : deploymentRecords.values()) {
            if (record.getStatus() == status) {
                result.add(record);
            }
        }
        return result;
    }

    public Map<String, Object> getDeploymentStats() {
        Map<String, Object> stats = new LinkedHashMap<>();
        int active = 0, deploying = 0, failed = 0, undeployed = 0;
        for (DeploymentRecord record : deploymentRecords.values()) {
            switch (record.getStatus()) {
                case ACTIVE: active++; break;
                case DEPLOYING: deploying++; break;
                case FAILED: failed++; break;
                case UNDEPLOYED: undeployed++; break;
            }
        }
        stats.put("total", deploymentRecords.size());
        stats.put("active", active);
        stats.put("deploying", deploying);
        stats.put("failed", failed);
        stats.put("undeployed", undeployed);
        return stats;
    }

    public static class DeploymentRecord {
        private String skillId;
        private SkillDefinition definition;
        private SkillEndpoint endpoint;
        private DeployConfig config;
        private DeployStatus status;
        private String version;
        private String previousVersion;
        private long deployTime;
        private Long undeployTime;
        private String errorMessage;

        public String getSkillId() { return skillId; }
        public void setSkillId(String skillId) { this.skillId = skillId; }
        public SkillDefinition getDefinition() { return definition; }
        public void setDefinition(SkillDefinition definition) { this.definition = definition; }
        public SkillEndpoint getEndpoint() { return endpoint; }
        public void setEndpoint(SkillEndpoint endpoint) { this.endpoint = endpoint; }
        public DeployConfig getConfig() { return config; }
        public void setConfig(DeployConfig config) { this.config = config; }
        public DeployStatus getStatus() { return status; }
        public void setStatus(DeployStatus status) { this.status = status; }
        public String getVersion() { return version; }
        public void setVersion(String version) { this.version = version; }
        public String getPreviousVersion() { return previousVersion; }
        public void setPreviousVersion(String previousVersion) { this.previousVersion = previousVersion; }
        public long getDeployTime() { return deployTime; }
        public void setDeployTime(long deployTime) { this.deployTime = deployTime; }
        public Long getUndeployTime() { return undeployTime; }
        public void setUndeployTime(Long undeployTime) { this.undeployTime = undeployTime; }
        public String getErrorMessage() { return errorMessage; }
        public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    }

    public enum DeployStatus {
        DEPLOYING, ACTIVE, FAILED, UNDEPLOYED
    }

    public static class DeployConfig {
        private boolean forceRedeploy;
        private int startupTimeout = 30000;
        private int healthCheckInterval = 10000;
        private int maxRetries = 3;
        private Map<String, Object> customConfig;

        public boolean isForceRedeploy() { return forceRedeploy; }
        public void setForceRedeploy(boolean forceRedeploy) { this.forceRedeploy = forceRedeploy; }
        public int getStartupTimeout() { return startupTimeout; }
        public void setStartupTimeout(int startupTimeout) { this.startupTimeout = startupTimeout; }
        public int getHealthCheckInterval() { return healthCheckInterval; }
        public void setHealthCheckInterval(int healthCheckInterval) { this.healthCheckInterval = healthCheckInterval; }
        public int getMaxRetries() { return maxRetries; }
        public void setMaxRetries(int maxRetries) { this.maxRetries = maxRetries; }
        public Map<String, Object> getCustomConfig() { return customConfig; }
        public void setCustomConfig(Map<String, Object> customConfig) { this.customConfig = customConfig; }
    }
}
