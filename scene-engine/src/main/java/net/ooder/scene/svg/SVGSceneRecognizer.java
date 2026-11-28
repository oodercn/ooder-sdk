package net.ooder.scene.svg;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class SVGSceneRecognizer {

    private static final Logger log = LoggerFactory.getLogger(SVGSceneRecognizer.class);
    private static final String SCORING_RULES_PATH = "skills/svg-designer/knowledge/svg-scoring-rules.json";

    private static volatile SVGSceneRecognizer instance;
    private JSONObject scoringRules;

    private SVGSceneRecognizer() {
        load();
    }

    public static SVGSceneRecognizer getInstance() {
        if (instance == null) {
            synchronized (SVGSceneRecognizer.class) {
                if (instance == null) {
                    instance = new SVGSceneRecognizer();
                }
            }
        }
        return instance;
    }

    private void load() {
        try {
            InputStream is = SVGSceneRecognizer.class.getClassLoader().getResourceAsStream(SCORING_RULES_PATH);
            if (is != null) {
                BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line);
                }
                reader.close();
                scoringRules = JSON.parseObject(sb.toString());
                log.info("[SVGSceneRecognizer] SVG评分规则加载完成");
            }
        } catch (Exception e) {
            log.warn("[SVGSceneRecognizer] SVG评分规则加载失败: {}", e.getMessage());
        }
    }

    public SVGSceneResult recognize(String query, String componentType) {
        SVGSceneResult result = new SVGSceneResult();

        if (scoringRules != null) {
            recognizeFromRules(query, componentType, result);
        } else {
            recognizeFromKeywords(query, result);
        }

        applyCrossValidation(result);
        result.confidence = calculateConfidence(result);

        log.info("[SVGSceneRecognizer] 场景识别: diagramType={}, styleIntent={}, eventIntent={}, behaviorIntent={}, confidence={}",
            result.diagramType, result.styleIntent, result.eventIntent, result.behaviorIntent, result.confidence);
        return result;
    }

    private void recognizeFromRules(String query, String componentType, SVGSceneResult result) {
        JSONObject dimensions = scoringRules.getJSONObject("dimensions");
        if (dimensions == null) return;

        String lowerQuery = query != null ? query.toLowerCase() : "";

        JSONObject diagramTypes = dimensions.getJSONObject("diagramType");
        if (diagramTypes != null) {
            String bestType = null;
            double bestScore = 0;
            for (Map.Entry<String, Object> entry : diagramTypes.entrySet()) {
                String typeId = entry.getKey();
                JSONObject typeConfig = (JSONObject) entry.getValue();
                JSONObject keywords = typeConfig.getJSONObject("keywords");
                double score = 0;
                if (keywords != null && !lowerQuery.isEmpty()) {
                    for (Map.Entry<String, Object> kw : keywords.entrySet()) {
                        if (lowerQuery.contains(kw.getKey().toLowerCase())) {
                            score += ((Number) kw.getValue()).doubleValue();
                        }
                    }
                }
                if (score > bestScore) {
                    bestScore = score;
                    bestType = typeId;
                }
            }
            if (bestType != null) {
                result.diagramType = bestType;
            }
        }

        JSONObject styleIntents = dimensions.getJSONObject("styleIntent");
        if (styleIntents != null) {
            String bestIntent = null;
            double bestScore = 0;
            for (Map.Entry<String, Object> entry : styleIntents.entrySet()) {
                String intentId = entry.getKey();
                JSONObject intentConfig = (JSONObject) entry.getValue();
                JSONObject keywords = intentConfig.getJSONObject("keywords");
                double score = 0;
                if (keywords != null && !lowerQuery.isEmpty()) {
                    for (Map.Entry<String, Object> kw : keywords.entrySet()) {
                        if (lowerQuery.contains(kw.getKey().toLowerCase())) {
                            score += ((Number) kw.getValue()).doubleValue();
                        }
                    }
                }
                if (score > bestScore) {
                    bestScore = score;
                    bestIntent = intentId;
                }
            }
            if (bestIntent != null) {
                result.styleIntent = bestIntent;
            }
        }

        JSONObject eventIntents = dimensions.getJSONObject("eventIntent");
        if (eventIntents != null) {
            String bestIntent = null;
            double bestScore = 0;
            for (Map.Entry<String, Object> entry : eventIntents.entrySet()) {
                String intentId = entry.getKey();
                JSONObject intentConfig = (JSONObject) entry.getValue();
                JSONObject keywords = intentConfig.getJSONObject("keywords");
                double score = 0;
                if (keywords != null && !lowerQuery.isEmpty()) {
                    for (Map.Entry<String, Object> kw : keywords.entrySet()) {
                        if (lowerQuery.contains(kw.getKey().toLowerCase())) {
                            score += ((Number) kw.getValue()).doubleValue();
                        }
                    }
                }
                if (score > bestScore) {
                    bestScore = score;
                    bestIntent = intentId;
                }
            }
            if (bestIntent != null) {
                result.eventIntent = bestIntent;
            }
        }

        JSONObject behaviorIntents = dimensions.getJSONObject("behaviorIntent");
        if (behaviorIntents != null) {
            String bestIntent = null;
            double bestScore = 0;
            for (Map.Entry<String, Object> entry : behaviorIntents.entrySet()) {
                String intentId = entry.getKey();
                JSONObject intentConfig = (JSONObject) entry.getValue();
                JSONObject keywords = intentConfig.getJSONObject("keywords");
                double score = 0;
                if (keywords != null && !lowerQuery.isEmpty()) {
                    for (Map.Entry<String, Object> kw : keywords.entrySet()) {
                        if (lowerQuery.contains(kw.getKey().toLowerCase())) {
                            score += ((Number) kw.getValue()).doubleValue();
                        }
                    }
                }
                if (score > bestScore) {
                    bestScore = score;
                    bestIntent = intentId;
                }
            }
            if (bestIntent != null) {
                result.behaviorIntent = bestIntent;
            }
        }
    }

    private void recognizeFromKeywords(String query, SVGSceneResult result) {
        if (query == null) return;
        String lower = query.toLowerCase();

        String[][] diagramMappings = {
            {"流程图", "flowchart"}, {"flowchart", "flowchart"}, {"flow", "flowchart"},
            {"架构图", "architecture"}, {"系统架构", "architecture"}, {"技术架构", "architecture"},
            {"组织架构图", "orgchart"}, {"组织结构", "orgchart"}, {"orgchart", "orgchart"},
            {"思维导图", "mindmap"}, {"脑图", "mindmap"}, {"mindmap", "mindmap"},
            {"拓扑图", "topology"}, {"网络拓扑", "topology"}, {"topology", "topology"},
            {"网络图", "network"}, {"network", "network"},
            {"uml", "uml"}, {"类图", "uml"}, {"时序图", "uml"},
            {"er图", "erd"}, {"实体关系", "erd"},
            {"时间线", "timeline"}, {"甘特图", "timeline"},
        };
        for (String[] mapping : diagramMappings) {
            if (lower.contains(mapping[0])) {
                result.diagramType = mapping[1];
                break;
            }
        }
        if (result.diagramType == null && (lower.contains("图") || lower.contains("diagram") || lower.contains("画布"))) {
            result.diagramType = "flowchart";
        }

        if (lower.contains("暗色") || lower.contains("深色") || lower.contains("dark") || lower.contains("夜间")) {
            result.styleIntent = "dark";
        } else if (lower.contains("高对比") || lower.contains("高亮")) {
            result.styleIntent = "high-contrast";
        } else {
            result.styleIntent = "light";
        }

        if (lower.contains("只读") || lower.contains("不可编辑") || lower.contains("展示") || lower.contains("演示")) {
            result.eventIntent = "readonly";
        } else if (lower.contains("可交互") || lower.contains("可点击") || lower.contains("可拖拽") || lower.contains("可编辑")) {
            result.eventIntent = "interactive";
        } else {
            result.eventIntent = "default";
        }

        if (lower.contains("只读") || lower.contains("不可编辑") || lower.contains("展示")) {
            result.behaviorIntent = "viewonly";
        } else if (lower.contains("可导出") || lower.contains("导出") || lower.contains("下载")) {
            result.behaviorIntent = "exportable";
        } else if (lower.contains("协作") || lower.contains("共享") || lower.contains("多人")) {
            result.behaviorIntent = "collaborative";
        } else {
            result.behaviorIntent = "editable";
        }
    }

    private void applyCrossValidation(SVGSceneResult result) {
        if ("readonly".equals(result.eventIntent) && "editable".equals(result.behaviorIntent)) {
            result.behaviorIntent = "viewonly";
        }
        if ("interactive".equals(result.eventIntent) && "viewonly".equals(result.behaviorIntent)) {
            result.behaviorIntent = "editable";
        }
        if ("dark".equals(result.styleIntent) && result.diagramType == null) {
            result.diagramType = "flowchart";
        }
    }

    private double calculateConfidence(SVGSceneResult result) {
        double confidence = 0.0;
        if (result.diagramType != null) confidence += 0.4;
        if (!"light".equals(result.styleIntent)) confidence += 0.15;
        if (!"default".equals(result.eventIntent)) confidence += 0.15;
        if (!"editable".equals(result.behaviorIntent)) confidence += 0.15;
        if (result.diagramType != null && result.styleIntent != null) confidence += 0.15;
        return Math.min(confidence, 1.0);
    }

    public static class SVGSceneResult {
        public String diagramType;
        public String styleIntent = "light";
        public String eventIntent = "default";
        public String behaviorIntent = "editable";
        public double confidence;

        public boolean isDarkTheme() {
            return "dark".equals(styleIntent);
        }

        public boolean isHighContrast() {
            return "high-contrast".equals(styleIntent);
        }

        public boolean isReadonly() {
            return "readonly".equals(eventIntent) || "viewonly".equals(behaviorIntent);
        }

        public boolean isInteractive() {
            return "interactive".equals(eventIntent);
        }
    }
}
