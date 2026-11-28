package net.ooder.scene.skill.knowledge;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.skill.knowledge.KnowledgeBaseApi;
import net.ooder.scene.skill.knowledge.KnowledgeBase;
import net.ooder.scene.skill.knowledge.KnowledgeBaseCreateRequest;
import net.ooder.scene.skill.knowledge.Document;
import net.ooder.scene.skill.knowledge.DocumentCreateRequest;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * 知识分类技能 — knowledge_init_pipeline 第3步
 * 功能：将上传的文档按分类归入对应知识库，若知识库不存在则自动创建
 * 解耦：输入分类+解析结果 → 输出kbId+docId → 依赖KnowledgeBaseApi
 */
@Component
public class KnowledgeClassifySkill extends NlpSkillAdapter {

    @Override
    public String getSkillId() { return "knowledge_classify"; }

    private static final Logger log = LoggerFactory.getLogger(KnowledgeClassifySkill.class);

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private KnowledgeBaseApi knowledgeBaseApi;

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        Map<String, Object> extensions = ctx.getExtensions();

        String category = String.valueOf(extensions.getOrDefault("selectedCategory", "general"));
        String ownerId = String.valueOf(extensions.getOrDefault("ownerId", "default"));
        String parsedContent = String.valueOf(extensions.getOrDefault("parsedContent", ""));
        String sourceFile = String.valueOf(extensions.getOrDefault("sourceFile", ""));

        log.info("[KnowledgeClassify] 开始分类: category={}, sourceFile={}", category, sourceFile);

        try {
            String kbId = findOrCreateKnowledgeBase(category, ownerId);
            String docId = addDocumentToKb(kbId, parsedContent, sourceFile, category);

            extensions.put("kbId", kbId);
            extensions.put("docId", docId);
            extensions.put("classified", true);
            log.info("[KnowledgeClassify] ★ 分类完成: kbId={}, docId={}", kbId, docId);

        } catch (Exception e) {
            log.error("[KnowledgeClassify] 分类失败: {}", e.getMessage(), e);
            extensions.put("classified", false);
            extensions.put("classifyError", e.getMessage());
        }

        return success();
    }

    private String findOrCreateKnowledgeBase(String category, String ownerId) {
        if (knowledgeBaseApi == null) return "kb-local-" + category;

        List<KnowledgeBase> existingKbs = knowledgeBaseApi.list(ownerId);
        if (existingKbs != null) {
            for (KnowledgeBase kb : existingKbs) {
                if (category.equals(kb.getName())) {
                    return kb.getKbId();
                }
            }
        }

        KnowledgeBaseCreateRequest createReq = new KnowledgeBaseCreateRequest();
        createReq.setName(category);
        createReq.setOwnerId(ownerId);
        createReq.setDescription("知识库分类: " + category);
        KnowledgeBase newKb = knowledgeBaseApi.create(createReq);
        log.info("[KnowledgeClassify] ★ 创建新知识库: kbId={}", newKb.getKbId());
        return newKb.getKbId();
    }

    private String addDocumentToKb(String kbId, String content, String sourceFile, String category) {
        if (knowledgeBaseApi == null || kbId.startsWith("kb-local-") || content.isEmpty()) return "";

        DocumentCreateRequest docReq = new DocumentCreateRequest();
        docReq.setTitle(sourceFile.isEmpty() ? category + "_doc" : sourceFile);
        docReq.setContent(content);
        docReq.setSource(sourceFile);
        docReq.setType("knowledge");

        Document doc = knowledgeBaseApi.addDocument(kbId, docReq);
        return doc != null ? doc.getDocId() : "";
    }
}
