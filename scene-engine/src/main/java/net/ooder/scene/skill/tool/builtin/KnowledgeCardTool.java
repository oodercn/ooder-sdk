package net.ooder.scene.skill.tool.builtin;

import net.ooder.domain.spi.resource.BusinessResourceLoader;
import net.ooder.domain.spi.resource.BusinessResourceSource;
import net.ooder.scene.flow.definition.KnowledgeCard;
import net.ooder.scene.skill.tool.Tool;
import net.ooder.scene.skill.tool.ToolResult;

import java.util.*;

/**
 * 知识卡片分级读取工具 — 让流程内部LLM可以分级读取知识库内容到上下文。
 *
 * <p>三个分级读取模式：</p>
 * <ul>
 *   <li>list — 列出匹配的知识卡片摘要（cardId + displayName + category + tags）</li>
 *   <li>detail — 读取指定卡片的完整知识内容（contentMd + recommendedProperties）</li>
 *   <li>fill — 读取指定卡片的推荐属性值（recommendedProperties + fillableFieldPaths）</li>
 * </ul>
 *
 * <p>典型使用流程：</p>
 * <ol>
 *   <li>LLM调用 list_knowledge_cards(mode=list, activityType=LLM_AGENT) → 获取匹配卡片摘要</li>
 *   <li>LLM调用 list_knowledge_cards(mode=detail, cardId=act_llm_agent) → 获取完整知识内容</li>
 *   <li>LLM调用 list_knowledge_cards(mode=fill, cardId=act_llm_agent) → 获取推荐属性值用于填充</li>
 * </ol>
 *
 * <p><b>★ KB-1/KB-2（2026-09-11）</b>：卡片数据不再硬编码在本类（此前 14 张内置卡片 + 注释
 * "与客户端 bpm-knowledge-cards.json 保持同步" = 第二真源）。现改为：</p>
 * <ol>
 *   <li>优先通过 {@link KnowledgeCardProvider} SPI 读取<b>权威源</b>（宿主注入：DB 表 + VFS 快照）；</li>
 *   <li>无 SPI 实现或读取为空时，回落 classpath 本地缓存种子
 *       {@code knowledge/bpm-knowledge-cards.seed.json}（同一次发布的前端快照）；</li>
 * </ol>
 *
 * <p><b>★ G6(2026-10-07) 数据面外置</b>：业务知识卡（如专利审查最佳实践）不再写在 A 基线的种子里，
 * 而由业务包随 jar 携带并经 {@link BusinessResourceSource#RESOURCE_KNOWLEDGE_CARD_SEED} 登记，
 * 本类在回落路径上**合并**平台种子 + 业务种子。</p>
 */
public class KnowledgeCardTool implements Tool {

    private static final String ID = "knowledge_cards";
    private static final String NAME = "knowledge_cards";
    private static final String DESCRIPTION =
        "分级读取BPM流程属性设计知识库。三个模式: " +
        "list=按上下文匹配卡片摘要, detail=读取卡片完整知识内容, fill=读取卡片推荐属性值。" +
        "典型流程: 先list获取匹配卡片, 再detail读取知识, 最后fill获取推荐值。";

    /** classpath 本地缓存种子（**平台基线部分**；权威源不可用时的回落） */
    private static final String SEED_CLASSPATH = "knowledge/bpm-knowledge-cards.seed.json";

    /** 知识卡片（权威源优先，classpath 缓存回落） */
    private final List<KnowledgeCard> builtinCards;

    public KnowledgeCardTool() {
        this(null);
    }

    /**
     * @param provider 权威源（可为 null；null 或返回空时回落 classpath 缓存）
     */
    public KnowledgeCardTool(net.ooder.scene.flow.definition.KnowledgeCardProvider provider) {
        List<KnowledgeCard> loaded = null;
        if (provider != null) {
            try {
                loaded = provider.loadCards();
            } catch (Exception e) {
                log.warn("[KnowledgeCardTool] 权威源读取失败，回落 classpath 缓存: {}", e.getMessage());
            }
        }
        if (loaded == null || loaded.isEmpty()) {
            loaded = loadFromClasspathSeed();
        }
        this.builtinCards = loaded;
        log.info("[KnowledgeCardTool] 已加载知识卡片 {} 张 (来源={})",
                loaded.size(), (provider != null && !loaded.isEmpty()) ? "provider" : "classpath-seed");
    }

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(KnowledgeCardTool.class);

    /**
     * 从 classpath 加载知识卡片 = **平台基线种子** + **业务方登记的业务种子**（G6 数据面外置）。
     *
     * <p>合并口径：按 {@code cardId} 去重，**先出现者胜**（平台种子在前，业务种子补齐）。</p>
     */
    private static List<KnowledgeCard> loadFromClasspathSeed() {
        Map<String, KnowledgeCard> byId = new LinkedHashMap<>();
        // 1) 平台基线种子（本模块 classpath）
        mergeSeed(byId, SEED_CLASSPATH);
        // 2) ★ G6(2026-10-07)：业务方随业务包携带的种子（多实现取并集）
        BusinessResourceLoader.Result r =
            BusinessResourceLoader.load(BusinessResourceSource.RESOURCE_KNOWLEDGE_CARD_SEED);
        if (!r.failures().isEmpty()) {
            log.warn("[KnowledgeCardTool] 业务知识卡种子登记读取失败(已隔离): {}", r.failures());
        }
        for (String path : r.paths()) {
            mergeSeed(byId, path);
        }
        if (!r.sources().isEmpty()) {
            log.info("[KnowledgeCardTool] 业务知识卡种子来源: {}", r.sources());
        }
        return new ArrayList<>(byId.values());
    }

    /** 把一份种子 JSON 的卡片并入 {@code byId}（同 cardId 先到者胜）。 */
    private static void mergeSeed(Map<String, KnowledgeCard> byId, String resourcePath) {
        for (KnowledgeCard c : loadCardsFrom(resourcePath)) {
            if (c == null || c.getCardId() == null || c.getCardId().isEmpty()) {
                continue;
            }
            byId.putIfAbsent(c.getCardId(), c);
        }
    }

    /** 从指定 classpath 资源读取卡片列表（解析失败返回空列表，不外抛）。 */
    private static List<KnowledgeCard> loadCardsFrom(String resourcePath) {
        List<KnowledgeCard> cards = new ArrayList<>();
        try (java.io.InputStream in = KnowledgeCardTool.class.getClassLoader()
                .getResourceAsStream(resourcePath)) {
            if (in == null) {
                log.warn("[KnowledgeCardTool] classpath 种子不存在: {}", resourcePath);
                return cards;
            }
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            String text = new String(bos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
            com.alibaba.fastjson2.JSONObject root = com.alibaba.fastjson2.JSON.parseObject(text);
            com.alibaba.fastjson2.JSONArray arr = root == null ? null : root.getJSONArray("cards");
            if (arr == null) return cards;
            for (int i = 0; i < arr.size(); i++) {
                com.alibaba.fastjson2.JSONObject o = arr.getJSONObject(i);
                if (o == null) continue;
                KnowledgeCard c = new KnowledgeCard();
                c.setCardId(o.getString("cardId"));
                c.setDisplayName(o.getString("displayName"));
                c.setContentMd(o.getString("contentMd"));
                String cat = o.getString("category");
                if (cat != null) {
                    for (KnowledgeCard.KnowledgeCategory k : KnowledgeCard.KnowledgeCategory.values()) {
                        if (k.getCode().equalsIgnoreCase(cat)) {
                            c.setCategory(k);
                            break;
                        }
                    }
                }
                Object pr = o.get("priority");
                if (pr instanceof Number) c.setPriority(((Number) pr).intValue());
                com.alibaba.fastjson2.JSONArray sm = o.getJSONArray("scopeMatchers");
                if (sm != null) c.setScopeMatchers(sm.toJavaList(KnowledgeCard.ScopeMatcher.class));
                com.alibaba.fastjson2.JSONObject rp = o.getJSONObject("recommendedProperties");
                if (rp != null) {
                    c.setRecommendedProperties(new LinkedHashMap<>(rp));
                }
                com.alibaba.fastjson2.JSONObject rc = o.getJSONObject("recommendedConfig");
                if (rc != null) {
                    c.setRecommendedConfig(new LinkedHashMap<>(rc));
                }
                com.alibaba.fastjson2.JSONArray fp = o.getJSONArray("fillableFieldPaths");
                if (fp != null) c.setFillableFieldPaths(fp.toJavaList(String.class));
                com.alibaba.fastjson2.JSONArray tg = o.getJSONArray("tags");
                if (tg != null) c.setTags(tg.toJavaList(String.class));
                cards.add(c);
            }
        } catch (Exception e) {
            log.warn("[KnowledgeCardTool] 加载 classpath 种子失败 {}: {}", resourcePath, e.getMessage());
        }
        return cards;
    }

    @Override
    public String getId() { return ID; }

    @Override
    public String getName() { return NAME; }

    @Override
    public String getDescription() { return DESCRIPTION; }

    @Override
    public String getCategory() { return "knowledge"; }

    @Override
    public Map<String, Object> getParameters() { return getParametersSchema(); }

    @Override
    public Map<String, Object> getParametersSchema() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");

        Map<String, Object> modeProp = new LinkedHashMap<>();
        modeProp.put("type", "string");
        modeProp.put("description", "读取模式: list(摘要), detail(完整内容), fill(推荐属性)");
        modeProp.put("enum", Arrays.asList("list", "detail", "fill"));

        Map<String, Object> cardIdProp = new LinkedHashMap<>();
        cardIdProp.put("type", "string");
        cardIdProp.put("description", "卡片ID（detail/fill模式必填）");

        Map<String, Object> activityTypeProp = new LinkedHashMap<>();
        activityTypeProp.put("type", "string");
        activityTypeProp.put("description", "活动类型过滤（list模式）: LLM_AGENT, HUMAN_AGENT, AGENT_EVENT, TASK, SUB_PROCESS");

        Map<String, Object> categoryProp = new LinkedHashMap<>();
        categoryProp.put("type", "string");
        categoryProp.put("description", "知识类别过滤（list模式）: PROCESS_CLASSIFICATION, PROCESS_CONFIG, ACTIVITY_CONFIG, PLUGIN_LIBRARY, SCENE_CONFIG");

        Map<String, Object> classificationProp = new LinkedHashMap<>();
        classificationProp.put("type", "string");
        // ★ G6(2026-10-07)：不再枚举业务分类（如 PATENT_EXAMINATION）—— 可用分类由
        //   已装载卡片动态决定，避免 A 基线的工具声明持有业务身份。
        classificationProp.put("description", "流程分类过滤（list模式，取值须命中已装载卡片的 scopeMatchers.classification）");

        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("mode", modeProp);
        properties.put("cardId", cardIdProp);
        properties.put("activityType", activityTypeProp);
        properties.put("category", categoryProp);
        properties.put("classification", classificationProp);
        schema.put("properties", properties);

        List<String> required = new ArrayList<>();
        required.add("mode");
        schema.put("required", required);

        return schema;
    }

    @Override
    public ToolResult execute(Map<String, Object> params, net.ooder.scene.skill.tool.ToolContext context) {
        String mode = params.get("mode") != null ? params.get("mode").toString() : "list";

        switch (mode) {
            case "list":
                return executeList(params);
            case "detail":
                return executeDetail(params);
            case "fill":
                return executeFill(params);
            default:
                return ToolResult.error("未知模式: " + mode + "，支持: list, detail, fill");
        }
    }

    /** list模式 — 按上下文匹配卡片摘要 */
    private ToolResult executeList(Map<String, Object> params) {
        String activityType = params.get("activityType") != null ? params.get("activityType").toString() : null;
        String category = params.get("category") != null ? params.get("category").toString() : null;
        String classification = params.get("classification") != null ? params.get("classification").toString() : null;

        Map<String, String> matchContext = new HashMap<>();
        if (activityType != null) matchContext.put("activityType", activityType);
        if (classification != null) matchContext.put("classification", classification);

        List<Map<String, Object>> results = new ArrayList<>();
        for (KnowledgeCard card : builtinCards) {
            // 按category过滤
            if (category != null && (card.getCategory() == null || !category.equals(card.getCategory().getCode()))) {
                continue;
            }
            // 按scope匹配
            if (!matchContext.isEmpty() && !card.matches(matchContext)) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("cardId", card.getCardId());
            item.put("displayName", card.getDisplayName());
            item.put("category", card.getCategory() != null ? card.getCategory().getCode() : null);
            item.put("priority", card.getPriority());
            item.put("tags", card.getTags());
            results.add(item);
        }

        results.sort(Comparator.comparingInt(a -> (int) a.get("priority")));
        return ToolResult.success(Map.of("cards", results, "total", results.size()));
    }

    /** detail模式 — 读取指定卡片的完整知识内容 */
    private ToolResult executeDetail(Map<String, Object> params) {
        String cardId = params.get("cardId") != null ? params.get("cardId").toString() : null;
        if (cardId == null || cardId.isEmpty()) {
            return ToolResult.error("detail模式需要cardId参数");
        }

        KnowledgeCard card = builtinCards.stream()
            .filter(c -> cardId.equals(c.getCardId()))
            .findFirst()
            .orElse(null);

        if (card == null) {
            return ToolResult.error("知识卡片不存在: " + cardId);
        }

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("cardId", card.getCardId());
        detail.put("displayName", card.getDisplayName());
        detail.put("category", card.getCategory() != null ? card.getCategory().getCode() : null);
        detail.put("contentMd", card.getContentMd());
        detail.put("recommendedProperties", card.getRecommendedProperties());
        detail.put("recommendedConfig", card.getRecommendedConfig());
        detail.put("fillableFieldPaths", card.getFillableFieldPaths());
        detail.put("tags", card.getTags());
        return ToolResult.success(detail);
    }

    /** fill模式 — 读取指定卡片的推荐属性值 */
    private ToolResult executeFill(Map<String, Object> params) {
        String cardId = params.get("cardId") != null ? params.get("cardId").toString() : null;
        if (cardId == null || cardId.isEmpty()) {
            return ToolResult.error("fill模式需要cardId参数");
        }

        KnowledgeCard card = builtinCards.stream()
            .filter(c -> cardId.equals(c.getCardId()))
            .findFirst()
            .orElse(null);

        if (card == null) {
            return ToolResult.error("知识卡片不存在: " + cardId);
        }

        Map<String, Object> fillData = new LinkedHashMap<>();
        fillData.put("cardId", card.getCardId());
        fillData.put("recommendedProperties", card.getRecommendedProperties());
        fillData.put("recommendedConfig", card.getRecommendedConfig());
        fillData.put("fillableFieldPaths", card.getFillableFieldPaths());
        return ToolResult.success(fillData);
    }

    // ★ KB-2(2026-09-11): 原 14 张硬编码卡片已删除 —— 卡片由权威源（DB 表 + VFS 快照）经
    //   KnowledgeCardProvider 提供，无实现时回落 classpath 缓存种子。本类不再持有"第二真源"。
}
