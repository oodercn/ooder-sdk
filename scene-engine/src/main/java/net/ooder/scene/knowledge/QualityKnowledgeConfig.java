package net.ooder.scene.knowledge;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import net.ooder.scene.knowledge.QualityKnowledgeConfig;

/**
 * 质量层知识库配置加载器 - 从JSON配置文件加载场景完整性检测清单。
 *
 * <p>替代ClsValidationStep中的硬编码SCENARIO_CHECKLISTS和UNIVERSAL_CHECKLIST，
 * 支持运行时热更新和知识库RAG增强。</p>
 *
 * <p>配置文件路径：classpath:knowledge/quality-knowledge-config.json</p>
 */
public class QualityKnowledgeConfig {

    private static final Logger log = LoggerFactory.getLogger(QualityKnowledgeConfig.class);
    private static final String CONFIG_PATH = "knowledge/quality-knowledge-config.json";
    private static volatile QualityKnowledgeConfig INSTANCE;

    private final List<String> universalChecklist = new ArrayList<>();
    private final Map<String, ScenarioDef> scenarioChecklists = new LinkedHashMap<>();
    private final Map<String, String> scenarioMapping = new ConcurrentHashMap<>();
    private final Map<String, String> layoutSceneMapping = new ConcurrentHashMap<>();
    private final Map<String, String> metadataSceneMapping = new ConcurrentHashMap<>();

    public static class ScenarioDef {
        private final String name;
        private final List<String> requiredComponents;
        private final List<String> requiredEvents;
        private final List<String> items;

        public ScenarioDef(String name, List<String> requiredComponents, List<String> requiredEvents, List<String> items) {
            this.name = name;
            this.requiredComponents = Collections.unmodifiableList(requiredComponents != null ? requiredComponents : Collections.emptyList());
            this.requiredEvents = Collections.unmodifiableList(requiredEvents != null ? requiredEvents : Collections.emptyList());
            this.items = Collections.unmodifiableList(items != null ? items : Collections.emptyList());
        }

        public String getName() { return name; }
        public List<String> getRequiredComponents() { return requiredComponents; }
        public List<String> getRequiredEvents() { return requiredEvents; }
        public List<String> getItems() { return items; }
    }

    private QualityKnowledgeConfig() { loadConfig(); }

    public static QualityKnowledgeConfig getInstance() {
        if (INSTANCE == null) {
            synchronized (QualityKnowledgeConfig.class) {
                if (INSTANCE == null) { INSTANCE = new QualityKnowledgeConfig(); }
            }
        }
        return INSTANCE;
    }

    public static void reload() {
        synchronized (QualityKnowledgeConfig.class) {
            INSTANCE = new QualityKnowledgeConfig();
        }
        log.info("[QualityKnowledgeConfig] 配置已重新加载");
    }

    @SuppressWarnings("unchecked")
    private void loadConfig() {
        try (InputStream is = getClass().getClassLoader().getResourceAsStream(CONFIG_PATH)) {
            if (is == null) {
                log.warn("[QualityKnowledgeConfig] 配置文件不存在: {}, 使用内置降级配置", CONFIG_PATH);
                loadFallback();
                return;
            }

            BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) { sb.append(line); }
            JSONObject config = JSON.parseObject(sb.toString());

            // 加载通用清单
            List<String> universal = config.getList("universalChecklist", String.class);
            if (universal != null) { universalChecklist.addAll(universal); }

            // 加载场景清单
            JSONObject scenarios = config.getJSONObject("scenarioChecklists");
            if (scenarios != null) {
                for (String key : scenarios.keySet()) {
                    JSONObject scenarioObj = scenarios.getJSONObject(key);
                    String name = scenarioObj.getString("name");
                    List<String> requiredComponents = scenarioObj.getList("requiredComponents", String.class);
                    List<String> requiredEvents = scenarioObj.getList("requiredEvents", String.class);
                    List<String> items = scenarioObj.getList("items", String.class);
                    scenarioChecklists.put(key, new ScenarioDef(name, requiredComponents, requiredEvents, items));
                }
            }

            // 加载场景映射
            JSONObject scenarioMap = config.getJSONObject("scenarioMapping");
            if (scenarioMap != null) {
                for (Map.Entry<String, Object> entry : scenarioMap.entrySet()) {
                    scenarioMapping.put(entry.getKey(), entry.getValue().toString());
                }
            }

            JSONObject layoutSceneMap = config.getJSONObject("layoutSceneMapping");
            if (layoutSceneMap != null) {
                for (Map.Entry<String, Object> entry : layoutSceneMap.entrySet()) {
                    layoutSceneMapping.put(entry.getKey(), entry.getValue().toString());
                }
            }

            JSONObject metadataSceneMap = config.getJSONObject("metadataSceneMapping");
            if (metadataSceneMap != null) {
                for (Map.Entry<String, Object> entry : metadataSceneMap.entrySet()) {
                    metadataSceneMapping.put(entry.getKey(), entry.getValue().toString());
                }
            }

            log.info("[QualityKnowledgeConfig] 配置加载完成: universal={}项, scenarios={}种, mapping={}条",
                universalChecklist.size(), scenarioChecklists.size(), scenarioMapping.size());

        } catch (Exception e) {
            log.error("[QualityKnowledgeConfig] 配置加载失败: {}", e.getMessage());
            loadFallback();
        }
    }

    /** 降级配置 - 确保至少有基础的CRUD场景 */
    private void loadFallback() {
        universalChecklist.addAll(Arrays.asList(
            "U-01: className必须使用view.前缀的英文驼峰命名",
            "U-02: key必须为ood.Module",
            "U-05: 不应有乱码（???等问号字符）",
            "U-07: moduleName不应为哈希值",
            "U-08: 组件树结构应完整",
            "U-11: Grid/TreeGrid场景必须有dataUrl属性配置",
            "U-12: Form场景必须有saveUrl属性配置"
        ));
        scenarioChecklists.put("CRUD_FORM", new ScenarioDef("CRUD表单场景(降级)",
            Arrays.asList("FormLayout", "PAGECTX"), Arrays.asList("SAVE", "FormCallBack"),
            Arrays.asList("CF-01: 必须有FormLayout组件", "CF-03: 必须有SAVE事件")));
        scenarioChecklists.put("CRUD_GRID", new ScenarioDef("CRUD列表场景(降级)",
            Arrays.asList("TreeGrid", "PAGECTX"), Arrays.asList("RELOAD", "GridCallBack"),
            Arrays.asList("CG-01: 必须有TreeGrid组件", "CG-03: 必须有RELOAD事件")));
        scenarioMapping.put("FormLayout", "CRUD_FORM");
        scenarioMapping.put("TreeGrid", "CRUD_GRID");
    }

    // ========== Getters ==========

    public List<String> getUniversalChecklist() { return universalChecklist; }

    public ScenarioDef getScenarioDef(String scenarioType) { return scenarioChecklists.get(scenarioType); }

    public Map<String, ScenarioDef> getAllScenarioDefs() { return Collections.unmodifiableMap(scenarioChecklists); }

    public List<String> getScenarioChecklist(String scenarioType) {
        ScenarioDef def = scenarioChecklists.get(scenarioType);
        return def != null ? def.getItems() : Collections.emptyList();
    }

    public List<String> getRequiredComponents(String scenarioType) {
        ScenarioDef def = scenarioChecklists.get(scenarioType);
        return def != null ? def.getRequiredComponents() : Collections.emptyList();
    }

    public List<String> getRequiredEvents(String scenarioType) {
        ScenarioDef def = scenarioChecklists.get(scenarioType);
        return def != null ? def.getRequiredEvents() : Collections.emptyList();
    }

    public String resolveScenario(String componentType) { return scenarioMapping.getOrDefault(componentType, "CRUD_FORM"); }

    public String resolveLayoutScene(String layoutScene) { return layoutSceneMapping.getOrDefault(layoutScene, null); }

    public String resolveMetadataScene(String metadataScene) { return metadataSceneMapping.getOrDefault(metadataScene, null); }

    public Collection<String> getAllScenarioTypes() { return scenarioChecklists.keySet(); }
}
