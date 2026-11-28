package net.ooder.sdk.skills.host.server;

import net.ooder.sdk.skills.host.HostedSkill;
import net.ooder.sdk.skills.host.SkillEndpoint;
import net.ooder.sdk.skills.host.SkillHostRegistry;
import net.ooder.skills.api.SkillDefinition;
import net.ooder.skills.api.SkillService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetAddress;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class SkillHostServer {

    private static final Logger log = LoggerFactory.getLogger(SkillHostServer.class);

    private final SkillHostRegistry registry;
    private final int port;
    private final String host;
    private final String basePath;

    private final ScheduledExecutorService heartbeatScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "skill-host-heartbeat");
        t.setDaemon(true);
        return t;
    });

    private volatile boolean running = false;

    public SkillHostServer(SkillHostRegistry registry, int port, String basePath) {
        this.registry = registry;
        this.port = port;
        this.host = resolveHost();
        this.basePath = basePath != null ? basePath : "/api/skills";
    }

    public SkillHostServer(SkillHostRegistry registry, int port) {
        this(registry, port, null);
    }

    public String registerSkill(SkillDefinition definition, SkillService service) {
        SkillEndpoint endpoint = SkillEndpoint.http(buildBaseUrl() + "/" + definition.getSkillId());
        return registry.register(definition, service, endpoint);
    }

    public String registerLocalSkill(SkillDefinition definition, SkillService service) {
        return registry.register(definition, service, SkillEndpoint.local());
    }

    public void start() {
        if (running) return;
        running = true;
        heartbeatScheduler.scheduleAtFixedRate(this::sendHeartbeats, 5, 10, TimeUnit.SECONDS);
        log.info("[SkillHostServer] Started on port={} basePath={}", port, basePath);
    }

    public void stop() {
        if (!running) return;
        running = false;
        heartbeatScheduler.shutdown();
        log.info("[SkillHostServer] Stopped");
    }

    private void sendHeartbeats() {
        for (HostedSkill hosted : registry.listHostedSkills()) {
            try {
                registry.heartbeat(hosted.getDefinition().getSkillId());
            } catch (Exception e) {
                log.debug("[SkillHostServer] Heartbeat failed for {}: {}",
                        hosted.getDefinition().getSkillId(), e.getMessage());
            }
        }
    }

    public Map<String, Object> getHostInfo() {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("host", host);
        info.put("port", port);
        info.put("basePath", basePath);
        info.put("baseUrl", buildBaseUrl());
        info.put("skillCount", registry.getHostedCount());
        info.put("activeCount", registry.getActiveSkills().size());
        info.put("running", running);
        return info;
    }

    public List<Map<String, Object>> listSkills() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (HostedSkill hosted : registry.listHostedSkills()) {
            Map<String, Object> skillInfo = new LinkedHashMap<>();
            SkillDefinition def = hosted.getDefinition();
            if (def != null) {
                skillInfo.put("skillId", def.getSkillId());
                skillInfo.put("name", def.getName());
                skillInfo.put("description", def.getDescription());
                skillInfo.put("type", def.getSkillType());
                skillInfo.put("version", def.getVersion());
                skillInfo.put("capabilities", def.getCapabilities() != null ? def.getCapabilities().keySet() : Collections.emptyList());
            }
            SkillEndpoint ep = hosted.getEndpoint();
            if (ep != null) {
                skillInfo.put("endpoint", ep.getUrl());
                skillInfo.put("protocol", ep.getProtocol());
            }
            skillInfo.put("status", hosted.getStatus());
            skillInfo.put("alive", registry.isAlive(def != null ? def.getSkillId() : ""));
            result.add(skillInfo);
        }
        return result;
    }

    public Map<String, Object> getSkillDetail(String skillId) {
        HostedSkill hosted = registry.getHostedSkill(skillId);
        if (hosted == null) return null;

        Map<String, Object> detail = new LinkedHashMap<>();
        SkillDefinition def = hosted.getDefinition();
        if (def != null) {
            detail.put("skillId", def.getSkillId());
            detail.put("name", def.getName());
            detail.put("description", def.getDescription());
            detail.put("type", def.getSkillType());
            detail.put("version", def.getVersion());
            detail.put("sceneId", def.getSceneId());
            detail.put("groupId", def.getGroupId());
            detail.put("capabilities", def.getCapabilities());
            detail.put("supportedOperations", def.getSupportedOperations());
            detail.put("timeout", def.getTimeout());
            detail.put("asyncSupported", def.isAsyncSupported());
            detail.put("metadata", def.getMetadata());
        }
        SkillEndpoint ep = hosted.getEndpoint();
        if (ep != null) {
            detail.put("endpoint", ep.getUrl());
            detail.put("protocol", ep.getProtocol());
            detail.put("healthUrl", ep.getFullHealthUrl());
        }
        detail.put("status", hosted.getStatus());
        detail.put("alive", registry.isAlive(skillId));
        detail.put("registeredAt", hosted.getRegisteredAt());
        return detail;
    }

    private String buildBaseUrl() {
        return "http://" + host + ":" + port + basePath;
    }

    private String resolveHost() {
        try {
            return InetAddress.getLocalHost().getHostAddress();
        } catch (Exception e) {
            return "127.0.0.1";
        }
    }

    public SkillHostRegistry getRegistry() {
        return registry;
    }

    public int getPort() {
        return port;
    }

    public String getBasePath() {
        return basePath;
    }

    public boolean isRunning() {
        return running;
    }
}
