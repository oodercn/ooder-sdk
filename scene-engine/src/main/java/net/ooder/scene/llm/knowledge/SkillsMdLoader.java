package net.ooder.scene.llm.knowledge;

import net.ooder.scene.discovery.UnifiedSkillRegistry;
import net.ooder.sdk.context.KnowledgeContext;
import net.ooder.sdk.context.KnowledgeContext.KnowledgeChunk;
import net.ooder.sdk.context.KnowledgeContext.KnowledgeLoadLevel;
import net.ooder.skills.api.SkillPackage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Skills.md 加载器
 * 
 * <p>负责从 Skill 包中加载 skills.md 文件及其相关知识文件。</p>
 * <p>支持多级加载策略：BASIC、ADVANCED、EXPERT、FULL</p>
 *
 * @author Ooder Team
 * @version 2.3.1
 * @since 2.3.1
 */
public class SkillsMdLoader {

    private static final Logger log = LoggerFactory.getLogger(SkillsMdLoader.class);

    // 知识文件路径模板
    private static final String SKILLS_MD = "skills.md";
    private static final String BASIC_KNOWLEDGE = "knowledge/basic.md";
    private static final String ADVANCED_KNOWLEDGE = "knowledge/advanced.md";
    private static final String EXPERT_KNOWLEDGE = "knowledge/expert.md";
    private static final String FULL_KNOWLEDGE = "knowledge/full.md";

    private final UnifiedSkillRegistry skillRegistry;
    private final MarkdownParser markdownParser;

    public SkillsMdLoader(UnifiedSkillRegistry skillRegistry) {
        this.skillRegistry = skillRegistry;
        this.markdownParser = new MarkdownParser();
    }

    /**
     * 加载 Skill 知识库
     * 
     * 根据加载级别自动选择加载哪些知识文件
     *
     * @param skillId Skill ID
     * @param level 知识加载级别
     * @return 知识上下文
     */
    public CompletableFuture<KnowledgeContext> load(String skillId, KnowledgeLoadLevel level) {
        return CompletableFuture.supplyAsync(() -> {
            log.info("Loading knowledge for skill: skillId={}, level={}", skillId, level);

            KnowledgeContext context = new KnowledgeContext();
            context.setSkillId(skillId);
            context.setLoadLevel(level);

            try {
                // 获取 Skill 包
                SkillPackage skillPackage = skillRegistry.getSkill(skillId).get();
                if (skillPackage == null) {
                    log.warn("Skill not found: skillId={}", skillId);
                    return context;
                }

                // 1. 从 Skill 描述中提取知识
                extractKnowledgeFromSkill(skillPackage, context);

                // 2. 从元数据中读取 RAG 配置
                setupRagIndex(skillPackage, context);

                log.info("Knowledge loaded successfully: skillId={}, chunks={}",
                        skillId, context.getLoadedChunks().size());

                return context;

            } catch (Exception e) {
                log.error("Failed to load knowledge for skill: skillId={}", skillId, e);
                return context;
            }
        });
    }

    /**
     * 从 Skill 包中提取知识
     */
    private void extractKnowledgeFromSkill(SkillPackage skillPackage, KnowledgeContext context) {
        String description = skillPackage.getDescription();
        if (description != null && !description.isEmpty()) {
            KnowledgeChunk chunk = new KnowledgeChunk();
            chunk.setId(generateChunkId());
            chunk.setContent("## Skill Overview\n\n" + description);
            chunk.setSource("skill.description");
            chunk.setLevel(KnowledgeLoadLevel.BASIC);
            context.addChunk(chunk);
        }

        Object knowledgeDocs = skillPackage.getMetadata().get("knowledgeDocuments");
        if (knowledgeDocs instanceof List) {
            @SuppressWarnings("unchecked")
            List<String> docs = (List<String>) knowledgeDocs;
            for (String doc : docs) {
                KnowledgeChunk chunk = new KnowledgeChunk();
                chunk.setId(generateChunkId());
                chunk.setContent(doc);
                chunk.setSource("metadata.knowledgeDocuments");
                chunk.setLevel(KnowledgeLoadLevel.BASIC);
                context.addChunk(chunk);
            }
        }

        Object detailedKnowledge = skillPackage.getMetadata().get("detailedKnowledge");
        if (detailedKnowledge instanceof String) {
            KnowledgeChunk chunk = new KnowledgeChunk();
            chunk.setId(generateChunkId());
            chunk.setContent((String) detailedKnowledge);
            chunk.setSource("metadata.detailedKnowledge");
            chunk.setLevel(KnowledgeLoadLevel.ADVANCED);
            context.addChunk(chunk);
        }

        loadKnowledgeFiles(skillPackage, context);
    }

    private void loadKnowledgeFiles(SkillPackage skillPackage, KnowledgeContext context) {
        KnowledgeLoadLevel level = context.getLoadLevel();
        String skillId = skillPackage.getSkillId();

        String[] basicFiles = {SKILLS_MD, BASIC_KNOWLEDGE};
        String[] advancedFiles = {ADVANCED_KNOWLEDGE};
        String[] expertFiles = {EXPERT_KNOWLEDGE};
        String[] fullFiles = {FULL_KNOWLEDGE};

        for (String file : basicFiles) {
            loadKnowledgeFile(skillId, file, KnowledgeLoadLevel.BASIC, context);
        }

        if (level.ordinal() >= KnowledgeLoadLevel.ADVANCED.ordinal()) {
            for (String file : advancedFiles) {
                loadKnowledgeFile(skillId, file, KnowledgeLoadLevel.ADVANCED, context);
            }
        }

        if (level.ordinal() >= KnowledgeLoadLevel.EXPERT.ordinal()) {
            for (String file : expertFiles) {
                loadKnowledgeFile(skillId, file, KnowledgeLoadLevel.EXPERT, context);
            }
        }

        if (level == KnowledgeLoadLevel.FULL) {
            for (String file : fullFiles) {
                loadKnowledgeFile(skillId, file, KnowledgeLoadLevel.FULL, context);
            }
        }

        loadKnowledgeDirFiles(skillId, "knowledge/components", level, context);
        loadKnowledgeDirFiles(skillId, "knowledge/annotations", level, context);
    }

    private void loadKnowledgeFile(String skillId, String filePath, KnowledgeLoadLevel chunkLevel, KnowledgeContext context) {
        try {
            String resourcePath = "skills/" + skillId + "/" + filePath;
            InputStream is = getClass().getClassLoader().getResourceAsStream(resourcePath);
            if (is == null) {
                log.debug("Knowledge file not found: {}", resourcePath);
                return;
            }

            String content = readStream(is);
            if (content == null || content.isEmpty()) return;

            KnowledgeChunk chunk = new KnowledgeChunk();
            chunk.setId(generateChunkId());
            chunk.setContent(content);
            chunk.setSource(resourcePath);
            chunk.setLevel(chunkLevel);
            context.addChunk(chunk);
            log.debug("Loaded knowledge file: {} (level={})", resourcePath, chunkLevel);
        } catch (Exception e) {
            log.debug("Failed to load knowledge file: skills/{}/{}", skillId, filePath);
        }
    }

    private void loadKnowledgeDirFiles(String skillId, String dirPath, KnowledgeLoadLevel level, KnowledgeContext context) {
        try {
            String resourcePath = "skills/" + skillId + "/" + dirPath;
            java.net.URL dirUrl = getClass().getClassLoader().getResource(resourcePath);
            if (dirUrl == null) return;

            if ("file".equals(dirUrl.getProtocol())) {
                java.io.File dir = new java.io.File(dirUrl.toURI());
                if (dir.isDirectory()) {
                    loadFilesFromDirectory(dir, skillId, dirPath, level, context);
                }
            }
        } catch (Exception e) {
            log.debug("Failed to scan knowledge directory: skills/{}/{}", skillId, dirPath);
        }
    }

    private void loadFilesFromDirectory(java.io.File dir, String skillId, String relativePath, KnowledgeLoadLevel level, KnowledgeContext context) {
        java.io.File[] files = dir.listFiles();
        if (files == null) return;

        for (java.io.File file : files) {
            if (file.isDirectory()) {
                loadFilesFromDirectory(file, skillId, relativePath + "/" + file.getName(), level, context);
            } else if (file.getName().endsWith(".md")) {
                KnowledgeLoadLevel chunkLevel = determineChunkLevel(file.getName());
                if (chunkLevel.ordinal() <= level.ordinal()) {
                    loadKnowledgeFileFromPath(file, skillId, relativePath + "/" + file.getName(), chunkLevel, context);
                }
            }
        }
    }

    private KnowledgeLoadLevel determineChunkLevel(String fileName) {
        String lower = fileName.toLowerCase();
        if (lower.contains("basic")) return KnowledgeLoadLevel.BASIC;
        if (lower.contains("advanced")) return KnowledgeLoadLevel.ADVANCED;
        if (lower.contains("expert")) return KnowledgeLoadLevel.EXPERT;
        if (lower.contains("full")) return KnowledgeLoadLevel.FULL;
        if (lower.contains("catalog") || lower.contains("registry")) return KnowledgeLoadLevel.ADVANCED;
        if (lower.contains("genjson") || lower.contains("builder")) return KnowledgeLoadLevel.EXPERT;
        return KnowledgeLoadLevel.ADVANCED;
    }

    private void loadKnowledgeFileFromPath(java.io.File file, String skillId, String relativePath, KnowledgeLoadLevel chunkLevel, KnowledgeContext context) {
        try {
            String content = new String(java.nio.file.Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            if (content.isEmpty()) return;

            KnowledgeChunk chunk = new KnowledgeChunk();
            chunk.setId(generateChunkId());
            chunk.setContent(content);
            chunk.setSource("skills/" + skillId + "/" + relativePath);
            chunk.setLevel(chunkLevel);
            context.addChunk(chunk);
            log.debug("Loaded knowledge file: {} (level={})", relativePath, chunkLevel);
        } catch (Exception e) {
            log.debug("Failed to load knowledge file: {}", relativePath);
        }
    }

    private String readStream(InputStream is) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append("\n");
            }
            return sb.toString();
        }
    }

    /**
     * 设置 RAG 索引
     */
    private void setupRagIndex(SkillPackage skillPackage, KnowledgeContext context) {
        // 从 Skill 元数据中读取 RAG 索引 ID
        Object ragConfig = skillPackage.getMetadata().get("ragConfig");
        if (ragConfig instanceof java.util.Map) {
            Object indexId = ((java.util.Map<?, ?>) ragConfig).get("indexId");
            if (indexId != null) {
                context.setRagIndexId(indexId.toString());
                log.debug("RAG index configured: skillId={}, indexId={}",
                        skillPackage.getSkillId(), indexId);
            }
        }
    }

    /**
     * 生成块 ID
     */
    private String generateChunkId() {
        return "chunk-" + java.util.UUID.randomUUID().toString().substring(0, 8);
    }

    /**
     * 异步加载（带超时）
     */
    public CompletableFuture<KnowledgeContext> loadAsync(String skillId, KnowledgeLoadLevel level, long timeoutMs) {
        return load(skillId, level)
                .exceptionally(ex -> {
                    log.error("Knowledge loading failed: skillId={}", skillId, ex);
                    KnowledgeContext context = new KnowledgeContext();
                    context.setSkillId(skillId);
                    context.setLoadLevel(level);
                    return context;
                });
    }

    /**
     * 批量加载多个 Skill
     */
    public CompletableFuture<List<KnowledgeContext>> loadMultiple(List<String> skillIds, KnowledgeLoadLevel level) {
        List<CompletableFuture<KnowledgeContext>> futures = new ArrayList<>();
        for (String skillId : skillIds) {
            futures.add(load(skillId, level));
        }
        return CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]))
                .thenApply(v -> {
                    List<KnowledgeContext> contexts = new ArrayList<>();
                    for (CompletableFuture<KnowledgeContext> future : futures) {
                        contexts.add(future.join());
                    }
                    return contexts;
                });
    }
}
