
package net.ooder.sdk.service.skillcenter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.ooder.sc.client.dto.ApplySkillsRequest;
import net.ooder.sc.client.dto.ProtocolJson;
import net.ooder.sc.client.skillcenter.SkillCenterSession;
import net.ooder.skills.api.SkillCenterClient;
import net.ooder.skills.api.SkillManifest;
import net.ooder.skills.api.SkillPackage;

public class SkillCenterClientImpl implements SkillCenterClient {
    
    private static final Logger log = LoggerFactory.getLogger(SkillCenterClientImpl.class);

    /**
     * ★ 2026-10-11（消费端归一）：读/发现面统一走 **appClient** {@code /api/sc/app/**}
     * （服务端 {@code ScAppController}），不再走 SDK 兼容面 {@code /api/v1/**}。
     * 可用系统属性 {@code skill.center.api-base} 覆盖。
     */
    private static final String API_BASE_DEFAULT = "/api/sc/app";
    private String apiBase = System.getProperty("skill.center.api-base", API_BASE_DEFAULT);

    /** SDK 兼容面：**场景成员加入/退出**无 appClient 等价端点，保留 {@code /api/v1/**}。 */
    private static final String API_V1_SCENES = "/api/v1/scenes";

    /** ★ 2026-10-11（写面归一）：nodeClient 技能写端点（行级 upsert / 软删）。 */
    private static final String API_NODE_SKILLS = "/api/sc/node/skills";
    private static final String API_NODE_SKILLS_APPLY = API_NODE_SKILLS + "/apply";

    /**
     * ★ 2026-10-11（写面归一）：**本节点身份**（nodeClient 写必需）。
     * 缺省取系统属性 {@code ooder.a2a.node-id} / {@code ooder.cluster.node-id}；空则不写远端（仅本地缓存）。
     */
    private String nodeId = System.getProperty("ooder.a2a.node-id",
            System.getProperty("ooder.cluster.node-id", ""));

    /** ★ 2026-10-11（写面归一）：技能持有 agentId（nodeClient 写身份，可空）。 */
    private String ownerAgentId = System.getProperty("ooder.a2a.agent-id", "");

    private String endpoint;
    private String authToken;
    private boolean connected = false;
    private long connectionTimeout = 10000;
    private long requestTimeout = 30000;
    
    private final Map<String, SkillPackage> skillCache = new ConcurrentHashMap<>();
    private final Map<String, SceneInfo> sceneCache = new ConcurrentHashMap<>();
    private final Map<String, CategoryInfo> categoryCache = new ConcurrentHashMap<>();
    
    public SkillCenterClientImpl() {
    }
    
    public SkillCenterClientImpl(String endpoint) {
        this.endpoint = endpoint;
    }
    
    @Override
    public CompletableFuture<List<SkillPackage>> listSkills() {
        return CompletableFuture.supplyAsync(() -> {
            if (!connected || endpoint == null) {
                return new ArrayList<>(skillCache.values());
            }
            
            try {
                String response = httpGet(api("/skills"));
                List<SkillPackage> skills = parseSkillPackages(unwrapList(response));
                
                for (SkillPackage pkg : skills) {
                    skillCache.put(pkg.getSkillId(), pkg);
                }
                
                log.debug("Listed {} skills from SkillCenter", skills.size());
                return skills;
            } catch (IOException e) {
                log.warn("Failed to list skills from SkillCenter: {}, using cache", e.getMessage());
                return new ArrayList<>(skillCache.values());
            }
        });
    }
    
    @Override
    public CompletableFuture<SkillPackage> getSkill(String skillId) {
        return CompletableFuture.supplyAsync(() -> {
            if (!connected || endpoint == null) {
                return skillCache.get(skillId);
            }
            
            try {
                String response = httpGet(api("/skills/" + urlEncode(skillId)));
                SkillPackage pkg = parseSkillPackage(response);
                
                if (pkg != null) {
                    skillCache.put(skillId, pkg);
                }
                
                return pkg;
            } catch (IOException e) {
                log.warn("Failed to get skill {}: {}, using cache", skillId, e.getMessage());
                return skillCache.get(skillId);
            }
        });
    }
    
    @Override
    public CompletableFuture<List<SkillPackage>> searchSkills(String query) {
        return CompletableFuture.supplyAsync(() -> {
            if (!connected || endpoint == null || query == null) {
                return searchInCache(query);
            }
            
            try {
                String jsonBody = "{\"query\":\"" + escapeJson(query) + "\"}";
                String response = httpPost(api("/skills/search"), jsonBody);
                return parseSkillPackages(unwrapList(response));
            } catch (IOException e) {
                log.warn("Failed to search skills: {}, using cache", e.getMessage());
                return searchInCache(query);
            }
        });
    }
    
    @Override
    public CompletableFuture<List<SkillPackage>> getSkillsByScene(String sceneId) {
        return CompletableFuture.supplyAsync(() -> {
            if (!connected || endpoint == null) {
                return filterByScene(sceneId);
            }
            
            try {
                String response = httpGet(api("/skills?sceneId=" + urlEncode(sceneId)));
                return parseSkillPackages(unwrapList(response));
            } catch (IOException e) {
                log.warn("Failed to get skills by scene: {}, using cache", e.getMessage());
                return filterByScene(sceneId);
            }
        });
    }
    
    @Override
    public CompletableFuture<List<SkillPackage>> getSkillsByCategory(String category) {
        return getSkillsByCategory(category, null);
    }
    
    @Override
    public CompletableFuture<List<SkillPackage>> getSkillsByCategory(String category, String subCategory) {
        return CompletableFuture.supplyAsync(() -> {
            if (!connected || endpoint == null) {
                return filterByCategory(category, subCategory);
            }
            
            try {
                // ★ 2026-10-11（消费端归一）：分类折入 appClient /skills 的能力过滤。
                String url = api("/skills?capability=" + urlEncode(category));
                String response = httpGet(url);
                return parseSkillPackages(unwrapList(response));
            } catch (IOException e) {
                log.warn("Failed to get skills by category: {}, using cache", e.getMessage());
                return filterByCategory(category, subCategory);
            }
        });
    }
    
    @Override
    public CompletableFuture<List<SkillPackage>> searchSkillsByTags(List<String> tags) {
        return CompletableFuture.supplyAsync(() -> {
            if (!connected || endpoint == null || tags == null || tags.isEmpty()) {
                return filterByTags(tags);
            }
            
            try {
                StringBuilder tagsJson = new StringBuilder("[");
                for (int i = 0; i < tags.size(); i++) {
                    if (i > 0) tagsJson.append(",");
                    tagsJson.append("\"").append(escapeJson(tags.get(i))).append("\"");
                }
                tagsJson.append("]");
                
                String jsonBody = "{\"tags\":" + tagsJson.toString() + "}";
                String response = httpPost(api("/skills/search"), jsonBody);
                return parseSkillPackages(unwrapList(response));
            } catch (IOException e) {
                log.warn("Failed to search skills by tags: {}, using cache", e.getMessage());
                return filterByTags(tags);
            }
        });
    }
    
    @Override
    public CompletableFuture<List<CategoryInfo>> listCategories() {
        return CompletableFuture.supplyAsync(() -> {
            if (!connected || endpoint == null) {
                return new ArrayList<>(categoryCache.values());
            }
            
            try {
                String response = httpGet(api("/categories"));
                List<CategoryInfo> categories = parseCategoryInfos(unwrapList(response));
                
                for (CategoryInfo category : categories) {
                    categoryCache.put(category.getId(), category);
                }
                
                log.debug("Listed {} categories from SkillCenter", categories.size());
                return categories;
            } catch (IOException e) {
                log.warn("Failed to list categories: {}, using cache", e.getMessage());
                return new ArrayList<>(categoryCache.values());
            }
        });
    }
    
    @Override
    public CompletableFuture<String> getDownloadUrl(String skillId, String version) {
        return CompletableFuture.supplyAsync(() -> {
            if (endpoint == null) {
                return null;
            }
            return endpoint + "/download/" + skillId + "/" + (version != null ? version : "latest");
        });
    }
    
    @Override
    public CompletableFuture<SkillManifest> getManifest(String skillId) {
        return CompletableFuture.supplyAsync(() -> {
            if (!connected || endpoint == null) {
                SkillPackage pkg = skillCache.get(skillId);
                return pkg != null ? pkg.getManifest() : null;
            }
            
            try {
                String response = httpGet(api("/skills/" + urlEncode(skillId) + "/manifest"));
                return parseSkillManifest(response);
            } catch (IOException e) {
                log.warn("Failed to get manifest for {}: {}", skillId, e.getMessage());
                SkillPackage pkg = skillCache.get(skillId);
                return pkg != null ? pkg.getManifest() : null;
            }
        });
    }
    
    @Override
    public CompletableFuture<List<String>> getVersions(String skillId) {
        return CompletableFuture.supplyAsync(() -> {
            if (!connected || endpoint == null) {
                List<String> versions = new ArrayList<>();
                SkillPackage pkg = skillCache.get(skillId);
                if (pkg != null && pkg.getVersion() != null) {
                    versions.add(pkg.getVersion());
                }
                return versions;
            }
            
            try {
                String response = httpGet(api("/skills/" + urlEncode(skillId) + "/versions"));
                return parseVersions(unwrapList(response));
            } catch (IOException e) {
                log.warn("Failed to get versions for {}: {}", skillId, e.getMessage());
                return new ArrayList<>();
            }
        });
    }
    
    @Override
    public CompletableFuture<Void> registerSkill(SkillPackage skillPackage) {
        return CompletableFuture.runAsync(() -> {
            if (skillPackage == null || skillPackage.getSkillId() == null) {
                throw new IllegalArgumentException("Skill package or skillId cannot be null");
            }
            
            skillCache.put(skillPackage.getSkillId(), skillPackage);

            if (connected && endpoint != null && nodeId != null && !nodeId.isEmpty()) {
                try {
                    String json = ProtocolJson.toJson(toApplyDto(skillPackage));
                    httpPost(endpoint + API_NODE_SKILLS_APPLY, json);
                    log.info("Registered skill with SkillCenter(nodeClient): {}", skillPackage.getSkillId());
                } catch (IOException e) {
                    log.warn("Failed to register skill with SkillCenter: {}", e.getMessage());
                }
            } else {
                log.info("Registered skill locally(offline/no-nodeId): {}", skillPackage.getSkillId());
            }
        });
    }
    
    @Override
    public CompletableFuture<Void> unregisterSkill(String skillId) {
        return CompletableFuture.runAsync(() -> {
            skillCache.remove(skillId);
            
            if (connected && endpoint != null) {
                try {
                    httpDelete(endpoint + API_NODE_SKILLS + "/" + urlEncode(skillId));
                    log.info("Unregistered skill from SkillCenter(nodeClient): {}", skillId);
                } catch (IOException e) {
                    log.warn("Failed to unregister skill from SkillCenter: {}", e.getMessage());
                }
            } else {
                log.info("Unregistered skill locally: {}", skillId);
            }
        });
    }
    
    @Override
    public CompletableFuture<Void> updateSkillMetadata(String skillId, Map<String, Object> metadata) {
        return CompletableFuture.runAsync(() -> {
            SkillPackage pkg = skillCache.get(skillId);
            if (pkg != null) {
                if (pkg.getMetadata() == null) {
                    pkg.setMetadata(new ConcurrentHashMap<>());
                }
                pkg.getMetadata().putAll(metadata);
                
                if (connected && endpoint != null && nodeId != null && !nodeId.isEmpty()) {
                    try {
                        String json = ProtocolJson.toJson(toMetadataDto(skillId, metadata));
                        httpPost(endpoint + API_NODE_SKILLS_APPLY, json);
                        log.info("Updated metadata for skill SkillCenter(nodeClient): {}", skillId);
                    } catch (IOException e) {
                        log.warn("Failed to update metadata with SkillCenter: {}", e.getMessage());
                    }
                }
            }
        });
    }
    
    @Override
    public CompletableFuture<List<SceneInfo>> listScenes() {
        return CompletableFuture.supplyAsync(() -> {
            if (!connected || endpoint == null) {
                return new ArrayList<>(sceneCache.values());
            }
            
            try {
                String response = httpGet(api("/scene"));
                List<SceneInfo> scenes = parseSceneInfos(unwrapList(response));
                
                for (SceneInfo scene : scenes) {
                    sceneCache.put(scene.getSceneId(), scene);
                }
                
                return scenes;
            } catch (IOException e) {
                log.warn("Failed to list scenes: {}, using cache", e.getMessage());
                return new ArrayList<>(sceneCache.values());
            }
        });
    }
    
    @Override
    public CompletableFuture<SceneInfo> getScene(String sceneId) {
        return CompletableFuture.supplyAsync(() -> {
            if (!connected || endpoint == null) {
                return sceneCache.get(sceneId);
            }
            
            try {
                String response = httpGet(api("/scene?sceneId=" + urlEncode(sceneId)));
                List<SceneInfo> found = parseSceneInfos(unwrapList(response));
                SceneInfo scene = found.isEmpty() ? null : found.get(0);
                
                if (scene != null) {
                    sceneCache.put(sceneId, scene);
                }
                
                return scene;
            } catch (IOException e) {
                log.warn("Failed to get scene {}: {}, using cache", sceneId, e.getMessage());
                return sceneCache.get(sceneId);
            }
        });
    }
    
    @Override
    public CompletableFuture<SceneJoinResult> joinScene(String sceneId, String agentId) {
        return CompletableFuture.supplyAsync(() -> {
            SceneJoinResult result = new SceneJoinResult();
            
            if (!connected || endpoint == null) {
                SceneInfo scene = sceneCache.get(sceneId);
                if (scene == null) {
                    result.setSuccess(false);
                    result.setError("Scene not found: " + sceneId);
                    return result;
                }
                
                if (scene.getMemberCount() >= scene.getMaxMembers()) {
                    result.setSuccess(false);
                    result.setError("Scene is full");
                    return result;
                }
                
                result.setSuccess(true);
                result.setSceneGroupId(sceneId + "-" + UUID.randomUUID().toString().substring(0, 8));
                return result;
            }
            
            try {
                String jsonBody = "{\"agentId\":\"" + escapeJson(agentId) + "\"}";
                String response = httpPost(endpoint + API_V1_SCENES + "/" + sceneId + "/join", jsonBody);
                
                Map<String, Object> data = parseJson(response);
                result.setSuccess(getBoolean(data, "success", false));
                result.setSceneGroupId(getString(data, "sceneGroupId"));
                result.setError(getString(data, "error"));
                
                return result;
            } catch (IOException e) {
                log.warn("Failed to join scene: {}", e.getMessage());
                result.setSuccess(false);
                result.setError("Connection error: " + e.getMessage());
                return result;
            }
        });
    }
    
    @Override
    public CompletableFuture<Void> leaveScene(String sceneId, String agentId) {
        return CompletableFuture.runAsync(() -> {
            if (connected && endpoint != null) {
                try {
                    httpPost(endpoint + API_V1_SCENES + "/" + sceneId + "/leave", "{\"agentId\":\"" + escapeJson(agentId) + "\"}");
                } catch (IOException e) {
                    log.warn("Failed to leave scene: {}", e.getMessage());
                }
            }
            log.info("Agent {} left scene {}", agentId, sceneId);
        });
    }
    
    @Override
    public String getEndpoint() {
        return endpoint;
    }
    
    @Override
    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
        log.info("SkillCenter endpoint set to: {}", endpoint);
    }
    
    @Override
    public boolean isConnected() {
        return connected && endpoint != null;
    }
    
    @Override
    public CompletableFuture<Void> connect() {
        return CompletableFuture.runAsync(() -> {
            if (endpoint == null || endpoint.isEmpty()) {
                throw new IllegalStateException("Endpoint not configured");
            }
            
            try {
                String healthUrl = endpoint + "/health";
                URL url = new URL(healthUrl);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout((int) connectionTimeout);
                conn.setReadTimeout((int) connectionTimeout);
                
                int responseCode = conn.getResponseCode();
                conn.disconnect();
                
                if (responseCode == 200) {
                    connected = true;
                    log.info("Connected to SkillCenter: {}", endpoint);
                } else {
                    log.warn("SkillCenter returned status: {}, operating in offline mode", responseCode);
                    connected = false;
                }
            } catch (IOException e) {
                log.warn("Failed to connect to SkillCenter: {}, operating in offline mode", e.getMessage());
                connected = false;
            }
        });
    }
    
    @Override
    public CompletableFuture<Void> disconnect() {
        return CompletableFuture.runAsync(() -> {
            connected = false;
            log.info("Disconnected from SkillCenter");
        });
    }
    
    public void setAuthToken(String authToken) {
        this.authToken = authToken;
    }

    /** ★ 2026-10-11（写面归一）：设置本节点 ID（nodeClient 写身份）。 */
    public void setNodeId(String nodeId) {
        this.nodeId = nodeId;
    }

    public String getNodeId() {
        return nodeId;
    }

    /** ★ 2026-10-11（写面归一）：设置技能持有 agentId。 */
    public void setOwnerAgentId(String ownerAgentId) {
        this.ownerAgentId = ownerAgentId;
    }

    public String getOwnerAgentId() {
        return ownerAgentId;
    }

    /** SkillPackage → nodeClient 行级 upsert DTO（{@code version}=提供者位=本节点名；{@code skillVersion}=技能自身版本）。 */
    private ApplySkillsRequest toApplyDto(SkillPackage pkg) {
        ApplySkillsRequest req = new ApplySkillsRequest();
        req.setSkillId(pkg.getSkillId());
        req.setName(pkg.getName());
        req.setDescription(pkg.getDescription());
        req.setSkillVersion(pkg.getVersion());
        req.setVersion(nodeId);
        req.setNodeId(nodeId);
        req.setOwnerAgentId(ownerAgentId);
        req.setKind(pkg.getCategory());
        req.setSchema(pkg.getMetadata());
        return req;
    }

    /** 元数据更新 → nodeClient 行级 upsert DTO（{@code schema}=元数据）。 */
    private ApplySkillsRequest toMetadataDto(String skillId, Map<String, Object> metadata) {
        ApplySkillsRequest req = new ApplySkillsRequest();
        SkillPackage pkg = skillCache.get(skillId);
        req.setSkillId(skillId);
        req.setVersion(nodeId);
        req.setNodeId(nodeId);
        req.setOwnerAgentId(ownerAgentId);
        if (pkg != null) {
            req.setName(pkg.getName());
            req.setSkillVersion(pkg.getVersion());
        }
        req.setSchema(metadata);
        return req;
    }
    
    public void addSkillToCache(SkillPackage skillPackage) {
        if (skillPackage != null && skillPackage.getSkillId() != null) {
            skillCache.put(skillPackage.getSkillId(), skillPackage);
        }
    }
    
    public void addSceneToCache(SceneInfo sceneInfo) {
        if (sceneInfo != null && sceneInfo.getSceneId() != null) {
            sceneCache.put(sceneInfo.getSceneId(), sceneInfo);
        }
    }
    
    public void addCategoryToCache(CategoryInfo categoryInfo) {
        if (categoryInfo != null && categoryInfo.getId() != null) {
            categoryCache.put(categoryInfo.getId(), categoryInfo);
        }
    }
    
    public void clearCache() {
        skillCache.clear();
        sceneCache.clear();
        categoryCache.clear();
    }
    
    public void setConnectionTimeout(long timeout) {
        this.connectionTimeout = timeout;
    }
    
    public void setRequestTimeout(long timeout) {
        this.requestTimeout = timeout;
    }

    /** ★ 2026-10-11（消费端归一）：拼接 appClient 全 URL。 */
    private String api(String suffix) {
        return endpoint + apiBase + suffix;
    }

    private static String urlEncode(String s) {
        try {
            return java.net.URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (Exception e) {
            return s == null ? "" : s;
        }
    }

    /**
     * ★ 2026-10-11（消费端归一）：appClient 列表端点返回**信封**（{@code {skills:[...],count:n}} 等），
     * 本类解析器期望**裸数组** —— 此处抽取首个列表字段的数组。
     */
    private static String unwrapList(String json) {
        if (json == null) {
            return null;
        }
        String t = json.trim();
        if (t.isEmpty() || t.charAt(0) != '{') {
            return t;
        }
        int keyIdx = -1;
        for (String key : new String[]{"\"skills\"", "\"categories\"", "\"versions\"", "\"scenes\"", "\"nodes\""}) {
            keyIdx = t.indexOf(key);
            if (keyIdx >= 0) {
                break;
            }
        }
        if (keyIdx < 0) {
            return t;
        }
        int b = t.indexOf('[', keyIdx);
        if (b < 0) {
            return t;
        }
        int depth = 0;
        boolean inString = false;
        for (int i = b; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '"' && (i == 0 || t.charAt(i - 1) != '\\')) {
                inString = !inString;
            }
            if (!inString) {
                if (c == '[') {
                    depth++;
                } else if (c == ']') {
                    depth--;
                    if (depth == 0) {
                        return t.substring(b, i + 1);
                    }
                }
            }
        }
        return t;
    }

    private String httpGet(String urlStr) throws IOException {
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        
        try {
            conn.setRequestMethod("GET");
            setAuthHeader(conn, urlStr);
            conn.setRequestProperty("Accept", "application/json");
            conn.setConnectTimeout((int) requestTimeout);
            conn.setReadTimeout((int) requestTimeout);
            
            int responseCode = conn.getResponseCode();
            if (responseCode != 200) {
                throw new IOException("HTTP error: " + responseCode);
            }
            
            return readResponse(conn.getInputStream());
        } finally {
            conn.disconnect();
        }
    }
    
    private String httpPost(String urlStr, String body) throws IOException {
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        
        try {
            conn.setRequestMethod("POST");
            setAuthHeader(conn, urlStr);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Accept", "application/json");
            conn.setConnectTimeout((int) requestTimeout);
            conn.setReadTimeout((int) requestTimeout);
            conn.setDoOutput(true);
            
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
            
            int responseCode = conn.getResponseCode();
            if (responseCode != 200 && responseCode != 201) {
                throw new IOException("HTTP error: " + responseCode);
            }
            
            return readResponse(conn.getInputStream());
        } finally {
            conn.disconnect();
        }
    }
    
    private String httpDelete(String urlStr) throws IOException {
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        
        try {
            conn.setRequestMethod("DELETE");
            setAuthHeader(conn, urlStr);
            conn.setConnectTimeout((int) requestTimeout);
            conn.setReadTimeout((int) requestTimeout);
            
            int responseCode = conn.getResponseCode();
            if (responseCode != 200 && responseCode != 204) {
                throw new IOException("HTTP error: " + responseCode);
            }
            
            return "";
        } finally {
            conn.disconnect();
        }
    }
    
    /**
     * ★ 2026-10-11（写面归一）：按路径选令牌 —— {@code /api/sc/node/**}（写）用**登录会话令牌**
     * （{@link SkillCenterSession}，由 {@code SkillCenterNodeReporter} 登录成功时写入），其余读路径用静态 token。
     * 版本协商头 {@code X-SC-Protocol:1} 恒带。
     */
    private void setAuthHeader(HttpURLConnection conn, String urlStr) {
        conn.setRequestProperty("X-SC-Protocol", "1");
        String t;
        if (urlStr != null && urlStr.contains("/api/sc/node")) {
            t = SkillCenterSession.token();
            if (t == null || t.isEmpty()) {
                t = staticToken();
            }
        } else {
            t = staticToken();
        }
        if (t != null && !t.isEmpty()) {
            conn.setRequestProperty("Authorization", "Bearer " + t);
        }
    }

    /** 静态 token：显式 {@code setAuthToken} 优先 → 配置/环境回退 → 空（不带头）。 */
    private String staticToken() {
        if (authToken != null && !authToken.isEmpty()) {
            return authToken;
        }
        String sys = System.getProperty("skill.center.token");
        if (sys != null && !sys.isEmpty()) {
            return sys;
        }
        return System.getenv().getOrDefault("SKILL_CENTER_TOKEN", "");
    }
    
    private String readResponse(InputStream is) throws IOException {
        StringBuilder response = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                response.append(line);
            }
        }
        return response.toString();
    }
    
    private List<SkillPackage> searchInCache(String query) {
        List<SkillPackage> results = new ArrayList<>();
        if (query == null) return results;
        
        String lowerQuery = query.toLowerCase();
        for (SkillPackage pkg : skillCache.values()) {
            if (pkg.getName() != null && pkg.getName().toLowerCase().contains(lowerQuery)) {
                results.add(pkg);
            } else if (pkg.getDescription() != null && pkg.getDescription().toLowerCase().contains(lowerQuery)) {
                results.add(pkg);
            }
        }
        return results;
    }
    
    private List<SkillPackage> filterByScene(String sceneId) {
        List<SkillPackage> results = new ArrayList<>();
        for (SkillPackage pkg : skillCache.values()) {
            if (sceneId.equals(pkg.getSceneId())) {
                results.add(pkg);
            }
        }
        return results;
    }
    
    private List<SkillPackage> filterByCategory(String category, String subCategory) {
        List<SkillPackage> results = new ArrayList<>();
        for (SkillPackage pkg : skillCache.values()) {
            if (category != null && !category.equals(pkg.getCategory())) {
                continue;
            }
            if (subCategory != null && !subCategory.equals(pkg.getSubCategory())) {
                continue;
            }
            results.add(pkg);
        }
        return results;
    }
    
    private List<SkillPackage> filterByTags(List<String> tags) {
        List<SkillPackage> results = new ArrayList<>();
        if (tags == null || tags.isEmpty()) {
            return results;
        }
        for (SkillPackage pkg : skillCache.values()) {
            if (pkg.getTags() == null) {
                continue;
            }
            boolean hasAllTags = true;
            for (String tag : tags) {
                if (!pkg.getTags().contains(tag)) {
                    hasAllTags = false;
                    break;
                }
            }
            if (hasAllTags) {
                results.add(pkg);
            }
        }
        return results;
    }
    
    private List<SkillPackage> parseSkillPackages(String json) {
        List<SkillPackage> packages = new ArrayList<>();
        if (json == null || json.isEmpty()) return packages;
        
        json = json.trim();
        if (!json.startsWith("[")) {
            SkillPackage pkg = parseSkillPackage(json);
            if (pkg != null) packages.add(pkg);
            return packages;
        }
        
        json = json.substring(1, json.length() - 1).trim();
        int depth = 0;
        int start = -1;
        
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '{') {
                if (depth == 0) start = i;
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0 && start >= 0) {
                    SkillPackage pkg = parseSkillPackage(json.substring(start, i + 1));
                    if (pkg != null) packages.add(pkg);
                    start = -1;
                }
            }
        }
        
        return packages;
    }
    
    private SkillPackage parseSkillPackage(String json) {
        if (json == null || json.isEmpty() || !json.trim().startsWith("{")) return null;
        
        Map<String, Object> data = parseJson(json);
        if (data.isEmpty()) return null;
        
        SkillPackage pkg = new SkillPackage();
        pkg.setSkillId(getString(data, "skillId"));
        pkg.setName(getString(data, "name"));
        pkg.setDescription(getString(data, "description"));
        pkg.setVersion(getString(data, "version"));
        pkg.setSceneId(getString(data, "sceneId"));
        pkg.setDownloadUrl(getString(data, "downloadUrl"));
        pkg.setChecksum(getString(data, "checksum"));
        pkg.setSource("skillcenter:" + endpoint);
        
        Object tagsObj = data.get("tags");
        if (tagsObj instanceof String) {
            String tagsStr = (String) tagsObj;
            List<String> tagsList = new ArrayList<>();
            if (tagsStr.startsWith("[") && tagsStr.endsWith("]")) {
                tagsStr = tagsStr.substring(1, tagsStr.length() - 1);
                for (String tag : tagsStr.split(",")) {
                    tag = tag.trim();
                    if (tag.startsWith("\"") && tag.endsWith("\"")) {
                        tag = tag.substring(1, tag.length() - 1);
                    }
                    if (!tag.isEmpty()) {
                        tagsList.add(tag);
                    }
                }
            }
            pkg.setTags(tagsList);
        }
        
        SkillManifest manifest = new SkillManifest();
        manifest.setSkillId(pkg.getSkillId());
        manifest.setName(pkg.getName());
        manifest.setDescription(pkg.getDescription());
        manifest.setVersion(pkg.getVersion());
        manifest.setSceneId(pkg.getSceneId());
        manifest.setTags(pkg.getTags());
        pkg.setManifest(manifest);
        
        return pkg;
    }
    
    private SkillManifest parseSkillManifest(String json) {
        if (json == null || json.isEmpty()) return null;
        
        Map<String, Object> data = parseJson(json);
        if (data.isEmpty()) return null;
        
        SkillManifest manifest = new SkillManifest();
        manifest.setSkillId(getString(data, "skillId"));
        manifest.setName(getString(data, "name"));
        manifest.setDescription(getString(data, "description"));
        manifest.setVersion(getString(data, "version"));
        manifest.setSceneId(getString(data, "sceneId"));
        manifest.setMainClass(getString(data, "mainClass"));
        manifest.setAuthor(getString(data, "author"));
        
        return manifest;
    }
    
    private List<SceneInfo> parseSceneInfos(String json) {
        List<SceneInfo> scenes = new ArrayList<>();
        if (json == null || json.isEmpty()) return scenes;
        
        json = json.trim();
        if (!json.startsWith("[")) {
            SceneInfo scene = parseSceneInfo(json);
            if (scene != null) scenes.add(scene);
            return scenes;
        }
        
        json = json.substring(1, json.length() - 1).trim();
        int depth = 0;
        int start = -1;
        
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '{') {
                if (depth == 0) start = i;
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0 && start >= 0) {
                    SceneInfo scene = parseSceneInfo(json.substring(start, i + 1));
                    if (scene != null) scenes.add(scene);
                    start = -1;
                }
            }
        }
        
        return scenes;
    }
    
    private SceneInfo parseSceneInfo(String json) {
        if (json == null || json.isEmpty() || !json.trim().startsWith("{")) return null;
        
        Map<String, Object> data = parseJson(json);
        if (data.isEmpty()) return null;
        
        SceneInfo scene = new SceneInfo();
        scene.setSceneId(getString(data, "sceneId"));
        scene.setSceneName(getString(data, "name"));
        scene.setDescription(getString(data, "description"));
        scene.setMaxMembers(getInt(data, "maxMembers", 10));
        scene.setMemberCount(getInt(data, "memberCount", 0));
        
        return scene;
    }
    
    private List<CategoryInfo> parseCategoryInfos(String json) {
        List<CategoryInfo> categories = new ArrayList<>();
        if (json == null || json.isEmpty()) return categories;
        
        json = json.trim();
        if (!json.startsWith("[")) {
            CategoryInfo category = parseCategoryInfo(json);
            if (category != null) categories.add(category);
            return categories;
        }
        
        json = json.substring(1, json.length() - 1).trim();
        int depth = 0;
        int start = -1;
        
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '{') {
                if (depth == 0) start = i;
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0 && start >= 0) {
                    CategoryInfo category = parseCategoryInfo(json.substring(start, i + 1));
                    if (category != null) categories.add(category);
                    start = -1;
                }
            }
        }
        
        return categories;
    }
    
    private CategoryInfo parseCategoryInfo(String json) {
        if (json == null || json.isEmpty() || !json.trim().startsWith("{")) return null;
        
        Map<String, Object> data = parseJson(json);
        if (data.isEmpty()) return null;
        
        CategoryInfo category = new CategoryInfo();
        category.setId(getString(data, "id"));
        category.setName(getString(data, "name"));
        category.setNameEn(getString(data, "nameEn"));
        category.setDescription(getString(data, "description"));
        category.setIcon(getString(data, "icon"));
        category.setOrder(getInt(data, "order", 0));
        category.setSkillCount(getInt(data, "skillCount", 0));
        
        return category;
    }
    
    private List<String> parseVersions(String json) {
        List<String> versions = new ArrayList<>();
        if (json == null || json.isEmpty()) return versions;
        
        json = json.trim();
        if (json.startsWith("[")) {
            json = json.substring(1, json.length() - 1);
            
            StringBuilder current = new StringBuilder();
            boolean inString = false;
            
            for (int i = 0; i < json.length(); i++) {
                char c = json.charAt(i);
                if (c == '"') {
                    inString = !inString;
                } else if (c == ',' && !inString) {
                    String v = current.toString().trim();
                    if (!v.isEmpty()) versions.add(v);
                    current = new StringBuilder();
                } else {
                    current.append(c);
                }
            }
            
            String v = current.toString().trim();
            if (!v.isEmpty()) versions.add(v);
        }
        
        return versions;
    }
    
    private Map<String, Object> parseJson(String json) {
        Map<String, Object> result = new HashMap<>();
        if (json == null || json.isEmpty()) return result;
        
        json = json.trim();
        if (!json.startsWith("{") || !json.endsWith("}")) return result;
        
        json = json.substring(1, json.length() - 1).trim();
        
        StringBuilder key = new StringBuilder();
        StringBuilder value = new StringBuilder();
        boolean inKey = true;
        boolean inString = false;
        boolean inValue = false;
        int depth = 0;
        
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            
            if (c == '"' && (i == 0 || json.charAt(i - 1) != '\\')) {
                inString = !inString;
                if (inValue) value.append(c);
                continue;
            }
            
            if (!inString) {
                if (c == '{' || c == '[') depth++;
                if (c == '}' || c == ']') depth--;
                
                if (c == ':' && inKey && depth == 0) {
                    inKey = false;
                    inValue = true;
                    continue;
                }
                if (c == ',' && !inKey && depth == 0) {
                    String k = key.toString().trim();
                    String v = value.toString().trim();
                    if (!k.isEmpty()) result.put(k, parseValue(v));
                    key = new StringBuilder();
                    value = new StringBuilder();
                    inKey = true;
                    inValue = false;
                    continue;
                }
            }
            
            if (inKey) key.append(c);
            else if (inValue) value.append(c);
        }
        
        String k = key.toString().trim();
        String v = value.toString().trim();
        if (!k.isEmpty()) result.put(k, parseValue(v));
        
        return result;
    }
    
    private Object parseValue(String v) {
        if (v == null || v.isEmpty()) return null;
        v = v.trim();
        if ("null".equals(v)) return null;
        if ("true".equals(v)) return true;
        if ("false".equals(v)) return false;
        if (v.startsWith("\"") && v.endsWith("\"")) return v.substring(1, v.length() - 1);
        try {
            if (v.contains(".")) return Double.parseDouble(v);
            return Long.parseLong(v);
        } catch (NumberFormatException e) {
            return v;
        }
    }
    
    private String getString(Map<String, Object> data, String key) {
        Object value = data.get(key);
        return value != null ? value.toString() : null;
    }
    
    private int getInt(Map<String, Object> data, String key, int defaultValue) {
        Object value = data.get(key);
        if (value instanceof Number) return ((Number) value).intValue();
        return defaultValue;
    }
    
    private boolean getBoolean(Map<String, Object> data, String key, boolean defaultValue) {
        Object value = data.get(key);
        if (value instanceof Boolean) return (Boolean) value;
        return defaultValue;
    }
    
    private String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }
}
