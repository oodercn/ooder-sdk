package net.ooder.scene.skill.knowledge;

import net.ooder.domain.spi.resource.BusinessResourceLoader;
import net.ooder.domain.spi.resource.BusinessResourceSource;
import net.ooder.scene.flow.constant.SceneGroupId;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.TypeReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import net.ooder.scene.WorkMode;

/**
 * 业务领域注册服务实现 — 从领域注册 JSON 加载领域配置，提供查询API。
 * <p>
 * 加载顺序（★ 2026-10-07 G6 数据面外置后）：
 * <ol>
 *   <li>SG-WORK 知识配置里声明的 {@code domainRegistryPath}（**通用机制**：配置说从哪读就从哪读）；</li>
 *   <li>业务方经 SPI {@link BusinessResourceSource} 登记的领域注册资源路径（**多实现取并集**）。</li>
 * </ol>
 * 宿主（本模块）**不再硬编码任何业务领域注册资源路径** —— 业务数据由 B/C 各自携带，
 * 能力缺席时领域表为空（调用方按缺席降级，不抛异常）。
 *
 * @since 2.5.0
 */
@Component
public class DomainRegistryServiceImpl implements DomainRegistryService {

    private static final Logger log = LoggerFactory.getLogger(DomainRegistryServiceImpl.class);

    @Autowired(required = false)
    private SceneGroupKnowledgeService sceneGroupKnowledgeService;

    private final Map<String, DomainConfig> domainMap = new ConcurrentHashMap<>();
    private volatile boolean initialized = false;

    @PostConstruct
    public void init() {
        loadDomainRegistry();
        log.info("[DomainRegistryService] 初始化完成, 已注册{}个领域: {}",
            domainMap.size(), domainMap.keySet());
    }

    @Override
    public DomainConfig getDomain(String domainId) {
        ensureInitialized();
        return domainMap.get(domainId);
    }

    @Override
    public List<DomainConfig> getDomainsByWorkMode(String workMode) {
        ensureInitialized();
        List<DomainConfig> result = new ArrayList<>();
        for (DomainConfig config : domainMap.values()) {
            if (workMode != null && workMode.equals(config.getWorkMode())) {
                result.add(config);
            }
        }
        return result;
    }

    @Override
    public DomainConfig getDomainBySceneId(String sceneId) {
        ensureInitialized();
        for (DomainConfig config : domainMap.values()) {
            if (sceneId != null && sceneId.equals(config.getSceneId())) {
                return config;
            }
        }
        return null;
    }

    @Override
    public DomainConfig getDomainByKeywords(String input) {
        ensureInitialized();
        if (input == null || input.isEmpty()) return null;
        String lower = input.toLowerCase();

        for (DomainConfig config : domainMap.values()) {
            DomainConfig.DomainKeywords keywords = config.getKeywords();
            if (keywords == null || keywords.getRouting() == null) continue;

            for (String keyword : keywords.getRouting()) {
                if (keyword != null && lower.contains(keyword.toLowerCase())) {
                    log.info("[DomainRegistryService] 关键词匹配命中: domainId={}, keyword={}", config.getDomainId(), keyword);
                    return config;
                }
            }
        }
        return null;
    }

    @Override
    public List<DomainConfig> getAllDomains() {
        ensureInitialized();
        return new ArrayList<>(domainMap.values());
    }

    @Override
    public String buildIntentDispatchHints() {
        ensureInitialized();
        StringBuilder sb = new StringBuilder();
        for (DomainConfig config : domainMap.values()) {
            if (config.getIntentDispatchHint() != null && !config.getIntentDispatchHint().isEmpty()) {
                sb.append(config.getIntentDispatchHint()).append("\n");
            }
        }
        return sb.toString().trim();
    }

    @Override
    public Set<String> buildAllowedScenes(String workMode, Set<String> baseScenes) {
        ensureInitialized();
        Set<String> allowed = baseScenes != null ? new LinkedHashSet<>(baseScenes) : new LinkedHashSet<>();
        // ★ 2026-09-03 修复: workMode 归一化后匹配 —— domain-registry 中域 workMode 为旧值 'work'，
        //   router 以 WorkMode.BUSINESS.code()='business' 精确查询时 0 命中，导致领域场景从未经域注入进入 business 白名单
        //   (bank/tax/voucher 等此前全靠静态表兜底，新域漏静态登记即出现 FAST 命中被白名单拦截)。
        String effMode = normalizeMode(workMode);
        for (DomainConfig config : domainMap.values()) {
            if (effMode != null && effMode.equals(normalizeMode(config.getWorkMode())) && config.getSceneId() != null) {
                allowed.add(config.getSceneId());
                log.info("[DomainRegistryService] buildAllowedScenes 命中: workMode={}(normalized={}) domain={} sceneId={}",
                    workMode, effMode, config.getDomainId(), config.getSceneId());
            }
        }
        return allowed;
    }

    /** workMode 归一化（旧值 work/designer/build → 新 code），null 保持 null */
    private String normalizeMode(String mode) {
        if (mode == null) return null;
        try {
            String n = net.ooder.scene.WorkMode.normalize(mode);
            return n != null ? n : mode;
        } catch (Exception e) {
            return mode;
        }
    }

    private void ensureInitialized() {
        if (!initialized) {
            synchronized (this) {
                if (!initialized) {
                    loadDomainRegistry();
                }
            }
        }
    }

    private void loadDomainRegistry() {
        domainMap.clear();
        boolean loaded = false;
        try {
            // 方式1: SG-WORK 知识配置里声明的路径（**通用机制**；宿主不再硬编码任何业务路径）
            if (sceneGroupKnowledgeService != null) {
                try {
                    Map<String, Object> sgConfig = sceneGroupKnowledgeService.getKnowledgeConfig(SceneGroupId.WORK);
                    if (sgConfig != null && !sgConfig.isEmpty()) {
                        Object domainRegistryPath = sgConfig.get("domainRegistryPath");
                        if (domainRegistryPath instanceof String) {
                            DomainRegistryData registry = loadFromClasspath((String) domainRegistryPath);
                            if (registry != null) {
                                loaded |= mergeRegistry(registry) > 0;
                            }
                        }

                        // fallback: 尝试从SG-WORK配置直接获取domains
                        Object domainsObj = sgConfig.get("domains");
                        if (domainsObj instanceof List) {
                            @SuppressWarnings("unchecked")
                            List<Map<String, Object>> domainsList = (List<Map<String, Object>>) domainsObj;
                            loaded |= mergeFromMaps(domainsList) > 0;
                        }
                    }
                } catch (Exception e) {
                    log.debug("[DomainRegistryService] SG-WORK配置加载失败, 转而使用 SPI 来源: {}", e.getMessage());
                }
            }

            // 方式2: ★ G6(2026-10-07) 业务方经 SPI 登记的领域注册资源（多实现取并集）
            loaded |= loadFromSpiSources();

            if (!loaded) {
                log.info("[DomainRegistryService] 未找到领域注册配置（无 SG 配置声明、亦无 SPI 登记）→ 领域表为空；"
                    + "纯平台基线节点属预期，装载业务域后自动生效");
            }
            initialized = true;
        } catch (Exception e) {
            log.error("[DomainRegistryService] 加载领域注册配置异常: {}", e.getMessage(), e);
            initialized = true;
        }
    }

    /**
     * ★ G6(2026-10-07)：经 {@link BusinessResourceLoader} 收集业务方登记的**领域注册表**资源并合并。
     *
     * <p>多实现取并集；容错由 {@code BusinessResourceLoader} 保证（逐 provider 隔离、永不外抛）。</p>
     *
     * @return 是否至少合并到 1 个领域
     */
    private boolean loadFromSpiSources() {
        BusinessResourceLoader.Result r =
            BusinessResourceLoader.load(BusinessResourceSource.RESOURCE_DOMAIN_REGISTRY);
        if (!r.failures().isEmpty()) {
            log.warn("[DomainRegistryService] 业务资源登记读取失败(已隔离, 不影响其余): {}", r.failures());
        }
        boolean any = false;
        for (String path : r.paths()) {
            DomainRegistryData registry = loadFromClasspath(path);
            if (registry == null) {
                log.warn("[DomainRegistryService] 业务方登记的领域注册资源未找到: path={}", path);
                continue;
            }
            any |= mergeRegistry(registry) > 0;
        }
        if (r.providerCount() > 0) {
            log.info("[DomainRegistryService] 业务资源登记: provider={} 个, 命中来源={}, 合并后领域数={}",
                r.providerCount(), r.sources(), domainMap.size());
        }
        return any;
    }

    /** 合并一份注册表（**不清空**已有领域 —— 多来源取并集）。返回合并条数。 */
    private int mergeRegistry(DomainRegistryData registry) {
        if (registry == null || registry.getDomains() == null) {
            return 0;
        }
        int n = 0;
        for (DomainConfig config : registry.getDomains()) {
            if (config != null && config.getDomainId() != null) {
                domainMap.put(config.getDomainId(), config);
                n++;
                log.info("[DomainRegistryService] 注册领域: domainId={}, sceneId={}, workMode={}",
                    config.getDomainId(), config.getSceneId(), config.getWorkMode());
            }
        }
        return n;
    }

    /** 合并一份 Map 形态领域列表（**不清空**已有领域）。返回合并条数。 */
    private int mergeFromMaps(List<Map<String, Object>> domainsList) {
        if (domainsList == null) {
            return 0;
        }
        int n = 0;
        for (Map<String, Object> map : domainsList) {
            String json = JSON.toJSONString(map);
            DomainConfig config = JSON.parseObject(json, DomainConfig.class);
            if (config != null && config.getDomainId() != null) {
                domainMap.put(config.getDomainId(), config);
                n++;
            }
        }
        log.info("[DomainRegistryService] 从Map列表合并{}个领域", n);
        return n;
    }

    private DomainRegistryData loadFromClasspath(String resourcePath) {
        // 1. Try context classloader
        try (InputStream is = Thread.currentThread().getContextClassLoader().getResourceAsStream(resourcePath)) {
            if (is != null) {
                return parseRegistry(is, resourcePath);
            }
        } catch (Exception e) {
            log.debug("[DomainRegistryService] context classloader加载失败: {}", resourcePath);
        }

        // 2. Try this class's classloader
        try (InputStream is = this.getClass().getClassLoader().getResourceAsStream(resourcePath)) {
            if (is != null) {
                return parseRegistry(is, resourcePath);
            }
        } catch (Exception e) {
            log.debug("[DomainRegistryService] class classloader加载失败: {}", resourcePath);
        }

        // 3. Try filesystem fallback
        try {
            java.io.File file = new java.io.File(resourcePath);
            if (file.exists() && file.canRead()) {
                String content = new String(java.nio.file.Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
                return JSON.parseObject(content, DomainRegistryData.class);
            }
        } catch (Exception e) {
            log.debug("[DomainRegistryService] filesystem加载失败: {}", resourcePath);
        }

        return null;
    }

    private DomainRegistryData parseRegistry(InputStream is, String path) throws Exception {
        byte[] bytes = is.readAllBytes();
        String content = new String(bytes, StandardCharsets.UTF_8);
        DomainRegistryData data = JSON.parseObject(content, DomainRegistryData.class);
        log.info("[DomainRegistryService] 从classpath加载领域注册配置: path={}, domains={}",
            path, data != null && data.getDomains() != null ? data.getDomains().size() : 0);
        return data;
    }

    /**
     * 领域注册 JSON 的顶层结构（**通用**：不含任何业务字段，业务数据在 B/C 的资源里）
     */
    private static class DomainRegistryData {
        private String version;
        private String description;
        private List<DomainConfig> domains;

        public String getVersion() { return version; }
        public void setVersion(String version) { this.version = version; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public List<DomainConfig> getDomains() { return domains; }
        public void setDomains(List<DomainConfig> domains) { this.domains = domains; }
    }
}
