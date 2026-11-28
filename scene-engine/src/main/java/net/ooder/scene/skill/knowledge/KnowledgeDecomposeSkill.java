package net.ooder.scene.skill.knowledge;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.skill.knowledge.KnowledgeBaseApi;
import net.ooder.scene.skill.knowledge.Document;
import net.ooder.scene.skill.knowledge.DocumentChunker;
import net.ooder.scene.skill.vector.SceneEmbeddingService;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * 知识分解技能 — knowledge_init_pipeline 第4步
 * 功能：将文档分块(chunking) + 生成嵌入向量，为索引建立做准备
 * 解耦：输入kbId+docId → 输出chunkCount+embeddedCount → 依赖DocumentChunker+SceneEmbeddingService
 */
@Component
public class KnowledgeDecomposeSkill extends NlpSkillAdapter {

    @Override
    public String getSkillId() { return "knowledge_decompose"; }

    private static final Logger log = LoggerFactory.getLogger(KnowledgeDecomposeSkill.class);

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private KnowledgeBaseApi knowledgeBaseApi;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DocumentChunker documentChunker;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SceneEmbeddingService embeddingService;

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        Map<String, Object> extensions = ctx.getExtensions();

        String kbId = String.valueOf(extensions.getOrDefault("kbId", ""));
        String docId = String.valueOf(extensions.getOrDefault("docId", ""));
        int chunkSize = extensions.containsKey("chunkSize") ? ((Number) extensions.get("chunkSize")).intValue() : 500;
        int chunkOverlap = extensions.containsKey("chunkOverlap") ? ((Number) extensions.get("chunkOverlap")).intValue() : 50;

        log.info("[KnowledgeDecompose] 开始知识分解: kbId={}, docId={}", kbId, docId);

        try {
            // Step1: 获取文档内容
            String content = getDocumentContent(kbId, docId, extensions);

            if (content.isEmpty()) {
                extensions.put("decomposed", false);
                extensions.put("decomposeError", "文档内容为空");
                return success();
            }

            // Step2: 文档分块
            List<String> chunks = chunkContent(content, chunkSize, chunkOverlap);
            // ★ L5.4.2: 计算分块位置信息
            List<int[]> chunkPositions = computeChunkPositions(content, chunks, chunkOverlap);
            log.info("[KnowledgeDecompose] 分块完成: chunkCount={}", chunks.size());

            // Step3: 生成嵌入向量
            int embeddedCount = generateEmbeddings(chunks);

            // Step4: 将分块结果传递给下游(knowledge_index)
            List<Map<String, Object>> knowledgeItems = new ArrayList<>();
            for (int i = 0; i < chunks.size(); i++) {
                Map<String, Object> item = new HashMap<>();
                item.put("id", docId + "_chunk_" + i);
                item.put("content", chunks.get(i));
                item.put("chunkIndex", i);
                item.put("source", extensions.getOrDefault("sourceFile", ""));
                // ★ L5.4.2: 写入位置信息
                int[] pos = i < chunkPositions.size() ? chunkPositions.get(i) : new int[]{0, -1, 0, -1};
                item.put("charOffset", pos[0]);
                item.put("charEnd", pos[1]);
                item.put("lineStart", pos[2]);
                item.put("lineEnd", pos[3]);
                // ★ headingPath — 从content中提取标题路径
                item.put("headingPath", extractHeadingPath(content, pos[0]));
                knowledgeItems.add(item);
            }

            extensions.put("knowledgeItems", knowledgeItems);
            extensions.put("chunkCount", chunks.size());
            extensions.put("embeddedCount", embeddedCount);
            extensions.put("decomposed", true);
            log.info("[KnowledgeDecompose] ★ 分解完成: chunks={}, embedded={}", chunks.size(), embeddedCount);

        } catch (Exception e) {
            log.error("[KnowledgeDecompose] 分解失败: {}", e.getMessage(), e);
            extensions.put("decomposed", false);
            extensions.put("decomposeError", e.getMessage());
        }

        return success();
    }

    private String getDocumentContent(String kbId, String docId, Map<String, Object> extensions) {
        if (knowledgeBaseApi != null && !kbId.isEmpty() && !docId.isEmpty() && !kbId.startsWith("kb-local-")) {
            Document doc = knowledgeBaseApi.getDocument(kbId, docId);
            if (doc != null && doc.getContent() != null) return doc.getContent();
        }
        Object parsedContent = extensions.get("parsedContent");
        return parsedContent != null ? parsedContent.toString() : "";
    }

    private List<String> chunkContent(String content, int chunkSize, int chunkOverlap) {
        if (documentChunker != null) {
            return documentChunker.chunkText(content, chunkSize, chunkOverlap);
        }
        // 降级：简单固定大小分块
        List<String> chunks = new ArrayList<>();
        int start = 0;
        while (start < content.length()) {
            int end = Math.min(start + chunkSize, content.length());
            chunks.add(content.substring(start, end));
            start = end - chunkOverlap;
            if (start >= content.length()) break;
        }
        return chunks;
    }

    private int generateEmbeddings(List<String> chunks) {
        if (embeddingService == null) return 0;
        int count = 0;
        for (String chunk : chunks) {
            try {
                float[] embedding = embeddingService.embed(chunk);
                if (embedding != null && embedding.length > 0) count++;
            } catch (Exception e) {
                log.debug("[KnowledgeDecompose] 嵌入生成失败: {}", e.getMessage());
            }
        }
        return count;
    }

    // ══════════════════════════════════════════════════════════
    // ★ L5.4.2: 位置追踪计算方法
    // ══════════════════════════════════════════════════════════

    /**
     * ★ 计算每个分块在原文中的位置信息
     * @return List of [charOffset, charEnd, lineStart, lineEnd]
     */
    private List<int[]> computeChunkPositions(String content, List<String> chunks, int chunkOverlap) {
        List<int[]> positions = new ArrayList<>();
        if (content == null || content.isEmpty() || chunks == null || chunks.isEmpty()) {
            return positions;
        }
        // 构建字符→行号映射（1-based）
        int[] charToLine = buildCharToLineMap(content);
        int offset = 0;
        int prevOffset = -1;  // ★ P3-A3: 前进检测
        for (int i = 0; i < chunks.size(); i++) {
            String chunk = chunks.get(i);
            int chunkLen = chunk.length();
            int charStart = offset;
            int charEndIdx = Math.min(offset + chunkLen, content.length());
            int lineStart = charStart < charToLine.length ? charToLine[charStart] : 0;
            int lineEnd = (charEndIdx - 1) < charToLine.length && charEndIdx > 0 ? charToLine[charEndIdx - 1] : -1;
            positions.add(new int[]{charStart, charEndIdx, lineStart, lineEnd});
            // 对齐chunkContent的滑动窗口逻辑
            offset = charEndIdx - chunkOverlap;
            // ★ P3-A3: 大overlap边界保护 — 确保offset至少前进1字符，防止死循环
            if (offset <= prevOffset) {
                offset = prevOffset + Math.max(1, chunkLen / 2);
            }
            if (offset >= content.length()) break;
            prevOffset = charStart;
        }
        return positions;
    }

    /** ★ 构建charOffset→lineNumber映射（1-based） */
    private int[] buildCharToLineMap(String content) {
        int len = content.length();
        int[] map = new int[len];
        int line = 1;
        for (int i = 0; i < len; i++) {
            map[i] = line;
            if (content.charAt(i) == '\n') line++;
        }
        return map;
    }

    /** ★ 从content中提取charOffset位置的标题路径 */
    private String extractHeadingPath(String content, int charOffset) {
        if (content == null || content.isEmpty()) return "";
        // ★ charOffset=0时也应该提取标题（第一个chunk可能在标题下）
        // 回溯到charOffset位置所在的行首，然后向上查找最近的标题
        String[] lines = content.split("\n", -1);
        // 计算charOffset对应的行号
        int currentLine = 1;
        int pos = 0;
        for (int i = 0; i < lines.length && pos < charOffset; i++) {
            pos += lines[i].length() + 1; // +1 for \n
            currentLine = i + 2;
        }
        // 向上查找最近的标题行
        StringBuilder path = new StringBuilder();
        for (int i = Math.min(currentLine - 1, lines.length - 1); i >= 0; i--) {
            String line = lines[i].trim();
            if (line.startsWith("#")) {
                int level = 0;
                while (level < line.length() && line.charAt(level) == '#') level++;
                String title = line.substring(level).trim();
                if (path.length() > 0) {
                    path.insert(0, " > ");
                }
                path.insert(0, title);
                // 只保留最近的一级标题路径
                if (level == 1) break;
            }
        }
        return path.toString();
    }
}
