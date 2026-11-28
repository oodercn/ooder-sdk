package net.ooder.sdk.skills.host;

import java.io.Serializable;
import java.util.Map;

public class HostedSkill implements Serializable {

    private static final long serialVersionUID = 1L;

    public enum Status {
        ACTIVE, INACTIVE, ERROR, DEPLOYING
    }

    private net.ooder.skills.api.SkillDefinition definition;
    private net.ooder.skills.api.SkillService service;
    private SkillEndpoint endpoint;
    private long registeredAt;
    private Status status;
    private String deployPath;
    private Map<String, Object> runtimeConfig;

    public net.ooder.skills.api.SkillDefinition getDefinition() { return definition; }
    public void setDefinition(net.ooder.skills.api.SkillDefinition definition) { this.definition = definition; }

    public net.ooder.skills.api.SkillService getService() { return service; }
    public void setService(net.ooder.skills.api.SkillService service) { this.service = service; }

    public SkillEndpoint getEndpoint() { return endpoint; }
    public void setEndpoint(SkillEndpoint endpoint) { this.endpoint = endpoint; }

    public long getRegisteredAt() { return registeredAt; }
    public void setRegisteredAt(long registeredAt) { this.registeredAt = registeredAt; }

    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }

    public String getDeployPath() { return deployPath; }
    public void setDeployPath(String deployPath) { this.deployPath = deployPath; }

    public Map<String, Object> getRuntimeConfig() { return runtimeConfig; }
    public void setRuntimeConfig(Map<String, Object> runtimeConfig) { this.runtimeConfig = runtimeConfig; }
}
