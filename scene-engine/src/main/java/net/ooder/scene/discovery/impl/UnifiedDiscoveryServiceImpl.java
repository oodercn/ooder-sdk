package net.ooder.scene.discovery.impl;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import net.ooder.scene.discovery.GiteeDiscoveryConfig;
import net.ooder.scene.discovery.GithubDiscoveryConfig;
import net.ooder.scene.discovery.UnifiedDiscoveryService;
import net.ooder.sdk.discovery.git.GiteeDiscoverer;
import net.ooder.sdk.discovery.git.GitHubDiscoverer;
import net.ooder.skills.api.SkillPackage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * 统一发现服务实现
 *
 * <p>支持Gitee和GitHub的技能发现</p>
 *
 * <h3>架构策略（消除冗余后）：</h3>
 * <ul>
 *   <li>SDK GiteeDiscoverer/GitHubDiscoverer有完整的HTTP调用实现（executeRequest + HttpURLConnection）</li>
 *   <li>SDK可用时，直接委托给SDK（唯一路径），不重复实现HTTP调用</li>
 *   <li>SDK不可用时，保留最小化的本地HttpURLConnection降级（仅skill-index.yaml解析）</li>
 * </ul>
 *
 * @author ooder
 * @since 2.3.1
 */
public class UnifiedDiscoveryServiceImpl implements UnifiedDiscoveryService {

    private static final Logger logger = LoggerFactory.getLogger(UnifiedDiscoveryServiceImpl.class);

    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());

    private GiteeDiscoveryConfig giteeConfig;
    private GithubDiscoveryConfig githubConfig;

    // ===== SDK GitRepositoryDiscoverer =====

    /** SDK GiteeDiscoverer — Gitee技能发现（有完整HTTP实现，唯一路径） */
    private GiteeDiscoverer sdkGiteeDiscoverer;

    /** SDK GitHubDiscoverer — GitHub技能发现（有完整HTTP实现，唯一路径） */
    private GitHubDiscoverer sdkGitHubDiscoverer;

    public UnifiedDiscoveryServiceImpl() {
        this.giteeConfig = new GiteeDiscoveryConfig();
        this.githubConfig = new GithubDiscoveryConfig();
    }

    public void setSdkGiteeDiscoverer(GiteeDiscoverer sdkGiteeDiscoverer) {
        this.sdkGiteeDiscoverer = sdkGiteeDiscoverer;
        if (sdkGiteeDiscoverer != null) {
            logger.info("[Discovery] SDK GiteeDiscoverer injected");
        }
    }

    public void setSdkGitHubDiscoverer(GitHubDiscoverer sdkGitHubDiscoverer) {
        this.sdkGitHubDiscoverer = sdkGitHubDiscoverer;
        if (sdkGitHubDiscoverer != null) {
            logger.info("[Discovery] SDK GitHubDiscoverer injected");
        }
    }

    public void configureGitee(GiteeDiscoveryConfig config) {
        if (config == null) return;
        this.giteeConfig = config;
        logger.info("[Discovery] Gitee configured: token={}", config.getToken() != null ? "***" : "null");
    }

    public void configureGithub(GithubDiscoveryConfig config) {
        if (config == null) return;
        this.githubConfig = config;
        logger.info("[Discovery] GitHub configured: token={}", config.getToken() != null ? "***" : "null");
    }

    @Override
    public CompletableFuture<List<SkillPackage>> discoverSkills(String repositoryUrl) {
        return discoverSkills(repositoryUrl, null);
    }

    @Override
    public CompletableFuture<List<SkillPackage>> discoverSkills(String repositoryUrl, String skillsPath) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                if (repositoryUrl == null || repositoryUrl.isEmpty()) return new ArrayList<>();

                String normalizedUrl = repositoryUrl.toLowerCase().trim();
                if (normalizedUrl.contains("gitee.com")) {
                    return discoverFromGitee(repositoryUrl, skillsPath);
                } else if (normalizedUrl.contains("github.com")) {
                    return discoverFromGithub(repositoryUrl, skillsPath);
                } else {
                    logger.warn("[Discovery] Unsupported platform: {}", repositoryUrl);
                    return new ArrayList<>();
                }
            } catch (Exception e) {
                logger.error("[Discovery] Failed: " + repositoryUrl, e);
                return new ArrayList<>();
            }
        });
    }

    @Override
    public CompletableFuture<SkillPackage> discoverSkill(String repositoryUrl, String skillName) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                List<SkillPackage> skills = discoverSkills(repositoryUrl).get();
                return skills.stream()
                    .filter(skill -> skillName.equals(skill.getName()))
                    .findFirst()
                    .orElse(null);
            } catch (Exception e) {
                logger.error("[Discovery] Failed to discover skill: " + skillName, e);
                return null;
            }
        });
    }

    @Override
    public CompletableFuture<String> getSkillManifest(String repositoryUrl, String skillName) {
        return CompletableFuture.completedFuture("");
    }

    @Override
    public CompletableFuture<List<ReleaseInfo>> getReleases(String repositoryUrl) {
        return CompletableFuture.completedFuture(new ArrayList<>());
    }

    @Override
    public CompletableFuture<ReleaseInfo> getLatestRelease(String repositoryUrl) {
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<Boolean> refreshCache(String repositoryUrl) {
        return CompletableFuture.completedFuture(true);
    }

    @Override
    public void clearAllCache() {}

    @Override
    public CacheStatus getCacheStatus(String repositoryUrl) {
        CacheStatus status = new CacheStatus();
        status.setCached(false);
        return status;
    }

    @Override
    public void setCacheConfig(CacheConfig config) {}

    // ===== 发现入口 =====

    private List<SkillPackage> discoverFromGitee(String repositoryUrl, String skillsPath) {
        String owner = extractOwner(repositoryUrl);
        String basePath = skillsPath != null ? normalizePath(skillsPath) : null;

        // SDK GiteeDiscoverer有完整HTTP实现，直接委托
        if (sdkGiteeDiscoverer != null) {
            try {
                List<SkillPackage> sdkResult;
                if (basePath != null && !basePath.isEmpty()) {
                    sdkResult = sdkGiteeDiscoverer.discoverSkills(owner, basePath).get();
                } else {
                    sdkResult = sdkGiteeDiscoverer.discoverSkills(owner).get();
                }
                if (sdkResult != null && !sdkResult.isEmpty()) {
                    logger.info("[Discovery] SDK GiteeDiscoverer found {} skills from {}/{}",
                        sdkResult.size(), owner, skillsPath);
                    return sdkResult;
                }
            } catch (Exception e) {
                logger.warn("[Discovery] SDK GiteeDiscoverer error: {}", e.getMessage());
            }
        }

        // SDK不可用时，最小化本地降级
        logger.info("[Discovery] SDK GiteeDiscoverer unavailable, using local fallback for {}/{}", owner, skillsPath);
        return discoverFromGiteeLocal(owner, extractRepo(repositoryUrl), skillsPath);
    }

    private List<SkillPackage> discoverFromGithub(String repositoryUrl, String skillsPath) {
        String owner = extractOwner(repositoryUrl);
        String basePath = skillsPath != null ? normalizePath(skillsPath) : null;

        // SDK GitHubDiscoverer有完整HTTP实现，直接委托
        if (sdkGitHubDiscoverer != null) {
            try {
                List<SkillPackage> sdkResult;
                if (basePath != null && !basePath.isEmpty()) {
                    sdkResult = sdkGitHubDiscoverer.discoverSkills(owner, basePath).get();
                } else {
                    sdkResult = sdkGitHubDiscoverer.discoverSkills(owner).get();
                }
                if (sdkResult != null && !sdkResult.isEmpty()) {
                    logger.info("[Discovery] SDK GitHubDiscoverer found {} skills from {}/{}",
                        sdkResult.size(), owner, skillsPath);
                    return sdkResult;
                }
            } catch (Exception e) {
                logger.warn("[Discovery] SDK GitHubDiscoverer error: {}", e.getMessage());
            }
        }

        // SDK不可用时，最小化本地降级
        logger.info("[Discovery] SDK GitHubDiscoverer unavailable, using local fallback for {}/{}", owner, skillsPath);
        return discoverFromGithubLocal(owner, extractRepo(repositoryUrl), skillsPath);
    }

    // ===== 最小化本地降级（SDK不可用时） =====

    private List<SkillPackage> discoverFromGiteeLocal(String owner, String repo, String skillsPath) {
        try {
            String token = giteeConfig.getToken();
            String branch = giteeConfig.getBranch() != null ? giteeConfig.getBranch() : "master";
            String basePath = skillsPath != null ? normalizePath(skillsPath) : "";

            String yamlContent = null;
            String indexFileName = giteeConfig.getIndexFileName() != null ? giteeConfig.getIndexFileName() : "skill-index.yaml";
            yamlContent = fetchAndDecodeGiteeFile(owner, repo, branch, buildIndexPath(basePath, indexFileName), token);
            if (yamlContent == null) {
                for (String fallback : Arrays.asList("index.yaml", "skill-index.yaml")) {
                    yamlContent = fetchAndDecodeGiteeFile(owner, repo, branch, buildIndexPath(basePath, fallback), token);
                    if (yamlContent != null) break;
                }
            }

            if (yamlContent == null) return new ArrayList<>();
            return parseSkillIndexSimple(yamlContent);
        } catch (Exception e) {
            logger.error("[Discovery] Local Gitee fallback failed: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    private List<SkillPackage> discoverFromGithubLocal(String owner, String repo, String skillsPath) {
        try {
            String token = githubConfig.getToken();
            String basePath = skillsPath != null ? normalizePath(skillsPath) : "";

            String apiUrl = String.format("https://api.github.com/repos/%s/%s/contents/%s?ref=main",
                owner, repo, buildIndexPath(basePath, "skill-index.yaml"));
            Map<String, String> headers = new HashMap<>();
            if (token != null && !token.isEmpty()) headers.put("Authorization", "token " + token);
            headers.put("Accept", "application/vnd.github.v3.raw");

            String content = fetchUrlContent(apiUrl, headers);
            if (content == null) return new ArrayList<>();
            return parseSkillIndexSimple(content);
        } catch (Exception e) {
            logger.error("[Discovery] Local GitHub fallback failed: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    private String fetchAndDecodeGiteeFile(String owner, String repo, String branch, String filePath, String token) {
        try {
            String url = String.format("https://gitee.com/api/v5/repos/%s/%s/contents/%s?ref=%s",
                owner, repo, filePath, branch);
            if (token != null && !token.isEmpty()) url += "&access_token=" + token;

            String jsonResponse = fetchUrlContent(url, Collections.emptyMap());
            if (jsonResponse == null || jsonResponse.trim().startsWith("[")) return null;

            JSONObject responseMap = JSONObject.parseObject(jsonResponse);
            if (responseMap == null) return null;

            String encoding = responseMap.getString("encoding");
            String content = responseMap.getString("content");
            if (content == null || content.isEmpty()) return null;

            if ("base64".equals(encoding)) {
                content = content.replace("\n", "").replace("\r", "");
                return new String(Base64.getDecoder().decode(content), StandardCharsets.UTF_8);
            }
            return content;
        } catch (Exception e) {
            logger.debug("[Discovery] Gitee file fetch failed: {}", e.getMessage());
            return null;
        }
    }

    private List<SkillPackage> parseSkillIndexSimple(String content) {
        List<SkillPackage> skills = new ArrayList<>();
        if (content == null || content.trim().isEmpty()) return skills;

        try {
            Map<String, Object> indexDataMap = yamlMapper.readValue(content,
                    new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
            JSONObject indexData = new JSONObject(indexDataMap);

            JSONArray skillsArray = indexData.getJSONArray("skills");
            if (skillsArray != null) {
                for (int i = 0; i < skillsArray.size(); i++) {
                    SkillPackage skill = createSkillPackage(skillsArray.getJSONObject(i));
                    if (skill != null) skills.add(skill);
                }
            }
        } catch (Exception e) {
            logger.error("[Discovery] Failed to parse skill-index: {}", e.getMessage());
        }
        return skills;
    }

    // ===== 工具方法 =====

    private String buildIndexPath(String basePath, String indexFileName) {
        String fileName = indexFileName != null ? indexFileName : "skill-index.yaml";
        if (basePath == null || basePath.isEmpty()) return fileName;
        return basePath + "/" + fileName;
    }

    private String normalizePath(String path) {
        if (path == null || path.isEmpty()) return "";
        path = path.trim();
        if (path.startsWith("/")) path = path.substring(1);
        if (path.endsWith("/")) path = path.substring(0, path.length() - 1);
        return path;
    }

    private String fetchUrlContent(String urlStr, Map<String, String> headers) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(30000);
            for (Map.Entry<String, String> header : headers.entrySet()) {
                conn.setRequestProperty(header.getKey(), header.getValue());
            }
            int responseCode = conn.getResponseCode();
            if (responseCode != 200) return null;
            StringBuilder content = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    content.append(line).append("\n");
                }
            }
            return content.toString();
        } catch (Exception e) {
            logger.debug("[Discovery] HTTP fetch failed: {}", e.getMessage());
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private SkillPackage createSkillPackage(JSONObject skillData) {
        try {
            String skillId = skillData.getString("skillId");
            if (skillId == null) skillId = skillData.getString("id");
            String name = skillData.getString("name");
            if (skillId == null || name == null) return null;

            SkillPackage skill = new SkillPackage();
            skill.setSkillId(skillId);
            skill.setName(name);
            skill.setVersion(skillData.getString("version") != null ? skillData.getString("version") : "1.0.0");
            skill.setDescription(skillData.getString("description"));
            skill.setCategory(skillData.getString("capabilityCategory") != null ?
                skillData.getString("capabilityCategory") : skillData.getString("category"));

            JSONArray tagsArray = skillData.getJSONArray("tags");
            if (tagsArray != null) {
                List<String> tags = new ArrayList<>();
                for (int i = 0; i < tagsArray.size(); i++) tags.add(String.valueOf(tagsArray.get(i)));
                skill.setTags(tags);
            }

            JSONObject spec = skillData.getJSONObject("spec");
            if (spec != null) {
                Map<String, Object> metadata = new HashMap<>();
                String skillForm = spec.getString("skillForm");
                if (skillForm != null) {
                    metadata.put("skillForm", skillForm);
                    metadata.put("type", skillForm);
                }
                String sceneType = spec.getString("sceneType");
                if (sceneType != null) metadata.put("sceneType", sceneType);
                metadata.put("spec", new HashMap<>(spec));
                skill.setMetadata(metadata);
            }
            return skill;
        } catch (Exception e) {
            logger.warn("[Discovery] Failed to create SkillPackage: {}", e.getMessage());
            return null;
        }
    }

    private String extractOwner(String repositoryUrl) {
        String[] parts = repositoryUrl.split("/");
        return parts.length >= 4 ? parts[3] : "";
    }

    private String extractRepo(String repositoryUrl) {
        String[] parts = repositoryUrl.split("/");
        return parts.length >= 5 ? parts[4].replace(".git", "") : "";
    }
}
