package net.ooder.scene.asset;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import net.ooder.scene.autoconfigure.SceneEngineProperties;
import net.ooder.scene.discovery.UnifiedSkillRegistry;
import net.ooder.scene.skill.knowledge.KnowledgeBaseService;
import net.ooder.scene.skill.tool.ToolRegistry;
import net.ooder.scene.skill.vector.VectorStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * <b>scene-engine 进程内资产的服务化出口（只读）</b>（★ 2026-09-26 新增）。
 *
 * <h3>为什么放在 scene-engine</h3>
 * <p>此前统一管理台（console-ai）的「LLM 能力资产」审计页把 <b>工具注册表 / 知识库服务 / 统一技能注册 /
 * 向量后端 / LLM 配置</b> 如实登记为 {@code 仅进程内}（internalBlockers）——它们没有 REST，
 * console 无法直连。本控制器把这些资产以<b>只读</b>形式服务化。</p>
 *
 * <h3>为什么能被 studio(8014) 暴露</h3>
 * <p>studio 主类 {@code net.ooder.JDSInit} 的组件扫描为
 * {@code @ComponentScan(basePackages={"view","net.ooder"})}，排除 {@code scene.core/service/session/spi}；
 * 本类位于 {@code net.ooder.scene.asset} ⇒ <b>在扫描范围内</b>，随 studio 进程启动即可用
 * （scene-engine 是 ooder-pro 的依赖，其 Bean 运行在 studio 进程内）。</p>
 *
 * <h3>★ 两条硬约束（都来自本项目实际事故教训）</h3>
 * <ol>
 *   <li><b>一律用 {@link ObjectProvider} 注入</b>：这些 Bean 受条件装配约束
 *       （{@code SceneEngineAutoConfiguration} 带
 *       {@code @ConditionalOnProperty("scene.engine.enabled", havingValue="true")}）。
 *       若直接按类型注入，条件不满足时<b>整个应用启动失败</b>——本项目已因 Actuator 双 HandlerMapping
 *       的按类型注入把生产 8100 搞挂过一次。Bean 缺失时本控制器如实返回"未装配"，绝不阻断启动。</li>
 *   <li><b>只读</b>：只调用 getter/统计/列表方法，不触发检索、写入、注册等任何副作用方法。</li>
 * </ol>
 *
 * @author ooder
 */
@RestController
@RequestMapping("/api/scene")
public class SceneAssetController {

    private static final Logger log = LoggerFactory.getLogger(SceneAssetController.class);

    /** 数据来源标注 */
    private static final String SOURCE = "scene-engine@studio(8014)";

    private final ObjectProvider<ToolRegistry> toolRegistryProvider;
    private final ObjectProvider<KnowledgeBaseService> knowledgeBaseProvider;
    private final ObjectProvider<UnifiedSkillRegistry> skillRegistryProvider;
    private final ObjectProvider<VectorStore> vectorStoreProvider;
    private final ObjectProvider<SceneEngineProperties> propsProvider;
    /** 会话管理实现（@Component，2026-09-26 核实）；用具体类以便调用新增的只读统计方法 */
    private final ObjectProvider<net.ooder.scene.agent.AgentSessionManagerImpl> sessionManagerProvider;

    public SceneAssetController(ObjectProvider<ToolRegistry> toolRegistryProvider,
                               ObjectProvider<KnowledgeBaseService> knowledgeBaseProvider,
                               ObjectProvider<UnifiedSkillRegistry> skillRegistryProvider,
                               ObjectProvider<VectorStore> vectorStoreProvider,
                               ObjectProvider<SceneEngineProperties> propsProvider,
                               ObjectProvider<net.ooder.scene.agent.AgentSessionManagerImpl> sessionManagerProvider) {
        this.toolRegistryProvider = toolRegistryProvider;
        this.knowledgeBaseProvider = knowledgeBaseProvider;
        this.skillRegistryProvider = skillRegistryProvider;
        this.vectorStoreProvider = vectorStoreProvider;
        this.propsProvider = propsProvider;
        this.sessionManagerProvider = sessionManagerProvider;
    }

    /**
     * 自描述：哪些资产 Bean 在当前进程已装配、实现类是什么、有哪些端点。
     *
     * <p>console「LLM 能力资产 → 覆盖审计」据此判定"已服务化"。</p>
     */
    @GetMapping("/health")
    public Map<String, Object> health() {
        Map<String, Object> res = base("health");
        Map<String, Object> beans = new LinkedHashMap<>();
        beans.put("toolRegistry", beanInfo(toolRegistryProvider));
        beans.put("knowledgeBaseService", beanInfo(knowledgeBaseProvider));
        beans.put("unifiedSkillRegistry", beanInfo(skillRegistryProvider));
        beans.put("vectorStore", beanInfo(vectorStoreProvider));
        beans.put("sceneEngineProperties", beanInfo(propsProvider));
        beans.put("agentSessionManager", beanInfo(sessionManagerProvider));
        res.put("beans", beans);
        List<Map<String, Object>> eps = new ArrayList<>();
        eps.add(ep("GET", "/api/scene/tools", "工具注册表统计与定义（只读）"));
        eps.add(ep("GET", "/api/scene/knowledge", "知识库服务统计与清单（只读）"));
        eps.add(ep("GET", "/api/scene/vector", "向量后端类型/维度/规模（只读）"));
        eps.add(ep("GET", "/api/scene/skills", "统一技能注册表统计与频道（只读）"));
        eps.add(ep("GET", "/api/scene/llm", "LLM 配置（provider/model/温度/最大 token）（只读）"));
        eps.add(ep("GET", "/api/scene/sessions", "agent 会话统计（数量/超时/凭据数；只读）"));
        res.put("endpoints", eps);
        res.put("note", "本控制器为只读投影：全部 Bean 用 ObjectProvider 注入（条件不满足时如实报缺失，不致启动失败）。");
        return res;
    }

    /** 工具注册表：规模、上限、分类分布、工具定义（按需截断）。 */
    @GetMapping("/tools")
    public Map<String, Object> tools() {
        Map<String, Object> res = base("tools");
        ToolRegistry r = toolRegistryProvider.getIfAvailable();
        if (r == null) {
            return unavailable(res, "ToolRegistry", "scene.engine.enabled=true 时由 SceneEngineAutoConfiguration 装配");
        }
        return guard(res, () -> {
            int count = r.getToolCount();
            int max = r.getMaxTools();
            List<Map<String, Object>> defs = new ArrayList<>();
            Map<String, Integer> byCategory = new LinkedHashMap<>();
            List<Object> raw = new ArrayList<>();
            try {
                Object defsObj = r.getToolDefinitions();
                if (defsObj instanceof List) {
                    raw.addAll((List<?>) defsObj);
                }
            } catch (Exception e) {
                res.put("definitionsError", e.getMessage());
            }
            for (Object o : raw) {
                JSONObject j = toJson(o);
                if (j == null) {
                    continue;
                }
                String cat = j.getString("category");
                if (cat != null && !cat.isEmpty()) {
                    byCategory.merge(cat, 1, Integer::sum);
                }
                if (defs.size() < 300) {
                    defs.add(pick(j, "name", "displayName", "description", "category",
                            "isWriteTool", "disclosureLevel", "paramCount"));
                }
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("toolCount", count);
            data.put("maxTools", max);
            data.put("categoryCount", byCategory.size());
            data.put("byCategory", byCategory);
            data.put("definitionCount", raw.size());
            data.put("definitions", defs);
            data.put("truncated", raw.size() > defs.size());
            res.put("data", data);
            res.put("note", "工具注册表（进程内权威）。definitionCount=" + raw.size()
                    + "，此处最多返回 300 条；category 分布用于与管理台工具分类投影交叉核对。");
            return res;
        });
    }

    /** 知识库服务：统计 + 知识库清单（截断）。 */
    @GetMapping("/knowledge")
    public Map<String, Object> knowledge() {
        Map<String, Object> res = base("knowledge");
        KnowledgeBaseService s = knowledgeBaseProvider.getIfAvailable();
        if (s == null) {
            return unavailable(res, "KnowledgeBaseService", "scene.engine.enabled=true 时由 SceneEngineAutoConfiguration 装配");
        }
        return guard(res, () -> {
            Map<String, Object> data = new LinkedHashMap<>();
            try {
                data.put("stats", toJson(s.getStats()));
            } catch (Exception e) {
                data.put("statsError", e.getMessage());
            }
            List<Map<String, Object>> list = new ArrayList<>();
            try {
                List<?> all = s.listAll();
                int n = all == null ? 0 : all.size();
                data.put("count", n);
                if (all != null) {
                    for (Object o : all) {
                        JSONObject j = toJson(o);
                        if (j != null && list.size() < 200) {
                            list.add(pick(j, "id", "name", "description", "owner", "visibility",
                                    "documentCount", "chunkCount", "createdTime"));
                        }
                    }
                }
            } catch (Exception e) {
                data.put("listError", e.getMessage());
            }
            data.put("bases", list);
            res.put("data", data);
            res.put("note", "scene-engine 侧知识库服务（与 lucene-server 的检索库是不同层次的资产："
                    + "此处是「面向场景的知识库定义与绑定」，管理台的「知识与检索」页是 lucene 索引面）。");
            return res;
        });
    }

    /** 向量后端：实现类、规模、维度、度量类型。 */
    @GetMapping("/vector")
    public Map<String, Object> vector() {
        Map<String, Object> res = base("vector");
        VectorStore vs = vectorStoreProvider.getIfAvailable();
        if (vs == null) {
            return unavailable(res, "VectorStore", "由 VectorStoreAutoConfiguration 装配（milvus/json/memory 分支）");
        }
        return guard(res, () -> {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("impl", vs.getClass().getName());
            try {
                data.put("count", vs.count());
            } catch (Exception e) {
                data.put("countError", e.getMessage());
            }
            try {
                data.put("dimension", vs.getDimension());
            } catch (Exception e) {
                data.put("dimensionError", e.getMessage());
            }
            // 度量类型/配置只存在于抽象基类，做 instanceof 判断（不假设具体实现）
            try {
                if (vs instanceof net.ooder.scene.skill.vector.AbstractVectorStore) {
                    net.ooder.scene.skill.vector.AbstractVectorStore abs =
                            (net.ooder.scene.skill.vector.AbstractVectorStore) vs;
                    data.put("metricType", abs.getMetricType());
                    data.put("config", toJson(abs.getConfig()));
                }
            } catch (Exception e) {
                data.put("metricError", e.getMessage());
            }
            res.put("data", data);
            res.put("note", "向量后端为条件装配（milvus/json/memory）；PgVectorStore 需显式配置，"
                    + "默认可能为内存实现 —— 如实返回实现类名，不做假设。");
            return res;
        });
    }

    /** 统一技能注册表：统计 + 技能与频道（异步接口带超时，避免阻塞请求线程）。 */
    @GetMapping("/skills")
    public Map<String, Object> skills() {
        Map<String, Object> res = base("skills");
        UnifiedSkillRegistry reg = skillRegistryProvider.getIfAvailable();
        if (reg == null) {
            return unavailable(res, "UnifiedSkillRegistry", "由 DiscoveryAutoConfiguration 装配（默认开启）");
        }
        return guard(res, () -> {
            Map<String, Object> data = new LinkedHashMap<>();
            try {
                data.put("stats", toJson(await(reg.getStats())));
            } catch (Exception e) {
                data.put("statsError", e.getMessage());
            }
            try {
                List<?> all = await(reg.getAllSkills());
                data.put("count", all == null ? 0 : all.size());
                List<Map<String, Object>> list = new ArrayList<>();
                if (all != null) {
                    for (Object o : all) {
                        JSONObject j = toJson(o);
                        if (j != null && list.size() < 200) {
                            list.add(pick(j, "id", "code", "name", "version", "source", "installer",
                                    "domain", "description", "tags"));
                        }
                    }
                }
                data.put("skills", list);
            } catch (Exception e) {
                data.put("skillsError", e.getMessage());
            }
            try {
                List<?> chs = await(reg.getAllChannels());
                data.put("channelCount", chs == null ? 0 : chs.size());
                List<Map<String, Object>> cl = new ArrayList<>();
                if (chs != null) {
                    for (Object o : chs) {
                        JSONObject j = toJson(o);
                        if (j != null && cl.size() < 100) {
                            cl.add(pick(j, "id", "name", "type", "url", "enabled", "description"));
                        }
                    }
                }
                data.put("channels", cl);
            } catch (Exception e) {
                data.put("channelsError", e.getMessage());
            }
            res.put("data", data);
            res.put("note", "统一技能注册表（discovery）。与 studio /api/skills（面向 LLM 的加载说明）、"
                    + "bpm /api/skill/list（持久化定义）是三套互补视角。");
            return res;
        });
    }

    /** LLM 配置：来自 {@code SceneEngineProperties}（@ConfigurationProperties("scene.engine")）。 */
    @GetMapping("/llm")
    public Map<String, Object> llm() {
        Map<String, Object> res = base("llm");
        SceneEngineProperties props = propsProvider.getIfAvailable();
        if (props == null) {
            return unavailable(res, "SceneEngineProperties", "@EnableConfigurationProperties 由 studio 主类开启");
        }
        return guard(res, () -> {
            Map<String, Object> data = new LinkedHashMap<>();
            try {
                JSONObject all = toJson(props);
                if (all != null) {
                    // 只取 llm 段（其它段与本页无关且可能很长）
                    Object llm = all.get("llm");
                    data.put("llm", llm == null ? all : llm);
                    data.put("keys", new ArrayList<>(all.keySet()));
                }
            } catch (Exception e) {
                data.put("error", e.getMessage());
            }
            res.put("data", data);
            res.put("note", "LLM 配置来自 scene.engine 配置属性（provider/model/temperature/maxTokens 等）；"
                    + "**密钥类字段如存在请注意**：本端点只读且不额外脱敏，建议仅在可信网络内访问。");
            return res;
        });
    }

    /**
     * agent 会话统计（只读）：会话数 / 超时配置 / 凭据条目数 / agentId 快照。
     *
     * <p>数据来源 {@code AgentSessionManagerImpl}（{@code @Component}，2026-09-26 核实为已装配 Bean）。
     * 统计方法为本轮新增的<b>只读</b>方法（原接口只有 register/getSession 等读写方法，无枚举能力）。</p>
     */
    @GetMapping("/sessions")
    public Map<String, Object> sessions() {
        Map<String, Object> res = base("sessions");
        net.ooder.scene.agent.AgentSessionManagerImpl mgr = sessionManagerProvider.getIfAvailable();
        if (mgr == null) {
            return unavailable(res, "AgentSessionManagerImpl", "scene-engine 默认组件（net.ooder.scene.agent，@Component）");
        }
        return guard(res, () -> {
            Map<String, Object> data = new LinkedHashMap<>();
            try {
                data.put("sessionCount", mgr.getSessionCount());
                data.put("sessionTimeoutMs", mgr.getSessionTimeoutMs());
                data.put("credentialCount", mgr.getCredentialCount());
                data.put("agentIds", mgr.getSessionAgentIds(200));
            } catch (Exception e) {
                data.put("error", e.getMessage());
            }
            res.put("data", data);
            res.put("note", "会话为进程内热态（register/authenticate 产生）；凭据只返回**数量**，不暴露内容。"
                    + "另：studio chat 侧的活跃上下文数见 GET /api/studio/chat/health（console 已聚合到「运行与模型」页）。");
            return res;
        });
    }

    // ==================== 内部 ====================

    private Map<String, Object> base(String endpoint) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", 200);
        m.put("source", SOURCE);
        m.put("endpoint", "/api/scene/" + endpoint);
        m.put("ts", System.currentTimeMillis());
        return m;
    }

    private Map<String, Object> unavailable(Map<String, Object> res, String bean, String why) {
        res.put("code", 503);
        res.put("available", false);
        res.put("missingBean", bean);
        res.put("message", bean + " 未装配（" + why + "）");
        return res;
    }

    private interface Body {
        Map<String, Object> get();
    }

    /** 统一异常兜底：任何异常都如实返回，不抛出（避免 500 影响管理台）。 */
    private Map<String, Object> guard(Map<String, Object> res, Body body) {
        try {
            res.put("available", true);
            return body.get();
        } catch (Throwable t) {
            log.debug("[scene.asset] 读取进程内资产失败", t);
            res.put("code", 500);
            res.put("available", true);
            res.put("message", "读取异常: " + t.getMessage());
            return res;
        }
    }

    private Map<String, Object> beanInfo(ObjectProvider<?> p) {
        Map<String, Object> m = new LinkedHashMap<>();
        Object bean = null;
        try {
            bean = p.getIfAvailable();
        } catch (Exception e) {
            m.put("present", false);
            m.put("error", e.getMessage());
            return m;
        }
        m.put("present", bean != null);
        if (bean != null) {
            m.put("impl", bean.getClass().getName());
        }
        return m;
    }

    private Map<String, Object> ep(String method, String path, String desc) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("method", method);
        m.put("path", path);
        m.put("desc", desc);
        return m;
    }

    /** 异步接口带超时（不让请求线程无限等待）。 */
    private <T> T await(CompletableFuture<T> f) {
        if (f == null) {
            return null;
        }
        try {
            return f.get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("异步资产读取超时或失败: " + e.getMessage());
        }
    }

    /** 对象 → JSONObject（失败返回 null，不抛）。 */
    private JSONObject toJson(Object o) {
        if (o == null) {
            return null;
        }
        try {
            Object j = JSON.toJSON(o);
            if (j instanceof JSONObject) {
                return (JSONObject) j;
            }
            if (j instanceof JSONArray) {
                JSONObject w = new JSONObject();
                w.put("items", j);
                return w;
            }
            JSONObject w = new JSONObject();
            w.put("value", j);
            return w;
        } catch (Exception e) {
            JSONObject w = new JSONObject();
            w.put("value", String.valueOf(o));
            return w;
        }
    }

    /** 从 JSON 里挑字段（缺字段跳过 —— 避免依赖各 POJO 的字段名）。 */
    private Map<String, Object> pick(JSONObject j, String... fields) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (String f : fields) {
            Object v = j.get(f);
            if (v != null) {
                m.put(f, v);
            }
        }
        if (m.isEmpty()) {
            m.put("(raw)", j.size() > 400 ? j.toJSONString().substring(0, 400) + "…" : j.toJSONString());
        }
        return m;
    }
}
