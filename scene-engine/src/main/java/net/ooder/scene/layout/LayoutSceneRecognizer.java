package net.ooder.scene.layout;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;

public class LayoutSceneRecognizer {

    private static final Logger log = LoggerFactory.getLogger(LayoutSceneRecognizer.class);
    private static final String SCORING_RULES_PATH = "skills/rad-component-reader/knowledge/layout-templates/layout-scoring-rules.json";
    private static final String TEMPLATES_DIR = "skills/rad-component-reader/knowledge/layout-templates/";

    private static volatile LayoutSceneRecognizer instance;
    private JSONObject scoringRules;
    private final Map<String, JSONObject> templates = new LinkedHashMap<>();

    private LayoutSceneRecognizer() { load(); }

    public static LayoutSceneRecognizer getInstance() {
        if (instance == null) {
            synchronized (LayoutSceneRecognizer.class) {
                if (instance == null) { instance = new LayoutSceneRecognizer(); }
            }
        }
        return instance;
    }

    private void load() {
        try {
            InputStream is = LayoutSceneRecognizer.class.getClassLoader().getResourceAsStream(SCORING_RULES_PATH);
            if (is != null) {
                BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
                reader.close();
                scoringRules = JSON.parseObject(sb.toString());
                log.info("[LayoutSceneRecognizer] 评分规则加载完成");
            }
        } catch (Exception e) {
            log.warn("[LayoutSceneRecognizer] 评分规则加载失败: {}", e.getMessage());
        }
    }

    private static final Map<String, String> SCENE_TYPE_TO_SCENARIO = new LinkedHashMap<>();
    static {
        SCENE_TYPE_TO_SCENARIO.put("CHART_REPORT", "chart-report");
        SCENE_TYPE_TO_SCENARIO.put("CHART_ONLY", "dashboard");
        SCENE_TYPE_TO_SCENARIO.put("CRUD_FORM", "crud-list");
        SCENE_TYPE_TO_SCENARIO.put("CRUD_GRID", "crud-list");
        SCENE_TYPE_TO_SCENARIO.put("LAYOUT", "dashboard");
        SCENE_TYPE_TO_SCENARIO.put("SVGPAPER", "workflow");
        SCENE_TYPE_TO_SCENARIO.put("PORTAL_DASHBOARD", "portal-dashboard");
        SCENE_TYPE_TO_SCENARIO.put("COCKPIT", "portal-dashboard");
    }

    public SceneResult recognize(String query, String componentType, List<String> fields) {
        return recognize(query, componentType, fields, null);
    }

    public SceneResult recognize(String query, String componentType, List<String> fields, String sceneTypeHint) {
        if (scoringRules == null) return new SceneResult("crud-list", "vertical-crud", 0);
        JSONObject scenarios = scoringRules.getJSONObject("scenarios");
        if (scenarios == null) return new SceneResult("crud-list", "vertical-crud", 0);

        Map<String, Double> scores = new LinkedHashMap<>();
        String lowerQuery = query != null ? query.toLowerCase() : "";

        for (Map.Entry<String, Object> entry : scenarios.entrySet()) {
            String scenarioId = entry.getKey();
            JSONObject scenario = (JSONObject) entry.getValue();
            double score = 0;
            JSONObject keywords = scenario.getJSONObject("keywords");
            if (keywords != null && !lowerQuery.isEmpty()) {
                for (Map.Entry<String, Object> kw : keywords.entrySet()) {
                    if (lowerQuery.contains(kw.getKey().toLowerCase())) score += ((Number) kw.getValue()).doubleValue();
                }
            }
            JSONObject contentTypes = scenario.getJSONObject("contentTypes");
            if (contentTypes != null && componentType != null) {
                String lowerCt = componentType.toLowerCase();
                for (Map.Entry<String, Object> ct : contentTypes.entrySet()) {
                    if (lowerCt.contains(ct.getKey().toLowerCase())) score += ((Number) ct.getValue()).doubleValue();
                }
            }
            JSONObject negativeSignals = scenario.getJSONObject("negativeSignals");
            if (negativeSignals != null && componentType != null) {
                String lowerCt = componentType.toLowerCase();
                for (Map.Entry<String, Object> ns : negativeSignals.entrySet()) {
                    if (lowerCt.contains(ns.getKey().toLowerCase())) score += ((Number) ns.getValue()).doubleValue();
                }
            }
            scores.put(scenarioId, score);
        }

        if (sceneTypeHint != null && SCENE_TYPE_TO_SCENARIO.containsKey(sceneTypeHint)) {
            String targetScenario = SCENE_TYPE_TO_SCENARIO.get(sceneTypeHint);
            double currentScore = scores.getOrDefault(targetScenario, 0.0);
            double boostScore = currentScore + 30;
            scores.put(targetScenario, boostScore);
            log.info("[LayoutSceneRecognizer] sceneType提示增强: {} → scenario={}, boost {} → {}",
                sceneTypeHint, targetScenario, currentScore, boostScore);
        }

        List<Map.Entry<String, Double>> sorted = scores.entrySet().stream()
            .sorted(Map.Entry.<String, Double>comparingByValue().reversed()).collect(Collectors.toList());
        String bestScenario = sorted.get(0).getKey();
        double bestScore = sorted.get(0).getValue();

        int minConfidence = scoringRules.getIntValue("minConfidenceScore", 15);
        if (bestScore < minConfidence) {
            String defaultScenario = scoringRules.getString("defaultScenario");
            bestScenario = defaultScenario != null ? defaultScenario : "crud-list";
        }

        JSONObject scenarioObj = scenarios.getJSONObject(bestScenario);
        String preferredTemplate = scenarioObj != null ? scenarioObj.getString("preferredTemplate") : "vertical-crud";

        if (scenarioObj != null) {
            JSONObject altCondition = scenarioObj.getJSONObject("altCondition");
            if (altCondition != null) {
                boolean switchToAlt = false;
                JSONArray altKwArr = altCondition.getJSONArray("keywords");
                if (altKwArr != null) { for (int i = 0; i < altKwArr.size(); i++) { if (lowerQuery.contains(altKwArr.getString(i).toLowerCase())) { switchToAlt = true; break; } } }
                if (!switchToAlt && componentType != null) {
                    JSONArray altCtArr = altCondition.getJSONArray("contentTypes");
                    if (altCtArr != null) { for (int i = 0; i < altCtArr.size(); i++) { if (componentType.toLowerCase().contains(altCtArr.getString(i).toLowerCase())) { switchToAlt = true; break; } } }
                }
                if (switchToAlt) { String altTemplate = altCondition.getString("switchTo"); if (altTemplate != null) preferredTemplate = altTemplate; }
            }
        }

        JSONArray resolutionRules = scoringRules.getJSONArray("resolutionRules");
        if (resolutionRules != null && sorted.size() > 1) {
            String secondScenario = sorted.get(1).getKey();
            double secondScore = sorted.get(1).getValue();
            if (bestScore - secondScore < 10) {
                for (int i = 0; i < resolutionRules.size(); i++) {
                    JSONObject rule = resolutionRules.getJSONObject(i);
                    JSONArray conflict = rule.getJSONArray("conflict");
                    if (conflict != null && conflict.contains(bestScenario) && conflict.contains(secondScenario)) {
                        JSONArray whenKw = rule.getJSONArray("whenKeywordsPresent");
                        if (whenKw != null) {
                            for (int j = 0; j < whenKw.size(); j++) {
                                if (lowerQuery.contains(whenKw.getString(j).toLowerCase())) {
                                    String prefer = rule.getString("prefer");
                                    if (prefer != null && !prefer.equals(bestScenario)) {
                                        bestScenario = prefer;
                                        JSONObject preferObj = scenarios.getJSONObject(prefer);
                                        preferredTemplate = preferObj != null ? preferObj.getString("preferredTemplate") : preferredTemplate;
                                    }
                                    break;
                                }
                            }
                        }
                    }
                }
            }
        }

        log.info("[LayoutSceneRecognizer] 场景识别: scenario={}, template={}, score={}", bestScenario, preferredTemplate, bestScore);
        return new SceneResult(bestScenario, preferredTemplate, bestScore);
    }

    public JSONObject getTemplate(String templateId) {
        if (templates.containsKey(templateId)) return templates.get(templateId);
        try {
            InputStream is = LayoutSceneRecognizer.class.getClassLoader().getResourceAsStream(TEMPLATES_DIR + templateId + ".json");
            if (is != null) {
                BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder(); String line;
                while ((line = reader.readLine()) != null) sb.append(line);
                reader.close();
                JSONObject template = JSON.parseObject(sb.toString());
                templates.put(templateId, template);
                return template;
            }
        } catch (Exception e) { log.warn("[LayoutSceneRecognizer] 模板加载失败: {} - {}", templateId, e.getMessage()); }
        return null;
    }

    public static class SceneResult {
        public final String scenarioId;
        public final String templateId;
        public final double score;
        public SceneResult(String scenarioId, String templateId, double score) { this.scenarioId = scenarioId; this.templateId = templateId; this.score = score; }
    }
}