package net.ooder.scene.core;

import net.ooder.scene.core.SceneAgentCore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class ScenePersistenceService {
    private static final Logger logger = LoggerFactory.getLogger(ScenePersistenceService.class);
    private String storagePath;
    private Map<String, SceneAgentCore> cachedAgents;

    public ScenePersistenceService(String storagePath) {
        this.storagePath = storagePath;
        this.cachedAgents = new ConcurrentHashMap<String, SceneAgentCore>();
        // 确保存储目录存在
        File dir = new File(storagePath);
        if (!dir.exists()) {
            dir.mkdirs();
        }
    }

    public void saveSceneState(String sceneId, SceneAgentCore agent) {
        // 缓存场景代理
        cachedAgents.put(sceneId, agent);

        // 保存到文件
        try (ObjectOutputStream oos = new ObjectOutputStream(
                new FileOutputStream(getSceneFile(sceneId)))) {
            // 这里可以序列化场景状态
            // 暂时只保存场景ID和状态
            Map<String, Object> state = new ConcurrentHashMap<>();
            state.put("sceneId", sceneId);
            state.put("agentId", agent.getAgentId());
            state.put("state", agent.getAgentCoreState());
            oos.writeObject(state);
        } catch (IOException e) {
            logger.error("Failed to save scene state: {}", sceneId, e);
        }
    }

    public SceneAgentCore loadSceneState(String sceneId) {
        // 先检查缓存
        SceneAgentCore agent = cachedAgents.get(sceneId);
        if (agent != null) {
            return agent;
        }

        // 从文件加载
        File sceneFile = getSceneFile(sceneId);
        if (sceneFile.exists()) {
            try (ObjectInputStream ois = new ObjectInputStream(
                    new FileInputStream(sceneFile))) {
                // 这里可以反序列化场景状态
                // 暂时只加载场景ID和状态
                Map<String, Object> state = (Map<String, Object>) ois.readObject();
                // 创建新的场景代理
                agent = new net.ooder.scene.core.impl.SceneAgentBridge();
                cachedAgents.put(sceneId, agent);
                return agent;
            } catch (IOException | ClassNotFoundException e) {
                logger.error("Failed to load scene state: {}", sceneId, e);
            }
        }

        return null;
    }

    private File getSceneFile(String sceneId) {
        return new File(storagePath, "scene-" + sceneId + ".ser");
    }

    public void clearCache() {
        cachedAgents.clear();
    }

    public void deleteSceneState(String sceneId) {
        cachedAgents.remove(sceneId);
        File sceneFile = getSceneFile(sceneId);
        if (sceneFile.exists()) {
            sceneFile.delete();
        }
    }
}
