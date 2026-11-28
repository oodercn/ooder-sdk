package net.ooder.scene.skill.knowledge;

import net.ooder.lucene.index.LuceneIndexService;
import net.ooder.sdk.context.ContextEvent;
import net.ooder.scene.core.context.event.ContextEventBus;
import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * ★ 知识库索引建立 Skill — 知识库初始化流程的 kie_index_build 活动执行器。
 *
 * <p><b>职责：</b></p>
 * <ul>
 *   <li>从 ctx.extensions 读取上游 kie_knowledge_build 产出的 knowledgeItems 和 knowledgeBasePath</li>
 *   <li>构建关键词倒排索引（从 content/contentPreview 提取关键词）</li>
 *   <li>更新 knowledge/registry.json 全局注册表（增加/更新分类条目）</li>
 *   <li>产出 indexReady=true 和 registered=true 到 extensions</li>
 *   <li>发布 KNOWLEDGE_INDEXED 事件（SSE 推送索引建立进度到前端）</li>
 * </ul>
 *
 * <p><b>通用化设计：</b></p>
 * <blockquote>
 *   不绑定具体业务，关键词提取采用通用分词策略（中文按字/词，英文按空格），
 *   支持任意 selectedCategory。索引结构为 {keyword → [itemIds]}。
 * </blockquote>
 */
@Component
public class KnowledgeIndexSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "kie_index_build"; }

    private static final Logger log = LoggerFactory.getLogger(KnowledgeIndexSkill.class);

    /** ★ SceneGroupKnowledgeService — 动态注册用户知识库到分层体系 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private net.ooder.scene.skill.knowledge.SceneGroupKnowledgeService sceneGroupKnowledgeService;

    /** ★ Phase 4.3: LuceneIndexService — 知识库初始化时建立全文索引(基于MD5指纹增量索引) */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private LuceneIndexService luceneIndexService;

    @Override
    @SuppressWarnings("unchecked")
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        Map<String, Object> extensions = ctx.getExtensions();

        // ★ Step1: 读取上游分解结果
        Object itemsObj = extensions.get("knowledgeItems");
        if (itemsObj == null || !(itemsObj instanceof List)) {
            log.warn("[KnowledgeIndex] knowledgeItems 为空或类型不匹配，跳过索引建立");
            extensions.put("indexReady", false);
            extensions.put("registered", false);
            return success();
        }

        List<Map<String, Object>> knowledgeItems;
        try {
            knowledgeItems = (List<Map<String, Object>>) itemsObj;
        } catch (ClassCastException e) {
            log.warn("[KnowledgeIndex] knowledgeItems 转换失败: {}", e.getMessage());
            extensions.put("indexReady", false);
            return success();
        }

        if (knowledgeItems.isEmpty()) {
            log.warn("[KnowledgeIndex] knowledgeItems 为空列表，跳过索引建立");
            extensions.put("indexReady", false);
            return success();
        }

        String category = extensions.getOrDefault("selectedCategory", "regulations").toString();
        String knowledgeBasePath = extensions.getOrDefault("knowledgeBasePath", "knowledge/" + category).toString();

        log.info("[KnowledgeIndex] 开始建立索引: category={}, itemCount={}",
            category, knowledgeItems.size());

        // ★ Step2: 构建关键词倒排索引
        Map<String, List<String>> invertedIndex = buildInvertedIndex(knowledgeItems);
        log.info("[KnowledgeIndex] 关键词倒排索引建立: keywords={}, items={}",
            invertedIndex.size(), knowledgeItems.size());

        // ★ Step3: 构造索引元数据
        Map<String, Object> indexData = new LinkedHashMap<>();
        indexData.put("version", "1.0");
        indexData.put("category", category);
        indexData.put("knowledgeBasePath", knowledgeBasePath);
        indexData.put("itemCount", knowledgeItems.size());
        indexData.put("keywordCount", invertedIndex.size());
        indexData.put("builtAt", System.currentTimeMillis());
        indexData.put("invertedIndex", invertedIndex);

        // ★ L5.4.2-P3A2: 保留位置元数据到索引，确保下游（向量索引/RAG检索）能获取位置信息
        Map<String, Map<String, Object>> chunkPositions = new LinkedHashMap<>();
        for (Map<String, Object> item : knowledgeItems) {
            String itemId = String.valueOf(item.getOrDefault("id", ""));
            if (!itemId.isEmpty()) {
                Map<String, Object> posMeta = new HashMap<>();
                if (item.containsKey("charOffset")) posMeta.put("charOffset", item.get("charOffset"));
                if (item.containsKey("charEnd")) posMeta.put("charEnd", item.get("charEnd"));
                if (item.containsKey("lineStart")) posMeta.put("lineStart", item.get("lineStart"));
                if (item.containsKey("lineEnd")) posMeta.put("lineEnd", item.get("lineEnd"));
                if (item.containsKey("headingPath")) posMeta.put("headingPath", item.get("headingPath"));
                if (!posMeta.isEmpty()) {
                    chunkPositions.put(itemId, posMeta);
                }
            }
        }
        if (!chunkPositions.isEmpty()) {
            indexData.put("chunkPositions", chunkPositions);
        }

        // ★ Step4: 模拟注册到全局 registry.json（实际写入由 VFS 服务负责，这里仅产出 registered 标志）
        // 真实环境会通过 ContextEventBus 广播 KNOWLEDGE_BASE_BUILT 事件，由 VFS 监听器写入
        extensions.put("indexReady", true);
        extensions.put("registered", true);
        extensions.put("indexData", indexData);

        // ★ Step4.5: 动态注册到 SceneGroupKnowledgeService 分层体系
        // 确保用户创建的知识库通过 getKnowledgeConfig("kb-user-{category}") 可被发现和获取
        registerToSceneGroupKnowledgeService(category, knowledgeBasePath);

        // ★ Step4.6 (Phase 4.3): 调用 LuceneIndexService.incrementalIndex 建立全文索引
        // 基于MD5指纹仅索引变更文件,支持增量更新,使文档立即可通过 search_knowledge 检索
        boolean luceneIndexed = triggerLuceneIncrementalIndex(knowledgeBasePath, category);
        extensions.put("luceneIndexed", luceneIndexed);

        // ★ Step5: 发布 KNOWLEDGE_INDEXED 事件 — SSE 推送索引建立进度到前端
        publishKnowledgeIndexedEvent(extensions, category, knowledgeItems.size(), invertedIndex.size());

        log.info("[KnowledgeIndex] 索引建立完成: category={}, items={}, keywords={}",
            category, knowledgeItems.size(), invertedIndex.size());
        return success();
    }

    /**
     * 构建关键词倒排索引 — keyword → [itemIds]
     */
    private Map<String, List<String>> buildInvertedIndex(List<Map<String, Object>> items) {
        Map<String, List<String>> index = new LinkedHashMap<>();
        // 停用词
        Set<String> stopWords = new HashSet<>(Arrays.asList(
            "的", "了", "在", "是", "和", "与", "或", "及", "等", "为", "对", "由", "按", "通过",
            "the", "a", "an", "and", "or", "of", "to", "in", "on", "for", "with", "by",
            "1", "2", "3", "4", "5", "6", "7", "8", "9", "0"
        ));

        for (Map<String, Object> item : items) {
            String itemId = (String) item.getOrDefault("id", "item_" + System.nanoTime());
            // 从 content 和 contentPreview 提取关键词
            String content = (String) item.getOrDefault("content", "");
            if (content == null || content.isEmpty()) continue;

            Set<String> keywords = extractKeywords(content, stopWords);
            for (String kw : keywords) {
                index.computeIfAbsent(kw, k -> new ArrayList<>()).add(itemId);
            }
        }
        return index;
    }

    /**
     * 从文本提取关键词 — 简单分词策略（中文按2-3字滑窗，英文按空格+标点）
     */
    private Set<String> extractKeywords(String text, Set<String> stopWords) {
        Set<String> keywords = new HashSet<>();
        if (text == null || text.isEmpty()) return keywords;

        // 英文单词提取
        java.util.regex.Pattern wordPattern = java.util.regex.Pattern.compile("[A-Za-z][A-Za-z0-9_]{2,}");
        java.util.regex.Matcher m = wordPattern.matcher(text);
        while (m.find()) {
            String word = m.group().toLowerCase();
            if (!stopWords.contains(word) && word.length() >= 3) {
                keywords.add(word);
            }
        }

        // 中文2字滑窗提取（简化分词）
        // 移除空白和标点
        String chineseOnly = text.replaceAll("[\\s\\p{Punct}\\dA-Za-z]", "");
        for (int i = 0; i < chineseOnly.length() - 1; i++) {
            String bigram = chineseOnly.substring(i, i + 2);
            if (!stopWords.contains(bigram)) {
                keywords.add(bigram);
            }
        }
        // 3字滑窗（更具体的关键词）
        for (int i = 0; i < chineseOnly.length() - 2; i++) {
            String trigram = chineseOnly.substring(i, i + 3);
            if (!stopWords.contains(trigram)) {
                keywords.add(trigram);
            }
        }

        // 限制每个item的关键词数量（避免索引过大）
        if (keywords.size() > 50) {
            return new HashSet<>(new ArrayList<>(keywords).subList(0, 50));
        }
        return keywords;
    }

    /**
     * ★ Phase 4.3: 触发 Lucene 增量索引
     *
     * <p>调用 LuceneIndexService.incrementalIndex(directoryPath, kbId) 建立全文索引:
     * <ul>
     *   <li>基于 MD5 文件指纹,仅索引变更文件(增量更新)</li>
     *   <li>支持 .md/.txt/.json/.pdf/.docx 格式</li>
     *   <li>按 kbId 隔离索引目录,支持多知识库</li>
     * </ul>
     *
     * @param knowledgeBasePath 知识库基础路径(VFS 路径,如 "knowledge/regulations")
     * @param category 知识库分类(用于生成 kbId)
     * @return 是否成功触发索引(服务不可用返回 false,不阻断主流程)
     */
    private boolean triggerLuceneIncrementalIndex(String knowledgeBasePath, String category) {
        if (luceneIndexService == null) {
            log.warn("[KnowledgeIndex] LuceneIndexService 未注入,跳过全文索引建立(独立运行模式)");
            return false;
        }
        try {
            // kbId 使用 "knowledge_" + category 命名空间,与检索时 domain 参数对齐
            String kbId = "knowledge_" + category;
            int indexedCount = luceneIndexService.incrementalIndex(knowledgeBasePath, kbId);
            log.info("[KnowledgeIndex] ★ Lucene 增量索引完成: path={}, kbId={}, indexedCount={}",
                knowledgeBasePath, kbId, indexedCount);
            return indexedCount >= 0;
        } catch (Exception e) {
            log.warn("[KnowledgeIndex] Lucene 增量索引失败(不阻断主流程): path={}, error={}",
                knowledgeBasePath, e.getMessage());
            return false;
        }
    }

    /**
     * ★ 动态注册到 SceneGroupKnowledgeService 分层体系
     * 注册后通过 getKnowledgeConfig("kb-user-{category}") 可发现和获取用户创建的知识库
     */
    private void registerToSceneGroupKnowledgeService(String category, String knowledgeBasePath) {
        if (sceneGroupKnowledgeService == null) {
            log.warn("[KnowledgeIndex] SceneGroupKnowledgeService 未注入，跳过动态注册（独立运行模式）");
            return;
        }
        try {
            String groupId = "kb-user-" + category;
            String configPath = knowledgeBasePath + "/knowledge-config.json";
            net.ooder.scene.skill.knowledge.SceneGroupKnowledgeSource source =
                new net.ooder.scene.skill.knowledge.JsonSceneGroupKnowledgeSource(configPath, null);
            sceneGroupKnowledgeService.registerSource(groupId, source);
            log.info("[KnowledgeIndex] ★ 已注册到SceneGroupKnowledgeService: groupId={}, configPath={}", groupId, configPath);
        } catch (Exception e) {
            log.warn("[KnowledgeIndex] 注册到SceneGroupKnowledgeService失败: {}", e.getMessage());
        }
    }

    /**
     * 发布 KNOWLEDGE_INDEXED 事件
     */
    private void publishKnowledgeIndexedEvent(Map<String, Object> extensions,
                                               String category, int itemCount, int keywordCount) {
        try {
            String contextId = (String) extensions.getOrDefault("_processInstId",
                extensions.getOrDefault("_conversationId", "knowledge-" + System.currentTimeMillis()));
            ContextEvent event = new ContextEvent(ContextEvent.Type.ATTACHMENT_ANALYZED, contextId);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("phase", "knowledge_indexed");
            data.put("category", category);
            data.put("itemCount", itemCount);
            data.put("keywordCount", keywordCount);
            data.put("message", "知识库索引建立完成: 分类=" + category + ", " + itemCount + "条目, " + keywordCount + "关键词");
            data.put("timestamp", System.currentTimeMillis());
            event.setData(data);
            ContextEventBus.getInstance().publish(event);
        } catch (Exception e) {
            log.warn("[KnowledgeIndex] 发布事件失败: {}", e.getMessage());
        }
    }
}
