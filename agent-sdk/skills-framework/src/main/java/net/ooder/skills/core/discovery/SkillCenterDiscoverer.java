package net.ooder.skills.core.discovery;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import net.ooder.sc.client.SkillCenterClientBuilder;
import net.ooder.sc.spi.SkillCenterClient;
import net.ooder.sc.spi.catalog.ReadResult;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.ooder.skills.api.SkillDiscoverer;
import net.ooder.skills.api.SkillManifest;
import net.ooder.skills.api.SkillPackage;
import net.ooder.skills.common.enums.DiscoveryMethod;

/**
 * 技能中心发现器（{@link SkillDiscoverer} 实现，{@link DiscoveryMethod#SKILL_CENTER}）。
 *
 * <p>★ 2026-10-13（S4/§43.5 消费端收敛）：中心读面改经 **skillCenter 客户端 SDK**
 * 目录端口 {@code catalog()}（{@code GET /api/sc/app/**} 的**唯一传输**）。本类此前内含
 * **手写 {@code HttpURLConnection}** + **手写 JSON 解析**（≈250 行）—— 全部删除，
 * 改为：SDK 客户端 {@code build}（**只读，永不 {@code start()}**：发现面是 appClient 读面，
 * 静态令牌即可；{@code start()} 会 register → activate → login，使本进程以节点身份
 * 进 {@code SC_NODE} 名册 ✗）→ {@code catalog().skills(...)} → 取回**已解析的 body（Map）**
 * → 映射为 {@link SkillPackage}。</p>
 *
 * <h3>公开面不变（调用方零改动）</h3>
 * <p>{@code setEndpoint/getEndpoint}、{@code setTimeout/getTimeout}、
 * {@code setFilter/getFilter}、{@code setAuthToken/getAuthToken}、{@code isAvailable()}
 * 语义与签名**逐字保留** —— 装配方（如 {@code InternalDiscoveryServiceImpl}）无需改动。</p>
 *
 * <h3>休眠语义（迁移零运行时风险）</h3>
 * <p>{@code endpoint} 未配置 ⇒ {@link #isAvailable()} 为 {@code false} ⇒ 各方法**恒返空/ null**
 * （与原实现一致；本类在默认部署中即处于该状态）。</p>
 *
 * <h3>★ 与原实现的三处语义差异（原端点在中心 app 面不存在，属"死路径转正"）</h3>
 * <ul>
 *   <li>{@link #discover(String)}：原 {@code GET /api/sc/app/skills/{id}}（**app 面无此端点**）
 *       ⇒ 现为全量 {@code skills()} + 按 {@code skillId} 客户端过滤；</li>
 *   <li>{@link #search(String)} / {@link #searchByTags(List)}：原 {@code POST .../skills/search}
 *       （**app 面无 search**）⇒ 现为全量 + 客户端匹配（{@code name/skillId/description} 或标签）；</li>
 *   <li>{@link #discoverByScene(String)}：原 {@code GET .../skills?sceneId=}
 *       （app 面条件只有 {@code capability/agentId/nodeId}）⇒ 现为全量 + 按 {@code sceneId} 过滤。</li>
 * </ul>
 * <p>其余方法（{@code discover()} / {@code searchByCapability} / {@code discoverByCategory}）
 * 与原口径**精确对应**。</p>
 *
 * <p>依据：{@code docs/skillCenter客户端SDK收敛方案-20261012.md} §43.5。</p>
 */
public class SkillCenterDiscoverer implements SkillDiscoverer {

    private static final Logger log = LoggerFactory.getLogger(SkillCenterDiscoverer.class);

    private String endpoint;
    private long timeout = 10000;
    private DiscoveryFilter filter;
    private String authToken;

    /** ★ SDK 目录读面客户端（只读 · 永不 start）——按 endpoint+token+timeout 缓存。 */
    private volatile SkillCenterClient client;
    private volatile String clientKey;

    public SkillCenterDiscoverer() {
    }

    public SkillCenterDiscoverer(String endpoint) {
        this.endpoint = endpoint;
    }

    // ==================== SkillDiscoverer ====================

    @Override
    public CompletableFuture<List<SkillPackage>> discover() {
        return CompletableFuture.supplyAsync(() -> filtered(fetch(null)));
    }

    /** ★ 语义差异：原 {@code GET /skills/{id}} 在 app 面不存在 ⇒ 全量 + 按 id 客户端过滤。 */
    @Override
    public CompletableFuture<SkillPackage> discover(String skillId) {
        return CompletableFuture.supplyAsync(() -> {
            if (!isAvailable() || skillId == null || skillId.isEmpty()) {
                log.warn("SkillCenter endpoint not configured");
                return null;
            }
            for (SkillPackage pkg : fetch(null)) {
                if (skillId.equals(pkg.getSkillId()) && passesFilter(pkg)) {
                    log.debug("Discovered skill {} from SkillCenter", skillId);
                    return pkg;
                }
            }
            return null;
        });
    }

    /** ★ 语义差异：app 面无 {@code sceneId} 条件 ⇒ 全量 + 按 sceneId 客户端过滤。 */
    @Override
    public CompletableFuture<List<SkillPackage>> discoverByScene(String sceneId) {
        return CompletableFuture.supplyAsync(() -> {
            if (!isAvailable() || sceneId == null || sceneId.isEmpty()) {
                return new ArrayList<SkillPackage>();
            }
            List<SkillPackage> out = new ArrayList<SkillPackage>();
            for (SkillPackage pkg : fetch(null)) {
                if (sceneId.equals(pkg.getSceneId()) && passesFilter(pkg)) {
                    out.add(pkg);
                }
            }
            log.debug("Found {} skills for scene {} from SkillCenter", out.size(), sceneId);
            return out;
        });
    }

    /** ★ 语义差异：app 面无 search 端点 ⇒ 全量 + 客户端匹配（name/skillId/description）。 */
    @Override
    public CompletableFuture<List<SkillPackage>> search(String query) {
        return CompletableFuture.supplyAsync(() -> {
            if (!isAvailable() || query == null || query.isEmpty()) {
                return new ArrayList<SkillPackage>();
            }
            String q = query.toLowerCase();
            List<SkillPackage> out = new ArrayList<SkillPackage>();
            for (SkillPackage pkg : fetch(null)) {
                if (matches(pkg, q) && passesFilter(pkg)) {
                    out.add(pkg);
                }
            }
            log.debug("Found {} skills matching query from SkillCenter", out.size());
            return out;
        });
    }

    /** 精确对应：{@code GET /api/sc/app/skills?capability=}。 */
    @Override
    public CompletableFuture<List<SkillPackage>> searchByCapability(String capabilityId) {
        return CompletableFuture.supplyAsync(() -> {
            if (!isAvailable() || capabilityId == null || capabilityId.isEmpty()) {
                return new ArrayList<SkillPackage>();
            }
            List<SkillPackage> out = filtered(fetch(capabilityId));
            log.debug("Found {} skills with capability {} from SkillCenter", out.size(), capabilityId);
            return out;
        });
    }

    @Override
    public CompletableFuture<List<SkillPackage>> discoverByCategory(String category) {
        return discoverByCategory(category, null);
    }

    /**
     * 精确对应（2026-10-11 归一语义保留）：分类折入 {@code /skills?capability={category}}。
     *
     * <p>{@code subCategory} 仍仅在本地 {@link DiscoveryFilter} 层面生效（与原实现一致）。</p>
     */
    @Override
    public CompletableFuture<List<SkillPackage>> discoverByCategory(String category, String subCategory) {
        return CompletableFuture.supplyAsync(() -> {
            if (!isAvailable() || category == null || category.isEmpty()) {
                return new ArrayList<SkillPackage>();
            }
            List<SkillPackage> out = filtered(fetch(category));
            log.debug("Found {} skills in category {} from SkillCenter", out.size(), category);
            return out;
        });
    }

    /** ★ 语义差异：app 面无 search 端点 ⇒ 全量 + 客户端按标签全含过滤。 */
    @Override
    public CompletableFuture<List<SkillPackage>> searchByTags(List<String> tags) {
        return CompletableFuture.supplyAsync(() -> {
            if (!isAvailable() || tags == null || tags.isEmpty()) {
                return new ArrayList<SkillPackage>();
            }
            List<SkillPackage> out = new ArrayList<SkillPackage>();
            for (SkillPackage pkg : fetch(null)) {
                if (hasAllTags(pkg, tags) && passesFilter(pkg)) {
                    out.add(pkg);
                }
            }
            log.debug("Found {} skills matching tags from SkillCenter", out.size());
            return out;
        });
    }

    @Override
    public DiscoveryMethod getMethod() {
        return DiscoveryMethod.SKILL_CENTER;
    }

    @Override
    public boolean isAvailable() {
        return endpoint != null && !endpoint.isEmpty();
    }

    @Override
    public void setTimeout(long timeoutMs) {
        this.timeout = timeoutMs;
    }

    @Override
    public long getTimeout() {
        return timeout;
    }

    @Override
    public void setFilter(DiscoveryFilter filter) {
        this.filter = filter;
    }

    @Override
    public DiscoveryFilter getFilter() {
        return filter;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setAuthToken(String authToken) {
        this.authToken = authToken;
    }

    public String getAuthToken() {
        return authToken;
    }

    // ==================== SDK 目录读面（唯一传输） ====================

    /**
     * 经 SDK 拉取驻留层清单并映射为 {@link SkillPackage}（**best-effort**：未配置/非 2xx/异常 ⇒ 空列表）。
     *
     * @param capability 能力过滤（null/空 ⇒ 不带该条件）
     */
    private List<SkillPackage> fetch(String capability) {
        SkillCenterClient c = client();
        if (c == null) {
            log.warn("SkillCenter endpoint not configured");
            return new ArrayList<SkillPackage>();
        }
        try {
            ReadResult r = c.catalog().skills(capability, null, null);
            if (!r.isOk()) {
                log.warn("SkillCenter 读面非 2xx: status={}", r.getStatus());
                return new ArrayList<SkillPackage>();
            }
            return toPackages(r.getBody());
        } catch (Throwable t) {
            log.error("Failed to discover skills from SkillCenter: {}", t.toString());
            return new ArrayList<SkillPackage>();
        }
    }

    /**
     * 只读客户端（按 endpoint + 令牌 + 超时缓存；**永不 {@code start()}**）。
     *
     * @return 未配置 endpoint ⇒ {@code null}（调用方如实返空）
     */
    private SkillCenterClient client() {
        String e = endpoint == null ? null : endpoint.trim();
        if (e == null || e.isEmpty()) {
            return null;
        }
        String key = e + "|" + token() + "|" + timeout;
        SkillCenterClient c = client;
        if (c != null && key.equals(clientKey)) {
            return c;
        }
        synchronized (this) {
            if (client == null || !key.equals(clientKey)) {
                client = SkillCenterClientBuilder.builder()
                        .endpoint(e)
                        .token(token())
                        // 只读面永不 register；nodeName 仅为日志标识
                        .nodeName("skills-framework")
                        .connectTimeoutMs((int) timeout)
                        .readTimeoutMs((int) timeout)
                        .build();
                clientKey = key;
                log.info("[SC-SDK] skills-framework 只读客户端已构造（不 start）: base={}", e);
            }
            return client;
        }
    }

    /** 令牌口径（与原实现一致）：显式注入 → 系统属性 → 环境变量 → 空。 */
    private String token() {
        if (authToken != null && !authToken.isEmpty()) {
            return authToken;
        }
        String t = System.getProperty("skill.center.token",
                System.getenv().getOrDefault("SKILL_CENTER_TOKEN", ""));
        return t == null ? "" : t;
    }

    /** 中心行（{@code {skills:[...],count:n}}）→ {@link SkillPackage} 列表。 */
    @SuppressWarnings("unchecked")
    private List<SkillPackage> toPackages(Map<String, Object> body) {
        List<SkillPackage> out = new ArrayList<SkillPackage>();
        if (body == null || body.isEmpty()) {
            return out;
        }
        Object list = body.get("skills");
        if (list instanceof List) {
            for (Object o : (List<Object>) list) {
                if (o instanceof Map) {
                    SkillPackage pkg = toPackage((Map<String, Object>) o);
                    if (pkg != null) {
                        out.add(pkg);
                    }
                }
            }
            return out;
        }
        // 形态兜底：body 本身就是单行技能
        SkillPackage single = toPackage(body);
        if (single != null) {
            out.add(single);
        }
        return out;
    }

    /** 单行映射（字段口径与原实现逐字一致）。 */
    private SkillPackage toPackage(Map<String, Object> row) {
        if (row == null || row.isEmpty() || row.get("skillId") == null) {
            return null;
        }
        SkillPackage pkg = new SkillPackage();
        SkillManifest manifest = new SkillManifest();

        pkg.setSkillId(str(row, "skillId"));
        pkg.setName(str(row, "name"));
        pkg.setDescription(str(row, "description"));
        pkg.setVersion(str(row, "version"));
        pkg.setSceneId(str(row, "sceneId"));
        pkg.setDownloadUrl(str(row, "downloadUrl"));
        pkg.setChecksum(str(row, "checksum"));
        pkg.setSource("skillcenter:" + endpoint);
        pkg.setTags(toTags(row.get("tags")));

        Object size = row.get("size");
        if (size instanceof Number) {
            pkg.setSize(((Number) size).longValue());
        }

        manifest.setSkillId(pkg.getSkillId());
        manifest.setName(pkg.getName());
        manifest.setDescription(pkg.getDescription());
        manifest.setVersion(pkg.getVersion());
        manifest.setSceneId(pkg.getSceneId());
        manifest.setMainClass(str(row, "mainClass"));
        manifest.setAuthor(str(row, "author"));
        manifest.setLicense(str(row, "license"));
        manifest.setTags(pkg.getTags());
        pkg.setManifest(manifest);
        return pkg;
    }

    /** 标签归一：SDK 已解析 ⇒ 支持 {@code List}（标准）与 {@code String}（兼容既有形态）。 */
    @SuppressWarnings("unchecked")
    private static List<String> toTags(Object tags) {
        if (tags == null) {
            return null;
        }
        List<String> out = new ArrayList<String>();
        if (tags instanceof List) {
            for (Object o : (List<Object>) tags) {
                if (o != null && !String.valueOf(o).trim().isEmpty()) {
                    out.add(String.valueOf(o).trim());
                }
            }
            return out;
        }
        String s = String.valueOf(tags).trim();
        if (s.startsWith("[") && s.endsWith("]")) {
            s = s.substring(1, s.length() - 1);
        }
        for (String tag : s.split(",")) {
            String t = tag.trim();
            if (t.startsWith("\"") && t.endsWith("\"")) {
                t = t.substring(1, t.length() - 1);
            }
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return out;
    }

    private static String str(Map<String, Object> row, String key) {
        Object v = row.get(key);
        return v == null ? null : String.valueOf(v);
    }

    /** 客户端匹配（原 search 语义的本地等价实现）。 */
    private static boolean matches(SkillPackage pkg, String lowerQuery) {
        return contains(pkg.getSkillId(), lowerQuery)
                || contains(pkg.getName(), lowerQuery)
                || contains(pkg.getDescription(), lowerQuery);
    }

    private static boolean contains(String s, String lowerQuery) {
        return s != null && s.toLowerCase().contains(lowerQuery);
    }

    private static boolean hasAllTags(SkillPackage pkg, List<String> tags) {
        if (pkg.getTags() == null) {
            return false;
        }
        return pkg.getTags().containsAll(tags);
    }

    /** 本地过滤器（口径与原实现逐字一致）。 */
    private List<SkillPackage> filtered(List<SkillPackage> packages) {
        List<SkillPackage> out = new ArrayList<SkillPackage>();
        for (SkillPackage pkg : packages) {
            if (passesFilter(pkg)) {
                out.add(pkg);
            }
        }
        return out;
    }

    private boolean passesFilter(SkillPackage pkg) {
        if (filter == null) {
            return true;
        }
        if (filter.getSceneId() != null && !filter.getSceneId().equals(pkg.getSceneId())) {
            return false;
        }
        if (filter.getVersion() != null && !filter.getVersion().equals(pkg.getVersion())) {
            return false;
        }
        if (filter.getCategory() != null && !filter.getCategory().equals(pkg.getCategory())) {
            return false;
        }
        if (filter.getSubCategory() != null && !filter.getSubCategory().equals(pkg.getSubCategory())) {
            return false;
        }
        if (filter.getTags() != null && !filter.getTags().isEmpty()) {
            if (pkg.getTags() == null) {
                return false;
            }
            for (String requiredTag : filter.getTags()) {
                if (!pkg.getTags().contains(requiredTag)) {
                    return false;
                }
            }
        }
        return true;
    }
}
