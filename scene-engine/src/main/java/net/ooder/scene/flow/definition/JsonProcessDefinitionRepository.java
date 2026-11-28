package net.ooder.scene.flow.definition;

import com.alibaba.fastjson2.JSON;
import net.ooder.scene.WorkMode;
import net.ooder.scene.core.context.persistence.VfsFileStore;
import net.ooder.scene.flow.persistence.VfsFolder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * JSON文件持久化的流程定义仓库 - ProcessDefinitionRepository默认实现。
 *
 * <p>存储结构：</p>
 * <pre>
 *   ./data/process-definitions/{definitionId}.json
 *   ./data/llm-plugins/{pluginId}.json
 *   ./data/capability-plugins/{pluginId}.json
 * </pre>
 *
 * <p>插件采用懒加载：loadLlmPlugin/loadCapabilityPlugin 时才读取文件。</p>
 */
@Component
public class JsonProcessDefinitionRepository implements ProcessDefinitionRepository {

    private static final Logger log = LoggerFactory.getLogger(JsonProcessDefinitionRepository.class);

    private static final String PROCESS_DEF_ROOT = "./data/process-definitions/";
    private static final String LLM_PLUGIN_ROOT = "./data/llm-plugins/";
    private static final String CAPABILITY_PLUGIN_ROOT = "./data/capability-plugins/";

    /** ★ DEAD-CONFIG-001：已审计 definitionId（每个定义只打一次，避免 listAll 反复刷日志） */
    private static final java.util.Set<String> AUDITED_DEFS =
        java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** 可选 VFS 存储：流程定义走 process-def 公共盘（scene.engine.vfs.processdef.enabled=true 时启用），VFS 失败降级本地 */
    private VfsFileStore processDefStore;

    @Autowired(required = false)
    public void initVfsStore(@Value("${scene.engine.vfs.processdef.enabled:false}") boolean vfsEnabled,
                             @Value("${scene.engine.vfs.processdef.userId:system}") String vfsUserId) {
        if (vfsEnabled) {
            this.processDefStore = new VfsFileStore(PROCESS_DEF_ROOT, VfsFolder.processDef(null).getPath(), vfsUserId, true);
            log.info("[JsonProcessDefinitionRepository] 流程定义已启用 VFS 存储 (prefix=process-def, userId={})", vfsUserId);
        }
    }

    // ===== 流程级 CRUD =====

    @Override
    public ProcessDefinition load(String definitionId) {
        ProcessDefinition def = readFile(processDefPath(definitionId), ProcessDefinition.class);
        normalizeWorkMode(def);
        // ★ DEAD-CONFIG-001：定义首次加载时审计"写了但无人消费"的 config 键（只响不通）
        HumanConfigKeyAuditor.audit(def, AUDITED_DEFS);
        return def;
    }

    @Override
    public void save(ProcessDefinition definition) {
        if (definition == null || definition.getDefinitionId() == null) {
            throw new IllegalArgumentException("definition and definitionId must not be null");
        }
        writeFile(processDefPath(definition.getDefinitionId()), definition);
    }

    @Override
    public void delete(String definitionId) {
        deleteFile(processDefPath(definitionId));
    }

    @Override
    public List<ProcessDefinition> listByWorkMode(String workMode) {
        // ★ T36-④：入参同样归一（历史会话里存的是 designer/work/build），否则"请求带旧值"仍匹配不上。
        final String want = (workMode == null || workMode.trim().isEmpty())
            ? null : WorkMode.normalize(workMode.trim());
        return listAll().stream()
            .filter(d -> want == null || want.equals(d.getWorkMode()))
            .collect(Collectors.toList());
    }

    @Override
    public List<ProcessDefinition> listAll() {
        List<ProcessDefinition> result = new ArrayList<>();
        List<Path> files = listJsonFiles(PROCESS_DEF_ROOT);
        for (Path file : files) {
            ProcessDefinition def = readFile(file, ProcessDefinition.class);
            if (def != null) {
                normalizeWorkMode(def);
                HumanConfigKeyAuditor.audit(def, AUDITED_DEFS);
                result.add(def);
            }
        }
        return result;
    }

    /**
     * ★ T36-④(2026-09-29)：加载时归一 workMode 旧值 → 权威词汇表（architect/business/chat）。
     *
     * <p>为什么必须做：{@code listByWorkMode} 是<b>精确比较</b>，而历史 definition.json 里可能存在
     * {@code designer}/{@code work}/{@code build}（旧面板默认值就会写出 {@code designer}）。
     * 不归一的后果是"流程写着 designer、请求带 architect ⇒ 永远匹配不上"——静默找不到流程，
     * 排查时只能靠猜。</p>
     *
     * <p>只归一<b>非空</b>值：{@code null} 在本仓语义是"不限模式"（见上面 filter 的 {@code workMode == null}），
     * 若把 null 归一成 chat 会把"不限"变成"仅 chat"，是行为回归。</p>
     */
    private void normalizeWorkMode(ProcessDefinition def) {
        // ★ 2026-11-09：load()/listAll() 在文件缺失时 readFile 可能返回 null，
        //   原实现直接 def.getWorkMode() → NPE（被上层降级为"取不到定义"）。
        if (def == null) {
            return;
        }
        String wm = def.getWorkMode();
        if (wm == null || wm.trim().isEmpty()) {
            return;
        }
        String normalized = WorkMode.normalize(wm.trim());
        if (!normalized.equals(wm)) {
            log.info("[ProcessDefRepo] workMode 归一: {} -> {} (definitionId={})", wm, normalized, def.getDefinitionId());
            def.setWorkMode(normalized);
        }
    }

    // ===== 泳道级 CRUD =====

    @Override
    public SwimLaneDefinition loadSwimLane(String definitionId, String laneId) {
        // 泳道嵌套在 ProcessDefinition 内，需先加载流程定义再查找
        ProcessDefinition def = load(definitionId);
        if (def == null) return null;
        for (SwimLaneDefinition lane : def.getSwimLanes()) {
            if (laneId.equals(lane.getLaneId())) {
                return lane;
            }
        }
        return null;
    }

    @Override
    public void saveSwimLane(String definitionId, SwimLaneDefinition swimLane) {
        ProcessDefinition def = load(definitionId);
        if (def == null) {
            throw new IllegalArgumentException("ProcessDefinition not found: " + definitionId);
        }
        // 替换或追加泳道
        boolean replaced = false;
        List<SwimLaneDefinition> lanes = def.getSwimLanes();
        for (int i = 0; i < lanes.size(); i++) {
            if (swimLane.getLaneId().equals(lanes.get(i).getLaneId())) {
                lanes.set(i, swimLane);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            lanes.add(swimLane);
        }
        save(def);
    }

    @Override
    public void deleteSwimLane(String definitionId, String laneId) {
        ProcessDefinition def = load(definitionId);
        if (def == null) return;
        def.getSwimLanes().removeIf(l -> laneId.equals(l.getLaneId()));
        save(def);
    }

    // ===== 活动级 CRUD =====

    @Override
    public ActivityDefinition loadActivity(String definitionId, String activityId) {
        SwimLaneDefinition lane = findSwimLaneByActivity(definitionId, activityId);
        if (lane == null) return null;
        return lane.findActivity(activityId);
    }

    @Override
    public void saveActivity(String definitionId, ActivityDefinition activity) {
        ProcessDefinition def = load(definitionId);
        if (def == null) {
            throw new IllegalArgumentException("ProcessDefinition not found: " + definitionId);
        }
        // 查找所属泳道
        SwimLaneDefinition targetLane = null;
        if (activity.getSwimLaneId() != null) {
            for (SwimLaneDefinition lane : def.getSwimLanes()) {
                if (activity.getSwimLaneId().equals(lane.getLaneId())) {
                    targetLane = lane;
                    break;
                }
            }
        }
        // 如果找不到指定泳道，放到第一个泳道
        if (targetLane == null && !def.getSwimLanes().isEmpty()) {
            targetLane = def.getSwimLanes().get(0);
            activity.setSwimLaneId(targetLane.getLaneId());
        }
        if (targetLane == null) {
            throw new IllegalArgumentException("No swimlane found for activity: " + activity.getActivityId());
        }
        // 替换或追加活动
        boolean replaced = false;
        List<ActivityDefinition> activities = targetLane.getActivities();
        for (int i = 0; i < activities.size(); i++) {
            if (activity.getActivityId().equals(activities.get(i).getActivityId())) {
                activities.set(i, activity);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            targetLane.addActivity(activity);
        }
        save(def);
    }

    @Override
    public void deleteActivity(String definitionId, String activityId) {
        ProcessDefinition def = load(definitionId);
        if (def == null) return;
        for (SwimLaneDefinition lane : def.getSwimLanes()) {
            lane.getActivities().removeIf(a -> activityId.equals(a.getActivityId()));
        }
        save(def);
    }

    // ===== 路由级 CRUD =====

    @Override
    public Transition loadTransition(String definitionId, String transitionId) {
        ProcessDefinition def = load(definitionId);
        if (def == null) return null;
        for (Transition t : def.getTransitions()) {
            if (transitionId.equals(t.getTransitionId())) {
                return t;
            }
        }
        return null;
    }

    @Override
    public void saveTransition(String definitionId, Transition transition) {
        ProcessDefinition def = load(definitionId);
        if (def == null) {
            throw new IllegalArgumentException("ProcessDefinition not found: " + definitionId);
        }
        boolean replaced = false;
        List<Transition> transitions = def.getTransitions();
        for (int i = 0; i < transitions.size(); i++) {
            if (transition.getTransitionId().equals(transitions.get(i).getTransitionId())) {
                transitions.set(i, transition);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            transitions.add(transition);
        }
        save(def);
    }

    @Override
    public void deleteTransition(String definitionId, String transitionId) {
        ProcessDefinition def = load(definitionId);
        if (def == null) return;
        def.getTransitions().removeIf(t -> transitionId.equals(t.getTransitionId()));
        save(def);
    }

    @Override
    public List<Transition> loadOutgoingTransitions(String definitionId, String sourceId) {
        ProcessDefinition def = load(definitionId);
        if (def == null) return Collections.emptyList();
        List<Transition> result = new ArrayList<>();
        for (Transition t : def.getTransitions()) {
            if (sourceId.equals(t.getSourceId())) {
                result.add(t);
            }
        }
        return result;
    }

    @Override
    public List<Transition> loadIncomingTransitions(String definitionId, String targetId) {
        ProcessDefinition def = load(definitionId);
        if (def == null) return Collections.emptyList();
        List<Transition> result = new ArrayList<>();
        for (Transition t : def.getTransitions()) {
            if (targetId.equals(t.getTargetId())) {
                result.add(t);
            }
        }
        return result;
    }

    @Override
    public List<Transition> loadAllTransitions(String definitionId) {
        ProcessDefinition def = load(definitionId);
        if (def == null) return Collections.emptyList();
        return new ArrayList<>(def.getTransitions());
    }

    // ===== 知识绑定 CRUD =====

    @Override
    public List<KnowledgeBinding> loadKnowledgeBindings(String definitionId, String swimLaneId, String activityId) {
        ProcessDefinition def = load(definitionId);
        if (def == null) return Collections.emptyList();
        List<KnowledgeBinding> result = new ArrayList<>();
        for (KnowledgeBinding kb : def.getKnowledgeBindings()) {
            if (!definitionId.equals(kb.getProcessDefinitionId())) continue;
            if (swimLaneId != null && !swimLaneId.equals(kb.getSwimLaneId())) continue;
            if (activityId != null && !activityId.equals(kb.getActivityId())) continue;
            result.add(kb);
        }
        return result;
    }

    @Override
    public void saveKnowledgeBinding(String definitionId, KnowledgeBinding binding) {
        ProcessDefinition def = load(definitionId);
        if (def == null) {
            throw new IllegalArgumentException("ProcessDefinition not found: " + definitionId);
        }
        binding.setProcessDefinitionId(definitionId);
        boolean replaced = false;
        List<KnowledgeBinding> bindings = def.getKnowledgeBindings();
        for (int i = 0; i < bindings.size(); i++) {
            if (binding.getBindingId() != null && binding.getBindingId().equals(bindings.get(i).getBindingId())) {
                bindings.set(i, binding);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            bindings.add(binding);
        }
        save(def);
    }

    @Override
    public void deleteKnowledgeBinding(String definitionId, String bindingId) {
        ProcessDefinition def = load(definitionId);
        if (def == null) return;
        def.getKnowledgeBindings().removeIf(kb -> bindingId.equals(kb.getBindingId()));
        save(def);
    }

    // ===== LLM插件 CRUD =====

    @Override
    public LlmPluginDefinition loadLlmPlugin(String pluginId) {
        return readFile(llmPluginPath(pluginId), LlmPluginDefinition.class);
    }

    @Override
    public void saveLlmPlugin(LlmPluginDefinition plugin) {
        if (plugin == null || plugin.getPluginId() == null) {
            throw new IllegalArgumentException("plugin and pluginId must not be null");
        }
        writeFile(llmPluginPath(plugin.getPluginId()), plugin);
    }

    @Override
    public void deleteLlmPlugin(String pluginId) {
        deleteFile(llmPluginPath(pluginId));
    }

    @Override
    public List<LlmPluginDefinition> listLlmPlugins() {
        List<LlmPluginDefinition> result = new ArrayList<>();
        List<Path> files = listJsonFiles(LLM_PLUGIN_ROOT);
        for (Path file : files) {
            LlmPluginDefinition plugin = readFile(file, LlmPluginDefinition.class);
            if (plugin != null) {
                result.add(plugin);
            }
        }
        return result;
    }

    // ===== 能力插件 CRUD =====

    @Override
    public CapabilityPluginDefinition loadCapabilityPlugin(String pluginId) {
        return readFile(capabilityPluginPath(pluginId), CapabilityPluginDefinition.class);
    }

    @Override
    public void saveCapabilityPlugin(CapabilityPluginDefinition plugin) {
        if (plugin == null || plugin.getPluginId() == null) {
            throw new IllegalArgumentException("plugin and pluginId must not be null");
        }
        writeFile(capabilityPluginPath(plugin.getPluginId()), plugin);
    }

    @Override
    public void deleteCapabilityPlugin(String pluginId) {
        deleteFile(capabilityPluginPath(pluginId));
    }

    @Override
    public List<CapabilityPluginDefinition> listCapabilityPlugins() {
        List<CapabilityPluginDefinition> result = new ArrayList<>();
        List<Path> files = listJsonFiles(CAPABILITY_PLUGIN_ROOT);
        for (Path file : files) {
            CapabilityPluginDefinition plugin = readFile(file, CapabilityPluginDefinition.class);
            if (plugin != null) {
                result.add(plugin);
            }
        }
        return result;
    }

    // ===== 内部辅助方法 =====

    private Path processDefPath(String definitionId) {
        return Paths.get(PROCESS_DEF_ROOT, definitionId + ".json");
    }

    private Path llmPluginPath(String pluginId) {
        return Paths.get(LLM_PLUGIN_ROOT, pluginId + ".json");
    }

    private Path capabilityPluginPath(String pluginId) {
        return Paths.get(CAPABILITY_PLUGIN_ROOT, pluginId + ".json");
    }

    private <T> T readFile(Path path, Class<T> clazz) {
        // ★ VFS 优先：process-definitions 走 process-def 公共盘
        if (isProcessDefPath(path)) {
            String vfsData = processDefStore.load(keyFromPath(path));
            if (vfsData != null) {
                try {
                    return JSON.parseObject(vfsData, clazz);
                } catch (Exception e) {
                    log.warn("[JsonProcessDefinitionRepository] VFS 解析失败，降级本地: {}", path);
                }
            }
        }
        if (!Files.exists(path)) {
            return null;
        }
        try {
            byte[] bytes = Files.readAllBytes(path);
            return JSON.parseObject(new String(bytes, StandardCharsets.UTF_8), clazz);
        } catch (Exception e) {
            log.warn("[JsonProcessDefinitionRepository] Failed to read file: path={}, error={}", path, e.getMessage());
            return null;
        }
    }

    private void writeFile(Path path, Object obj) {
        // ★ VFS 优先：process-definitions 写 process-def 公共盘
        if (isProcessDefPath(path) && processDefStore != null
                && processDefStore.save(keyFromPath(path), JSON.toJSONString(obj))) {
            return;
        }
        try {
            Files.createDirectories(path.getParent());
            String json = JSON.toJSONString(obj);
            Files.write(path, json.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new RuntimeException("Failed to write file: " + path, e);
        }
    }

    private void deleteFile(Path path) {
        // ★ VFS 优先：process-definitions 删 process-def 公共盘
        if (isProcessDefPath(path) && processDefStore != null
                && processDefStore.delete(keyFromPath(path))) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.warn("[JsonProcessDefinitionRepository] Failed to delete file: path={}, error={}", path, e.getMessage());
        }
    }

    private List<Path> listJsonFiles(String rootDir) {
        Path root = Paths.get(rootDir);
        if (!Files.isDirectory(root)) {
            return Collections.emptyList();
        }
        try (Stream<Path> stream = Files.list(root)) {
            return stream
                .filter(p -> p.toString().endsWith(".json"))
                .collect(Collectors.toList());
        } catch (IOException e) {
            log.warn("[JsonProcessDefinitionRepository] Failed to list files: dir={}, error={}", rootDir, e.getMessage());
            return Collections.emptyList();
        }
    }

    // ===== VFS 流程定义辅助 =====

    /** 判断路径是否属于 process-definitions 目录（走 process-def VFS 公共盘） */
    private boolean isProcessDefPath(Path path) {
        if (path == null || processDefStore == null) {
            return false;
        }
        try {
            Path root = Paths.get(PROCESS_DEF_ROOT).toAbsolutePath().normalize();
            return path.toAbsolutePath().normalize().startsWith(root);
        } catch (Exception e) {
            return false;
        }
    }

    /** 从 process-definitions 路径提取 VFS key（文件名去 .json） */
    private String keyFromPath(Path path) {
        String name = path.getFileName().toString();
        if (name.endsWith(".json")) {
            return name.substring(0, name.length() - 5);
        }
        return name;
    }

    private SwimLaneDefinition findSwimLaneByActivity(String definitionId, String activityId) {
        ProcessDefinition def = load(definitionId);
        if (def == null) return null;
        for (SwimLaneDefinition lane : def.getSwimLanes()) {
            if (lane.findActivity(activityId) != null) {
                return lane;
            }
        }
        return null;
    }
}
