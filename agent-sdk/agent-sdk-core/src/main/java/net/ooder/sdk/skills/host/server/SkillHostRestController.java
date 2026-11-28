package net.ooder.sdk.skills.host.server;

import net.ooder.sdk.skills.host.HostedSkill;
import net.ooder.sdk.skills.host.SkillHostRegistry;
import net.ooder.skills.api.SkillRequest;
import net.ooder.skills.api.SkillService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@ConditionalOnProperty(prefix = "ooder.skill-host", name = "enabled", havingValue = "true", matchIfMissing = false)
public class SkillHostRestController {

    private static final Logger log = LoggerFactory.getLogger(SkillHostRestController.class);

    private final SkillHostServer hostServer;

    public SkillHostRestController(SkillHostServer hostServer) {
        this.hostServer = hostServer;
    }

    @GetMapping("${ooder.skill-host.base-path:/api/skills}/health")
    public ResponseEntity<Map<String, Object>> health() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "UP");
        result.put("timestamp", System.currentTimeMillis());
        result.put("hostInfo", hostServer.getHostInfo());
        return ResponseEntity.ok(result);
    }

    @GetMapping("${ooder.skill-host.base-path:/api/skills}")
    public ResponseEntity<List<Map<String, Object>>> listSkills() {
        return ResponseEntity.ok(hostServer.listSkills());
    }

    @GetMapping("${ooder.skill-host.base-path:/api/skills}/{skillId}")
    public ResponseEntity<Map<String, Object>> getSkill(@PathVariable String skillId) {
        Map<String, Object> detail = hostServer.getSkillDetail(skillId);
        if (detail == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "Skill not found: " + skillId));
        }
        return ResponseEntity.ok(detail);
    }

    @PostMapping("${ooder.skill-host.base-path:/api/skills}/{skillId}/invoke")
    public ResponseEntity<Map<String, Object>> invokeSkill(
            @PathVariable String skillId,
            @RequestBody Map<String, Object> request) {
        try {
            SkillHostRegistry registry = hostServer.getRegistry();
            HostedSkill hosted = registry.getHostedSkill(skillId);
            if (hosted == null) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body(Map.of("error", "Skill not found: " + skillId));
            }

            SkillService service = hosted.getService();
            if (service == null) {
                return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                        .body(Map.of("error", "Skill service not available: " + skillId));
            }

            String operation = (String) request.getOrDefault("operation", "execute");
            @SuppressWarnings("unchecked")
            Map<String, Object> params = (Map<String, Object>) request.getOrDefault("params", Collections.emptyMap());

            SkillRequest skillRequest = SkillRequest.create();
            skillRequest.setSkillId(skillId);
            skillRequest.setOperation(operation);
            skillRequest.setParams(params);

            Object executionResult = service.execute(skillRequest);

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("skillId", skillId);
            response.put("operation", operation);
            response.put("success", true);
            response.put("data", executionResult);
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            log.error("[SkillHostREST] Invocation failed for {}: {}", skillId, e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("${ooder.skill-host.base-path:/api/skills}/{skillId}/health")
    public ResponseEntity<Map<String, Object>> skillHealth(@PathVariable String skillId) {
        SkillHostRegistry registry = hostServer.getRegistry();
        boolean alive = registry.isAlive(skillId);
        HostedSkill hosted = registry.getHostedSkill(skillId);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("skillId", skillId);
        result.put("alive", alive);
        result.put("status", hosted != null ? hosted.getStatus() : "NOT_FOUND");
        return ResponseEntity.ok(result);
    }

    @GetMapping("${ooder.skill-host.base-path:/api/skills}/search")
    public ResponseEntity<List<Map<String, Object>>> searchSkills(@RequestParam String q) {
        List<HostedSkill> results = hostServer.getRegistry().search(q);
        List<Map<String, Object>> response = new ArrayList<>();
        for (HostedSkill hosted : results) {
            Map<String, Object> info = new LinkedHashMap<>();
            if (hosted.getDefinition() != null) {
                info.put("skillId", hosted.getDefinition().getSkillId());
                info.put("name", hosted.getDefinition().getName());
                info.put("description", hosted.getDefinition().getDescription());
                info.put("type", hosted.getDefinition().getSkillType());
            }
            info.put("status", hosted.getStatus());
            response.add(info);
        }
        return ResponseEntity.ok(response);
    }

    @GetMapping("${ooder.skill-host.base-path:/api/skills}/capabilities/{capabilityId}")
    public ResponseEntity<List<Map<String, Object>>> searchByCapability(@PathVariable String capabilityId) {
        List<HostedSkill> results = hostServer.getRegistry().searchByCapability(capabilityId);
        List<Map<String, Object>> response = new ArrayList<>();
        for (HostedSkill hosted : results) {
            Map<String, Object> info = new LinkedHashMap<>();
            if (hosted.getDefinition() != null) {
                info.put("skillId", hosted.getDefinition().getSkillId());
                info.put("name", hosted.getDefinition().getName());
                info.put("type", hosted.getDefinition().getSkillType());
            }
            info.put("status", hosted.getStatus());
            response.add(info);
        }
        return ResponseEntity.ok(response);
    }

    @PostMapping("${ooder.skill-host.base-path:/api/skills}/{skillId}/heartbeat")
    public ResponseEntity<Map<String, Object>> heartbeat(@PathVariable String skillId) {
        SkillHostRegistry registry = hostServer.getRegistry();
        registry.heartbeat(skillId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("skillId", skillId);
        result.put("alive", registry.isAlive(skillId));
        return ResponseEntity.ok(result);
    }
}
