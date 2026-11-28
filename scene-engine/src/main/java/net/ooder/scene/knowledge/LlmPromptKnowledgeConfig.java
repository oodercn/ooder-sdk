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
import net.ooder.scene.knowledge.LlmPromptKnowledgeConfig;

/**
 * LLM提示词知识库配置加载器 - 从JSON配置文件加载提示词模板和领域知识。
 *
 * <p>替代LlmFallbackStep/ClsValidationStep中的硬编码提示词，
 * 支持运行时热更新和知识库RAG增强。</p>
 *
 * <p>配置文件路径：classpath:knowledge/llm-prompt-config.json</p>
 */
public class LlmPromptKnowledgeConfig {

    private static final Logger log = LoggerFactory.getLogger(LlmPromptKnowledgeConfig.class);
    private static final String CONFIG_PATH = "knowledge/llm-prompt-config.json";
    private static volatile LlmPromptKnowledgeConfig INSTANCE;

    private final Map<String, PromptDef> prompts = new ConcurrentHashMap<>();
    private final Map<String, Object> domainKnowledge = new ConcurrentHashMap<>();
    private final Map<String, Object> moduleMeta = new ConcurrentHashMap<>();

    public static class PromptDef {
        private final String system;
        private final Map<String, Object> outputFormat;
        private final List<String> notes;
        private final List<String> strictRequirements;
        private final List<String> requirements;

        public PromptDef(String system, Map<String, Object> outputFormat, List<String> notes,
                         List<String> strictRequirements, List<String> requirements) {
            this.system = system;
            this.outputFormat = outputFormat != null ? Collections.unmodifiableMap(outputFormat) : Collections.emptyMap();
            this.notes = notes != null ? Collections.unmodifiableList(notes) : Collections.emptyList();
            this.strictRequirements = strictRequirements != null ? Collections.unmodifiableList(strictRequirements) : Collections.emptyList();
            this.requirements = requirements != null ? Collections.unmodifiableList(requirements) : Collections.emptyList();
        }

        public String getSystem() { return system; }
        public Map<String, Object> getOutputFormat() { return outputFormat; }
        public List<String> getNotes() { return notes; }
        public List<String> getStrictRequirements() { return strictRequirements; }
        public List<String> getRequirements() { return requirements; }
    }

    private LlmPromptKnowledgeConfig() { loadConfig(); }

    public static LlmPromptKnowledgeConfig getInstance() {
        if (INSTANCE == null) {
            synchronized (LlmPromptKnowledgeConfig.class) {
                if (INSTANCE == null) { INSTANCE = new LlmPromptKnowledgeConfig(); }
            }
        }
        return INSTANCE;
    }

    public static void reload() {
        synchronized (LlmPromptKnowledgeConfig.class) {
            INSTANCE = new LlmPromptKnowledgeConfig();
        }
        log.info("[LlmPromptKnowledgeConfig] 配置已重新加载");
    }

    private void loadConfig() {
        try (InputStream is = getClass().getClassLoader().getResourceAsStream(CONFIG_PATH)) {
            if (is == null) {
                log.warn("[LlmPromptKnowledgeConfig] 配置文件不存在: {}, 使用内置降级配置", CONFIG_PATH);
                loadFallback();
                return;
            }

            BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) { sb.append(line); }
            JSONObject config = JSON.parseObject(sb.toString());

            // 加载提示词
            JSONObject promptsObj = config.getJSONObject("prompts");
            if (promptsObj != null) {
                for (String key : promptsObj.keySet()) {
                    JSONObject promptObj = promptsObj.getJSONObject(key);
                    String system = promptObj.getString("system");
                    Map<String, Object> outputFormat = promptObj.getJSONObject("outputFormat") != null
                        ? new LinkedHashMap<>(promptObj.getJSONObject("outputFormat")) : null;
                    List<String> notes = promptObj.getList("notes", String.class);
                    List<String> strictReq = promptObj.getList("strictRequirements", String.class);
                    List<String> req = promptObj.getList("requirements", String.class);
                    prompts.put(key, new PromptDef(system, outputFormat, notes, strictReq, req));
                }
            }

            // 加载领域知识
            JSONObject dkObj = config.getJSONObject("domainKnowledge");
            if (dkObj != null) { domainKnowledge.putAll(dkObj); }

            // 加载模块元数据
            JSONObject mmObj = config.getJSONObject("moduleMeta");
            if (mmObj != null) { moduleMeta.putAll(mmObj); }

            log.info("[LlmPromptKnowledgeConfig] 配置加载完成: prompts={}个, domainKeys={}",
                prompts.size(), domainKnowledge.size());

        } catch (Exception e) {
            log.error("[LlmPromptKnowledgeConfig] 配置加载失败: {}", e.getMessage());
            loadFallback();
        }
    }

    private void loadFallback() {
        prompts.put("llmFallback_default", new PromptDef(
            "你是一个UI组件生成助手。根据用户的自然语言描述，提取以下信息并以JSON格式返回：",
            null, Arrays.asList("只返回JSON，不要包含其他文字"), null, null));
        prompts.put("llmValidation_default", new PromptDef(
            "你是一个严格的UI组件质量检测专家。请对以下生成的模块进行完整性检测。",
            null, null, null, null));
    }

    // ========== Getters ==========

    public PromptDef getPrompt(String key) { return prompts.get(key); }

    public String getPromptSystem(String key) {
        PromptDef def = prompts.get(key);
        return def != null ? def.getSystem() : null;
    }

    public Map<String, Object> getDomainKnowledge() { return domainKnowledge; }

    /**
     * ★ 2026-10-01（P1 硬编码迁移根治）：领域知识取值做**大小写与别名归一**。
     *
     * <p>真实缺陷：配置 {@code knowledge/llm-prompt-config.json#domainKnowledge} 的键为
     * {@code svg} / {@code chart} / {@code navContainer}，而调用方（{@code LlmFallbackStep}）
     * 查询的是 {@code "SVGPaper"} / {@code "Chart"} / {@code "NavContainer"}；本方法原为
     * <b>原样查表</b> ⇒ <b>永远 miss、一直走硬编码兜底</b>（知识外置形同虚设、
     * 也是 "hardcodedPrompts/hardcodedDegradation" 长期居高不下的直接根因之一）。</p>
     *
     * <p>修复：按「原键 → 小写键 → 别名表 → 忽略大小写遍历」四级查找，命中即返回。</p>
     */
    private static final Map<String, String> DOMAIN_ALIAS = new java.util.HashMap<>();
    static {
        DOMAIN_ALIAS.put("svgpaper", "svg");
        DOMAIN_ALIAS.put("echarts", "chart");
        DOMAIN_ALIAS.put("fchart", "chart");
        DOMAIN_ALIAS.put("fusionchartsxt", "chart");
    }

    public Object getDomainKnowledge(String key) {
        if (key == null) { return null; }
        Object v = domainKnowledge.get(key);                       // 1) 原键
        if (v != null) { return v; }
        String lower = key.toLowerCase();
        v = domainKnowledge.get(lower);                            // 2) 小写键
        if (v != null) { return v; }
        String alias = DOMAIN_ALIAS.get(lower);
        if (alias != null) {
            v = domainKnowledge.get(alias);                        // 3) 别名
            if (v != null) {
                log.debug("[LlmPromptKnowledgeConfig] 领域知识键归一命中: {} → {}", key, alias);
                return v;
            }
        }
        for (Map.Entry<String, Object> e : domainKnowledge.entrySet()) {   // 4) 忽略大小写
            if (e.getKey().equalsIgnoreCase(key)) { return e.getValue(); }
        }
        log.debug("[LlmPromptKnowledgeConfig] 领域知识未命中: key={}, 可用键={}", key, domainKnowledge.keySet());
        return null;
    }

    public Map<String, Object> getModuleMeta() { return moduleMeta; }

    /** 构建完整的fallback提示词（兼容LlmFallbackStep的buildFallbackPrompt逻辑） */
    public String buildFallbackPrompt(String promptKey) {
        PromptDef def = prompts.get(promptKey);
        if (def == null) return null;

        StringBuilder sb = new StringBuilder();
        sb.append("重要：只返回纯JSON对象，不要使用markdown代码块包裹，不要添加任何额外说明文字。\n\n");
        sb.append(def.getSystem()).append("\n\n");

        if (def.getOutputFormat() != null && !def.getOutputFormat().isEmpty()) {
            sb.append("请返回一个JSON对象，包含以下字段：\n{\n");
            for (Map.Entry<String, Object> entry : def.getOutputFormat().entrySet()) {
                sb.append("  \"").append(entry.getKey()).append("\": ").append(entry.getValue()).append(",\n");
            }
            sb.append("}\n\n");
        }

        if (!def.getNotes().isEmpty()) {
            sb.append("注意：\n");
            for (String note : def.getNotes()) {
                sb.append("- ").append(note).append("\n");
            }
        }

        if (!def.getStrictRequirements().isEmpty()) {
            sb.append("严格要求：\n");
            for (String req : def.getStrictRequirements()) {
                sb.append("- ").append(req).append("\n");
            }
        }

        return sb.toString();
    }
}
