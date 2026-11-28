package net.ooder.sdk.core.scene.store;

import net.ooder.sdk.api.scene.store.SkillRegistration;
import net.ooder.sdk.api.scene.store.SkillStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

public class InMemorySkillStore implements SkillStore {

    private static final Logger log = LoggerFactory.getLogger(InMemorySkillStore.class);

    private final Map<String, SkillRegistration> store = new ConcurrentHashMap<>();
    private final Map<String, Long> heartbeatMap = new ConcurrentHashMap<>();

    @Override
    public void saveSkill(SkillRegistration registration) {
        if (registration == null || registration.getSkillId() == null) {
            throw new IllegalArgumentException("Registration or skillId is null");
        }
        store.put(registration.getSkillId(), registration);
        heartbeatMap.put(registration.getSkillId(), registration.getLastHeartbeat());
        log.debug("[SkillStore] Saved skill: id={}", registration.getSkillId());
    }

    @Override
    public SkillRegistration loadSkill(String skillId) {
        return store.get(skillId);
    }

    @Override
    public void deleteSkill(String skillId) {
        store.remove(skillId);
        heartbeatMap.remove(skillId);
        log.debug("[SkillStore] Deleted skill: id={}", skillId);
    }

    @Override
    public List<SkillRegistration> listSkills(String sceneId, String groupId) {
        return store.values().stream()
                .filter(r -> (sceneId == null || sceneId.equals(r.getSceneId()))
                        && (groupId == null || groupId.equals(r.getGroupId())))
                .collect(Collectors.toList());
    }

    @Override
    public List<SkillRegistration> listSkillsByScene(String sceneId) {
        if (sceneId == null) {
            return new ArrayList<>(store.values());
        }
        return store.values().stream()
                .filter(r -> sceneId.equals(r.getSceneId()))
                .collect(Collectors.toList());
    }

    @Override
    public List<SkillRegistration> listSkillsByType(String sceneId, String skillType) {
        return store.values().stream()
                .filter(r -> (sceneId == null || sceneId.equals(r.getSceneId()))
                        && (skillType == null || skillType.equals(r.getSkillType())))
                .collect(Collectors.toList());
    }

    @Override
    public boolean skillExists(String skillId) {
        return store.containsKey(skillId);
    }

    @Override
    public void updateSkillHeartbeat(String skillId, long timestamp) {
        SkillRegistration registration = store.get(skillId);
        if (registration != null) {
            registration.setLastHeartbeat(timestamp);
            heartbeatMap.put(skillId, timestamp);
        }
    }

    @Override
    public Long getSkillLastHeartbeat(String skillId) {
        return heartbeatMap.get(skillId);
    }

    @Override
    public void updateSkillStatus(String skillId, String status) {
        SkillRegistration registration = store.get(skillId);
        if (registration != null) {
            registration.setStatus(status);
        }
    }

    @Override
    public void updateSkillEndpoints(String skillId, Map<String, Object> endpoints) {
        SkillRegistration registration = store.get(skillId);
        if (registration != null && endpoints != null) {
            registration.setEndpoints(endpoints);
        }
    }
}
