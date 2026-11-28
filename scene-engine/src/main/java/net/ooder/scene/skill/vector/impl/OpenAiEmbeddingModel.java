package net.ooder.scene.skill.vector.impl;

import net.ooder.scene.skill.vector.EmbeddingConfig;
import net.ooder.scene.skill.vector.EmbeddingModel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

public class OpenAiEmbeddingModel implements EmbeddingModel {

    private static final Logger log = LoggerFactory.getLogger(OpenAiEmbeddingModel.class);

    private final String id;
    private final String name;
    private final int dimensions;
    private final int maxTokens;
    private final EmbeddingConfig config;
    private volatile boolean available = false;

    public OpenAiEmbeddingModel(EmbeddingConfig config) {
        this.config = config;
        this.id = config.getModel();
        this.name = "OpenAI " + config.getModel();
        this.dimensions = config.getDimension();
        this.maxTokens = 8191;
        checkAvailability();
    }

    public OpenAiEmbeddingModel(String apiKey, String model) {
        this(EmbeddingConfig.openai(apiKey, model));
    }

    private void checkAvailability() {
        available = config.getApiKey() != null && !config.getApiKey().isEmpty();
        if (available) {
            log.info("OpenAI embedding model {} is available", id);
        } else {
            log.warn("OpenAI embedding model {} is not available: API key not configured", id);
        }
    }

    @Override
    public String getId() {
        return id;
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public String getProvider() {
        return EmbeddingConfig.PROVIDER_OPENAI;
    }

    @Override
    public int getDimensions() {
        return dimensions;
    }

    @Override
    public int getMaxTokens() {
        return maxTokens;
    }

    @Override
    public List<Float> embed(String text) {
        if (!available) {
            throw new IllegalStateException("OpenAI embedding model not available: API key not configured");
        }

        List<List<Float>> results = callEmbeddingApi(List.of(text));
        return results.isEmpty() ? generateMockEmbedding(dimensions) : results.get(0);
    }

    /**
     * 批量嵌入。
     *
     * <p>★ 2026-10-02（修复真实缺陷）：原实现在「返回数量与输入不一致」时**整批回退 mock 向量**
     * （{@code generateMockEmbedding}）。线上实测：批量 32 条提交 Ollama {@code /v1/embeddings}
     * 出现 {@code Read timed out} → 返回 0 条 → **静默写入 mock 向量**，导致向量库被无意义向量污染、
     * 检索出现 {@code score=1.0} 与 30s 超时。</p>
     *
     * <p>改为：**分片调用**（每片 {@value #BATCH_SHARD_SIZE} 条，降低单请求体积/时延）+ **失败片返回
     * {@code null}**（由调用方跳过或回退逐条），**不再生成 mock 向量**，避免污染向量库。</p>
     */
    private static final int BATCH_SHARD_SIZE = 8;

    @Override
    public List<List<Float>> embedBatch(List<String> texts) {
        if (!available) {
            throw new IllegalStateException("OpenAI embedding model not available: API key not configured");
        }
        if (texts == null || texts.isEmpty()) { return new ArrayList<>(); }

        List<List<Float>> out = new ArrayList<>(texts.size());
        int shard = Math.max(1, Math.min(BATCH_SHARD_SIZE, texts.size()));
        for (int i = 0; i < texts.size(); i += shard) {
            List<String> part = texts.subList(i, Math.min(texts.size(), i + shard));
            List<List<Float>> r = callEmbeddingApi(part);
            if (r != null && r.size() == part.size()) {
                out.addAll(r);
            } else if (part.size() > 1) {
                // ★ 2026-11-14（AP-09 向量重建）：慢模型（本机 bge-m3 单条 ~20s）批量会触发
                //   Read timed out（默认 120s）⇒ 整批 null ⇒ 向量维度不匹配、索引失败。
                //   批量失败时**降级为逐条重试**，单条请求通常在超时内完成。
                log.warn("[OpenAiEmbeddingModel] batch shard failed (from={}, size={}, got={}) -> 逐条重试",
                    i, part.size(), (r == null ? "null" : r.size()));
                for (String one : part) {
                    List<List<Float>> single = callEmbeddingApi(java.util.Collections.singletonList(one));
                    if (single != null && single.size() == 1) {
                        out.addAll(single);
                    } else {
                        log.warn("[OpenAiEmbeddingModel] single embed failed after batch fallback (from={}) -> null", i);
                        out.add(null);
                    }
                }
            } else {
                log.warn("[OpenAiEmbeddingModel] batch shard failed (from={}, size={}, got={}) -> null(跳过, 不回退 mock)",
                    i, part.size(), (r == null ? "null" : r.size()));
                for (int k = 0; k < part.size(); k++) { out.add(null); }
            }
        }
        return out;
    }

    /**
     * ★ 2026-10-02：是否为 Ollama 本地端点 —— 若是，走**原生 /api/embed**（支持真正批量）。
     * 背景：Ollama 的 OpenAI 兼容层 {@code /v1/embeddings} 对大模型批量调用会长时间无响应
     * （线上 bge-m3 批量 4 条也 30s+ 超时），而原生 {@code /api/embed} 单条 0.9s、批量 4 条 2.35s 均正常。
     */
    private boolean isOllamaEndpoint(String baseUrl) {
        return baseUrl != null && (baseUrl.contains(":11434") || baseUrl.toLowerCase().contains("ollama"));
    }

    /**
     * ★ 2026-10-02：Ollama 原生 {@code POST /api/embed} 批量嵌入。
     * 请求：{@code {"model":"<模型名>","input":["t1","t2"]}}；响应：{@code {"embeddings":[[...],[...]]}}。
     */
    private List<List<Float>> callOllamaNativeEmbed(String baseUrl, List<String> texts) {
        try {
            String root = baseUrl.replace("/v1", "").replace("/v1/", "").replaceAll("/+$", "");
            String url = root + "/api/embed";
            String modelName = (config.getModel() != null && !config.getModel().isEmpty())
                ? config.getModel() : id;

            StringBuilder jsonBody = new StringBuilder();
            jsonBody.append("{\"model\":\"").append(escapeJson(modelName)).append("\",\"input\":[");
            for (int i = 0; i < texts.size(); i++) {
                if (i > 0) jsonBody.append(",");
                jsonBody.append("\"").append(escapeJson(texts.get(i))).append("\"");
            }
            jsonBody.append("]}");

            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setConnectTimeout(config.getTimeoutMs());
            conn.setReadTimeout(config.getTimeoutMs());
            conn.setDoOutput(true);

            conn.getOutputStream().write(jsonBody.toString().getBytes("UTF-8"));
            conn.getOutputStream().flush();

            int responseCode = conn.getResponseCode();
            if (responseCode != 200) {
                String errorBody = readStream(conn.getErrorStream());
                log.error("[OpenAiEmbeddingModel] Ollama /api/embed error: code={}, body={}", responseCode, errorBody);
                return List.of();
            }

            String responseBody = readStream(conn.getInputStream());
            com.alibaba.fastjson2.JSONObject json = com.alibaba.fastjson2.JSON.parseObject(responseBody);
            com.alibaba.fastjson2.JSONArray arr = json.getJSONArray("embeddings");
            List<List<Float>> results = new ArrayList<>();
            if (arr == null) { return results; }
            for (int i = 0; i < arr.size(); i++) {
                com.alibaba.fastjson2.JSONArray vec = arr.getJSONArray(i);
                if (vec == null) { results.add(null); continue; }
                List<Float> embedding = new ArrayList<>(vec.size());
                for (int k = 0; k < vec.size(); k++) { embedding.add(vec.getFloat(k)); }
                results.add(embedding);
            }
            return results;
        } catch (Exception e) {
            log.error("[OpenAiEmbeddingModel] Ollama native /api/embed call failed: {}", e.getMessage());
            return List.of();
        }
    }

    private List<List<Float>> callEmbeddingApi(List<String> texts) {
        try {
            String baseUrl = config.getBaseUrl();
            if (baseUrl == null || baseUrl.isEmpty()) {
                baseUrl = "https://api.openai.com/v1";
            }
            // ★ 2026-10-02：Ollama 端点 → 走原生 /api/embed（绕过 OpenAI 兼容层的批量超时问题）
            if (isOllamaEndpoint(baseUrl)) {
                return callOllamaNativeEmbed(baseUrl, texts);
            }
            String url = baseUrl.endsWith("/") ? baseUrl + "embeddings" : baseUrl + "/embeddings";

            StringBuilder jsonBody = new StringBuilder();
            jsonBody.append("{\"model\":\"").append(id).append("\",\"input\":[");
            for (int i = 0; i < texts.size(); i++) {
                if (i > 0) jsonBody.append(",");
                jsonBody.append("\"").append(escapeJson(texts.get(i))).append("\"");
            }
            jsonBody.append("]}");

            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Authorization", "Bearer " + config.getApiKey());
            conn.setConnectTimeout(config.getTimeoutMs());
            conn.setReadTimeout(config.getTimeoutMs());
            conn.setDoOutput(true);

            byte[] bodyBytes = jsonBody.toString().getBytes("UTF-8");
            conn.getOutputStream().write(bodyBytes);
            conn.getOutputStream().flush();

            int responseCode = conn.getResponseCode();
            if (responseCode != 200) {
                String errorBody = readStream(conn.getErrorStream());
                log.error("Embedding API error: code={}, body={}", responseCode, errorBody);
                return List.of();
            }

            String responseBody = readStream(conn.getInputStream());
            return parseEmbeddingResponse(responseBody);
        } catch (Exception e) {
            log.error("Embedding API call failed: {}", e.getMessage());
            return List.of();
        }
    }

    private List<List<Float>> parseEmbeddingResponse(String responseBody) {
        List<List<Float>> results = new ArrayList<>();
        try {
            com.alibaba.fastjson2.JSONObject json = com.alibaba.fastjson2.JSON.parseObject(responseBody);
            com.alibaba.fastjson2.JSONArray dataArray = json.getJSONArray("data");
            if (dataArray == null) return results;

            for (int i = 0; i < dataArray.size(); i++) {
                com.alibaba.fastjson2.JSONObject item = dataArray.getJSONObject(i);
                com.alibaba.fastjson2.JSONArray embeddingArr = item.getJSONArray("embedding");
                if (embeddingArr == null) continue;

                List<Float> embedding = new ArrayList<>();
                for (int j = 0; j < embeddingArr.size(); j++) {
                    embedding.add(embeddingArr.getFloatValue(j));
                }
                results.add(embedding);
            }
        } catch (Exception e) {
            log.error("Failed to parse embedding response: {}", e.getMessage());
        }
        return results;
    }

    private String readStream(java.io.InputStream is) {
        if (is == null) return "";
        try (java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.InputStreamReader(is, "UTF-8"))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private String escapeJson(String text) {
        if (text == null) return "";
        return text.replace("\\", "\\\\").replace("\"", "\\\"")
                   .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }

    @Override
    public boolean isAvailable() {
        return available;
    }

    @Override
    public EmbeddingModelInfo getInfo() {
        EmbeddingModelInfo info = new EmbeddingModelInfo(id, name, getProvider(), dimensions, maxTokens);
        info.setAvailable(available);
        info.setDescription("OpenAI text embedding model");
        return info;
    }

    private List<Float> generateMockEmbedding(int dim) {
        List<Float> embedding = new ArrayList<>();
        java.util.Random random = new java.util.Random(42);
        for (int i = 0; i < dim; i++) {
            embedding.add((float) random.nextGaussian());
        }
        return embedding;
    }
}
