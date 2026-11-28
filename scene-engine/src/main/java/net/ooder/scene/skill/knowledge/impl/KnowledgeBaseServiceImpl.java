package net.ooder.scene.skill.knowledge.impl;

import net.ooder.scene.skill.knowledge.*;
import net.ooder.scene.skill.knowledge.persistence.KnowledgeRepository;
import net.ooder.scene.skill.vector.SceneEmbeddingService;
import net.ooder.scene.skill.vector.SearchResult;
import net.ooder.scene.skill.vector.VectorStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 知识库管理服务实现
 *
 * <p>提供知识库的完整生命周期管理。</p>
 *
 * <p>架构层次：知识增强层 - 知识库管理实现</p>
 *
 * @author ooder
 * @since 2.3
 */
public class KnowledgeBaseServiceImpl implements KnowledgeBaseService {
    
    private static final Logger log = LoggerFactory.getLogger(KnowledgeBaseServiceImpl.class);
    
    private final KnowledgeRepository repository;
    private final DocumentChunker chunker;
    private final SceneEmbeddingService embeddingService;
    private final VectorStore vectorStore;

    /** P0：关键词通道（BM25）。 */
    private final KnowledgeKeywordSearcher keywordSearcher;

    /** P0：RRF 融合参数（由 SceneEngineAutoConfiguration 注入，默认 0.6/0.4/60/20）。 */
    private float vectorWeight = 0.6f;
    private float keywordWeight = 0.4f;
    private int rrfK = 60;
    private int candidateTopK = 20;
    private boolean hybridEnabled = true;

    public KnowledgeBaseServiceImpl(KnowledgeRepository repository,
                                     DocumentChunker chunker, 
                                     SceneEmbeddingService embeddingService,
                                     VectorStore vectorStore) {
        this.repository = repository;
        this.chunker = chunker;
        this.embeddingService = embeddingService;
        this.vectorStore = vectorStore;
        this.keywordSearcher = chunker != null ? new KnowledgeKeywordSearcher(chunker) : null;
    }

    /**
     * P0：配置混合检索参数。
     *
     * @param vectorWeight  向量通道权重（默认 0.6）
     * @param keywordWeight 关键词通道权重（默认 0.4）
     * @param rrfK          RRF 平滑常数（默认 60）
     * @param candidateTopK 单通道候选数（默认 20）
     * @param hybridEnabled 是否启用混合检索（默认 true）
     */
    public void setHybridParams(float vectorWeight, float keywordWeight, int rrfK,
                                int candidateTopK, boolean hybridEnabled) {
        this.vectorWeight = Math.max(0f, vectorWeight);
        this.keywordWeight = Math.max(0f, keywordWeight);
        this.rrfK = Math.max(1, rrfK);
        this.candidateTopK = Math.max(1, candidateTopK);
        this.hybridEnabled = hybridEnabled;
    }

    /**
     * ★ 2026-09-26：Mock/开发嵌入下的相似度阈值放松值（{@code <=0} 表示不放松）。
     *
     * <p>背景（实测）：默认 {@code KnowledgeSearchRequest.threshold=0.7} 在真实嵌入模型下是合理的，
     * 但 {@code MockEmbeddingService}（维度 15 的占位实现）产出的余弦相似度只有
     * <b>0.03~0.05 量级</b> —— 于是"文档已正确索引、向量库有候选"仍必然被阈值全部滤掉，
     * 表现为**检索恒 0 命中**且全链路无任何日志（本层是最隐蔽的一层，前两层修好后才暴露）。</p>
     *
     * <p>处置：仅当嵌入服务为 Mock 实现时，把高于放松值的阈值降到放松值，并**WARN 一次**
     * 说明原因与配置项；生产真嵌入不受影响（可用 {@code ooder.knowledge.search.mock-threshold=-1} 关闭）。</p>
     *
     * <p>取值 0.01 的依据（实测）：Mock 相似度随 query 波动很大 —— 同一库同一天，
     * 「政策与法律法规 旅游法」最高 0.0516，而「检索 0 命中 阈值 索引」最高仅 0.0328。
     * 由于 Mock 嵌入**不具备语义排序能力**，阈值只应起"去掉完全无关的零重叠项"的作用，
     * 取 0.01（非零即保留）；取 0.05 会让不同 query 时好时坏，导致"必命中"断言不稳定。</p>
     */
    private float mockSearchThreshold = 0.01f;
    private volatile boolean mockThresholdWarned = false;

    /** 由 {@code SceneEngineAutoConfiguration} 注入（{@code ooder.knowledge.search.mock-threshold}）。 */
    public void setMockSearchThreshold(float mockSearchThreshold) {
        this.mockSearchThreshold = mockSearchThreshold;
    }

    public KnowledgeBaseServiceImpl(DocumentChunker chunker, 
                                     SceneEmbeddingService embeddingService,
                                     VectorStore vectorStore) {
        this(null, chunker, embeddingService, vectorStore);
    }
    
    // ========== 知识库管理 ==========
    
    @Override
    public KnowledgeBase create(KnowledgeBaseCreateRequest request) {
        log.info("Creating knowledge base: {}", request.getName());
        
        String kbId = generateId("kb");
        KnowledgeBase kb = new KnowledgeBase(kbId, request.getName(), request.getOwnerId());
        kb.setDescription(request.getDescription());
        kb.setVisibility(request.getVisibility() != null ? request.getVisibility() : KnowledgeBase.VISIBILITY_PRIVATE);
        kb.setEmbeddingModel(request.getEmbeddingModel());
        kb.setChunkSize(request.getChunkSize() > 0 ? request.getChunkSize() : 500);
        kb.setChunkOverlap(request.getChunkOverlap() > 0 ? request.getChunkOverlap() : 50);
        kb.setTags(request.getTags());
        kb.setMetadata(request.getMetadata());
        // ★ T1-3(2026-09-14)：分层与评测策略
        kb.setCategory(request.getCategory());
        kb.setTierKey(request.getTierKey());
        kb.setEvalPolicy(request.getEvalPolicy());
        
        if (repository != null) {
            repository.saveKnowledgeBase(kb);
            IndexStatus status = new IndexStatus(kbId);
            repository.saveIndexStatus(status);
            repository.savePermission(kbId, request.getOwnerId(), "admin");
        }
        
        log.info("Knowledge base created: {}", kbId);
        return kb;
    }
    
    @Override
    public boolean exists(String kbId) {
        if (repository != null) {
            return repository.existsKnowledgeBase(kbId);
        }
        return false;
    }
    
    @Override
    public KnowledgeBase get(String kbId) {
        if (repository != null) {
            return repository.findKnowledgeBaseById(kbId);
        }
        return null;
    }
    
    @Override
    public KnowledgeBase update(String kbId, KnowledgeBaseUpdateRequest request) {
        KnowledgeBase kb = get(kbId);
        if (kb == null) {
            throw new IllegalArgumentException("Knowledge base not found: " + kbId);
        }
        
        if (request.getName() != null) {
            kb.setName(request.getName());
        }
        if (request.getDescription() != null) {
            kb.setDescription(request.getDescription());
        }
        if (request.getVisibility() != null) {
            kb.setVisibility(request.getVisibility());
        }
        if (request.getChunkSize() != null) {
            kb.setChunkSize(request.getChunkSize());
        }
        if (request.getChunkOverlap() != null) {
            kb.setChunkOverlap(request.getChunkOverlap());
        }
        if (request.getTags() != null) {
            kb.setTags(request.getTags());
        }
        if (request.getMetadata() != null) {
            kb.setMetadata(request.getMetadata());
        }
        // ★ T1-3(2026-09-14)：分层与评测策略（null 表示不改）
        if (request.getCategory() != null) {
            kb.setCategory(request.getCategory());
        }
        if (request.getTierKey() != null) {
            kb.setTierKey(request.getTierKey());
        }
        if (request.getEvalPolicy() != null) {
            kb.setEvalPolicy(request.getEvalPolicy());
        }
        
        kb.setUpdatedAt(System.currentTimeMillis());
        
        if (repository != null) {
            repository.saveKnowledgeBase(kb);
        }
        
        log.info("Knowledge base updated: {}", kbId);
        return kb;
    }
    
    @Override
    public void delete(String kbId) {
        log.info("Deleting knowledge base: {}", kbId);
        
        if (repository != null) {
            repository.deleteDocumentsByKnowledgeBase(kbId);
            repository.deletePermissionsByKnowledgeBase(kbId);
            repository.deleteKnowledgeBase(kbId);
        }
        
        Map<String, Object> deleteFilter = new HashMap<>();
        deleteFilter.put("kbId", kbId);
        vectorStore.deleteByMetadata(deleteFilter);
        
        log.info("Knowledge base deleted: {}", kbId);
    }
    
    @Override
    public List<KnowledgeBase> listByOwner(String ownerId) {
        if (repository != null) {
            return repository.findKnowledgeBasesByOwner(ownerId);
        }
        return new ArrayList<>();
    }
    
    @Override
    public List<KnowledgeBase> listPublic() {
        if (repository != null) {
            return repository.findAllKnowledgeBases().stream()
                    .filter(KnowledgeBase::isPublic)
                    .collect(Collectors.toList());
        }
        return new ArrayList<>();
    }
    
    // ========== 文档管理 ==========
    
    @Override
    public Document addDocument(String kbId, DocumentCreateRequest request) {
        log.info("Adding document to knowledge base: {}", kbId);
        
        KnowledgeBase kb = get(kbId);
        if (kb == null) {
            throw new IllegalArgumentException("Knowledge base not found: " + kbId);
        }
        
        String docId = generateId("doc");
        Document doc = new Document(docId, kbId, request.getTitle(), request.getContent());
        doc.setSource(request.getSource());
        doc.setSourceUrl(request.getSourceUrl());
        doc.setFilePath(request.getFilePath());
        doc.setMimeType(request.getMimeType());
        doc.setFileSize(request.getFileSize());
        doc.setTags(request.getTags());
        doc.setMetadata(request.getMetadata());
        // ★ T1-2(2026-09-14)：候选发布链的分层与治理字段（null 时保持 Document 默认值）
        if (request.getCategory() != null) {
            doc.setCategory(request.getCategory());
        }
        if (request.getLineage() != null) {
            doc.setLineage(request.getLineage());
        }
        if (request.getCandidateId() != null) {
            doc.setCandidateId(request.getCandidateId());
        }
        if (request.getQualityScore() != null) {
            doc.setQualityScore(request.getQualityScore());
        }
        if (request.getVersion() != null && request.getVersion() > 0) {
            doc.setVersion(request.getVersion());
        }
        
        if (repository != null) {
            repository.saveDocument(doc);
            kb.incrementDocumentCount();
            // ★ 2026-09-26：`doc.getFileSize()` 在调用方未显式赋值时恒为 0 —— 实测线上 9 个库
            //   共 29 篇文档 `totalSize` 全为 0（`/api/v1/knowledge/stats`），统计因此失去意义。
            //   取不到 fileSize 就按内容字节数计，口径明确（不再是"看起来有库、实际 0 字节"）。
            kb.setTotalSize(kb.getTotalSize() + effectiveSize(doc));
            repository.saveKnowledgeBase(kb);
        }
        
        indexDocumentAsync(kb, doc);
        
        log.info("Document added: {}", docId);
        return doc;
    }
    
    @Override
    public List<Document> addDocuments(String kbId, List<DocumentCreateRequest> requests) {
        List<Document> docs = new ArrayList<>();
        for (DocumentCreateRequest request : requests) {
            docs.add(addDocument(kbId, request));
        }
        return docs;
    }
    
    @Override
    public Document getDocument(String kbId, String docId) {
        if (repository != null) {
            return repository.findDocumentById(kbId, docId);
        }
        return null;
    }
    
    @Override
    public void deleteDocument(String kbId, String docId) {
        log.info("Deleting document: {} from kb: {}", docId, kbId);
        
        Document doc = getDocument(kbId, docId);
        if (doc != null) {
            KnowledgeBase kb = get(kbId);
            if (kb != null) {
                kb.decrementDocumentCount();
                kb.setTotalSize(kb.getTotalSize() - doc.getFileSize());
                if (repository != null) {
                    repository.saveKnowledgeBase(kb);
                }
            }
            
            if (repository != null) {
                repository.deleteDocument(kbId, docId);
            }
            
            Map<String, Object> docFilter = new HashMap<>();
            docFilter.put("docId", docId);
            vectorStore.deleteByMetadata(docFilter);
        }
    }
    
    @Override
    public List<Document> listDocuments(String kbId) {
        if (repository != null) {
            return repository.findDocumentsByKnowledgeBase(kbId);
        }
        return new ArrayList<>();
    }
    
    @Override
    public List<KnowledgeSearchResult> search(String kbId, KnowledgeSearchRequest request) {
        log.debug("Searching knowledge base: {}", kbId);

        KnowledgeBase kb = get(kbId);
        if (kb == null) {
            throw new IllegalArgumentException("Knowledge base not found: " + kbId);
        }

        String searchType = request.getSearchType() == null ? "HYBRID"
                : request.getSearchType().trim().toUpperCase(Locale.ROOT);
        boolean keywordOnly = "KEYWORD".equals(searchType);
        boolean hybrid = hybridEnabled && !keywordOnly && !"SEMANTIC".equals(searchType) && !"VECTOR".equals(searchType);
        int candidateK = Math.max(request.getTopK(), candidateTopK);

        // ---------- 向量通道 ----------
        List<SearchResult> vectorResults = new ArrayList<>();
        float effectiveThreshold = request.getThreshold();
        int filteredByThreshold = 0;
        float topRawScore = 0f;
        if (!keywordOnly && embeddingService != null && vectorStore != null) {
            try {
                float[] queryVector = embeddingService.embed(request.getQuery());
                List<SearchResult> raw = vectorStore.search(queryVector, candidateK, buildFilters(request));
                if (raw != null) {
                    vectorResults = raw;
                }
            } catch (Exception e) {
                log.warn("[KB] 向量通道失败，降级为关键词检索: kbId={}, query={}, err={}",
                        kbId, request.getQuery(), e.getMessage());
            }

            // ★ 2026-09-26：阈值取"请求值"，但在 Mock 嵌入下按 mockSearchThreshold 放松（见字段注释）。
            if (isMockEmbedding() && mockSearchThreshold > 0 && effectiveThreshold > mockSearchThreshold) {
                if (!mockThresholdWarned) {
                    mockThresholdWarned = true;
                    log.warn("[KB] 检测到 Mock 嵌入服务：检索相似度阈值 {} → {}（Mock 相似度量纲仅 0.0x，"
                        + "不放松则必然 0 命中）。配置 ooder.knowledge.search.mock-threshold 可调整，-1 关闭放松。",
                        effectiveThreshold, mockSearchThreshold);
                }
                effectiveThreshold = mockSearchThreshold;
            }
            for (SearchResult vr : vectorResults) {
                if (vr == null) {
                    continue;
                }
                if (vr.getScore() > topRawScore) {
                    topRawScore = vr.getScore();
                }
                if (vr.getScore() < effectiveThreshold) {
                    filteredByThreshold++;
                }
            }
        }

        // ---------- 关键词通道（P0） ----------
        List<KnowledgeKeywordSearcher.Hit> keywordHits = new ArrayList<>();
        if ((hybrid || keywordOnly) && keywordSearcher != null) {
            try {
                keywordHits = keywordSearcher.search(listDocuments(kbId), kb, request.getQuery(), candidateK);
            } catch (Exception e) {
                log.warn("[KB] 关键词通道失败，仅返回向量结果: kbId={}, query={}, err={}",
                        kbId, request.getQuery(), e.getMessage());
            }
        }

        List<KnowledgeSearchResult> results;
        if (keywordOnly) {
            results = buildKeywordResults(kbId, keywordHits, request.getTopK());
        } else if (hybrid && !keywordHits.isEmpty()) {
            results = fuseByRrf(kb, kbId, vectorResults, effectiveThreshold, keywordHits, request.getTopK());
        } else {
            results = buildVectorResults(kb, kbId, vectorResults, effectiveThreshold, request.getTopK());
        }

        // ★ 2026-09-26：把"0 命中"的成因写进日志 —— 此前该函数无论因何返回空都只打一行 debug，
        //   导致线上"库里有文档、检索恒 0 命中"既无异常也无警告，只能靠人肉推断（见审计报告 §2）。
        if (results.isEmpty()) {
            if (filteredByThreshold > 0) {
                log.warn("[KB] 检索 0 命中，但向量库返回 {} 条候选且**全部低于阈值 {}**（最高原始分数 {}）"
                    + " —— 属阈值/嵌入量纲问题，不是「库里没内容」。kbId={}, query={}",
                    vectorResults.size(), effectiveThreshold, topRawScore, kbId, request.getQuery());
            } else {
                log.warn("[KB] 检索 0 命中且向量库无候选 —— 该知识库可能未完成索引，"
                    + "请查 GET /api/v1/knowledge/index/health（unindexed 计数）。kbId={}, query={}",
                    kbId, request.getQuery());
            }
        }

        log.debug("Search returned {} results (type={}, vector={}, keyword={})",
                results.size(), searchType, vectorResults.size(), keywordHits.size());
        return results;
    }

    /** 向量结果组装（保留原有阈值语义）。 */
    private List<KnowledgeSearchResult> buildVectorResults(KnowledgeBase kb, String kbId,
                                                           List<SearchResult> vectorResults,
                                                           float threshold, int topK) {
        List<KnowledgeSearchResult> results = new ArrayList<>();
        for (SearchResult vr : vectorResults) {
            if (vr == null || vr.getScore() < threshold || vr.getMetadata() == null) {
                continue;
            }
            String docId = (String) vr.getMetadata().get("docId");
            Document doc = getDocument(kbId, docId);
            if (doc != null) {
                KnowledgeSearchResult result = new KnowledgeSearchResult(doc, resolveVectorContent(kb, doc, vr), vr.getScore());
                result.setChunkId((String) vr.getMetadata().get("chunkId"));
                result.setSearchType("SEMANTIC");
                results.add(result);
                if (results.size() >= topK) {
                    break;
                }
            }
        }
        return results;
    }

    /** 关键词结果组装（BM25 分数直接作为排序分，便于调试）。 */
    private List<KnowledgeSearchResult> buildKeywordResults(String kbId,
                                                            List<KnowledgeKeywordSearcher.Hit> hits, int topK) {
        List<KnowledgeSearchResult> results = new ArrayList<>();
        for (KnowledgeKeywordSearcher.Hit hit : hits) {
            Document doc = getDocument(kbId, hit.getDocId());
            if (doc == null) {
                continue;
            }
            KnowledgeSearchResult result = new KnowledgeSearchResult(doc, hit.getContent(), (float) hit.getScore());
            result.setChunkId(hit.getChunkId());
            result.setSearchType("KEYWORD");
            results.add(result);
            if (results.size() >= topK) {
                break;
            }
        }
        return results;
    }

    /**
     * P0：加权 RRF 融合。
     *
     * <p>score = vectorWeight/(rrfK+rankVec) + keywordWeight/(rrfK+rankKw)，
     * 两通道各自以分块 (docId#chunkIndex) 为融合键。RRF 对分数量纲不敏感，
     * 适合 BM25 与 cosine 直接合并。</p>
     */
    private List<KnowledgeSearchResult> fuseByRrf(KnowledgeBase kb, String kbId,
                                                  List<SearchResult> vectorResults,
                                                  float threshold,
                                                  List<KnowledgeKeywordSearcher.Hit> keywordHits,
                                                  int topK) {
        Map<String, FusedCandidate> fused = new LinkedHashMap<>();
        int vRank = 0;
        for (SearchResult vr : vectorResults) {
            if (vr == null || vr.getScore() < threshold || vr.getMetadata() == null) {
                continue;
            }
            vRank++;
            String docId = (String) vr.getMetadata().get("docId");
            String key = fusionKey(docId, vr.getMetadata().get("chunkIndex"));
            FusedCandidate c = fused.computeIfAbsent(key, k -> new FusedCandidate(docId));
            c.vector = vr;
            c.vectorRank = vRank;
        }
        int kRank = 0;
        for (KnowledgeKeywordSearcher.Hit hit : keywordHits) {
            kRank++;
            String key = fusionKey(hit.getDocId(), hit.getChunkIndex());
            FusedCandidate c = fused.computeIfAbsent(key, k -> new FusedCandidate(hit.getDocId()));
            c.keyword = hit;
            c.keywordRank = kRank;
        }

        List<FusedCandidate> ranked = new ArrayList<>(fused.values());
        for (FusedCandidate c : ranked) {
            double score = 0.0;
            if (c.vectorRank > 0) {
                score += vectorWeight / (rrfK + c.vectorRank);
            }
            if (c.keywordRank > 0) {
                score += keywordWeight / (rrfK + c.keywordRank);
            }
            c.rrfScore = score;
        }
        ranked.sort((a, b) -> Double.compare(b.rrfScore, a.rrfScore));

        List<KnowledgeSearchResult> results = new ArrayList<>();
        for (FusedCandidate c : ranked) {
            Document doc = getDocument(kbId, c.docId);
            if (doc == null) {
                continue;
            }
            String content = c.keyword != null ? c.keyword.getContent()
                    : resolveVectorContent(kb, doc, c.vector);
            KnowledgeSearchResult result = new KnowledgeSearchResult(doc, content, (float) c.rrfScore);
            result.setChunkId(c.vector != null && c.vector.getMetadata() != null
                    ? (String) c.vector.getMetadata().get("chunkId")
                    : (c.keyword != null ? c.keyword.getChunkId() : null));
            result.setSearchType("HYBRID_RRF");
            results.add(result);
            if (results.size() >= topK) {
                break;
            }
        }
        return results;
    }

    /**
     * P0：补齐向量命中项的分块正文。
     *
     * <p>优先取向量库返回的 content（新索引已写入 metadata）；旧索引无正文时，
     * 用 chunkId/chunkIndex 回查同一分块，避免 RAG 注入拿到空内容。</p>
     */
    private String resolveVectorContent(KnowledgeBase kb, Document doc, SearchResult vr) {
        if (vr == null) {
            return null;
        }
        String content = vr.getContent();
        if (content != null && !content.trim().isEmpty()) {
            return content;
        }
        if (keywordSearcher == null || doc == null) {
            return content;
        }
        Map<String, Object> meta = vr.getMetadata();
        Object chunkId = meta != null ? meta.get("chunkId") : null;
        Object chunkIndex = meta != null ? meta.get("chunkIndex") : null;
        String resolved = keywordSearcher.contentOf(doc, kb,
                chunkId != null ? String.valueOf(chunkId) : vr.getId(), chunkIndex);
        return resolved != null ? resolved : content;
    }

    private static String fusionKey(String docId, Object chunkIndex) {
        return (docId == null ? "" : docId) + "#" + (chunkIndex == null ? "-1" : chunkIndex);
    }

    /** RRF 融合候选。 */
    private static final class FusedCandidate {
        private final String docId;
        private SearchResult vector;
        private KnowledgeKeywordSearcher.Hit keyword;
        private int vectorRank;
        private int keywordRank;
        private double rrfScore;

        private FusedCandidate(String docId) {
            this.docId = docId;
        }
    }

    /** ★ 2026-09-26：嵌入服务是否为 Mock/占位实现（决定是否放松阈值，见 {@link #mockSearchThreshold}）。 */
    private boolean isMockEmbedding() {
        if (embeddingService == null) {
            return false;
        }
        String n = embeddingService.getClass().getSimpleName().toLowerCase();
        return n.contains("mock") || n.contains("stub") || n.contains("fake") || n.contains("noop");
    }

    @Override
    public boolean incrementDocumentUsage(String kbId, String docId) {
        if (kbId == null || docId == null) {
            return false;
        }
        Document doc = getDocument(kbId, docId);
        if (doc == null) {
            log.warn("incrementDocumentUsage: 文档不存在 kbId={}, docId={}", kbId, docId);
            return false;
        }
        if (repository == null) {
            // 未启用持久化：不落盘，明确返回 false（避免调用方误以为已计费）
            return false;
        }
        doc.incrementUsage();
        repository.saveDocument(doc);
        return true;
    }

    @Override
    public boolean updateDocument(Document doc) {
        if (doc == null || doc.getDocId() == null || doc.getDocId().trim().isEmpty()) {
            log.warn("updateDocument: 文档或 docId 为空");
            return false;
        }
        if (repository == null) {
            // 未启用持久化：不落盘，明确返回 false（避免调用方误以为已生效）
            log.warn("updateDocument: 未启用持久化，忽略写入 docId={}", doc.getDocId());
            return false;
        }
        doc.setUpdatedAt(System.currentTimeMillis());
        repository.saveDocument(doc);
        return true;
    }
    
    // ========== 索引管理 ==========
    
    @Override
    public void rebuildIndex(String kbId) {
        log.info("Rebuilding index for knowledge base: {}", kbId);
        
        KnowledgeBase kb = get(kbId);
        if (kb == null) {
            throw new IllegalArgumentException("Knowledge base not found: " + kbId);
        }
        
        IndexStatus status = getIndexStatus(kbId);
        List<Document> docs = listDocuments(kbId);
        
        // ★ 2026-09-26：重建前按文档实体重算规模 —— 修复"库里有文档但 totalSize=0"的历史数据
        //   （调用方未赋 fileSize 时按内容字节计，口径见 effectiveSize）。
        long recomputedSize = 0L;
        for (Document d : docs) {
            recomputedSize += effectiveSize(d);
        }
        kb.setTotalSize(recomputedSize);
        kb.setDocumentCount(docs.size());

        status.start(docs.size(), recomputedSize);

        try {
            Map<String, Object> rebuildFilter = new HashMap<>();
            rebuildFilter.put("kbId", kbId);
            vectorStore.deleteByMetadata(rebuildFilter);
            
            int totalChunks = 0;
            int indexedDocs = 0;
            int failedDocs = 0;
            
            for (Document doc : docs) {
                doc.setStatus(Document.STATUS_PROCESSING);
                
                // ★ 2026-09-26：**逐篇隔离** —— 原实现把整个库的重建放在一个 try 里，
                //   任一文档分块/嵌入抛异常就整库失败（已索引的部分也拿不到状态）；
                //   改为单篇失败只记 failed 并继续，库级结果如实反映 failedDocuments。
                try {
                    List<DocumentChunk> chunks = indexDocument(kb, doc);
                    totalChunks += chunks.size();
                    doc.markIndexed(chunks.size());
                } catch (Exception one) {
                    failedDocs++;
                    doc.markFailed(one.getMessage());
                    log.warn("rebuildIndex: 单篇文档索引失败（继续其它文档） kb={}, doc={}, err={}",
                        kbId, doc.getDocId(), one.getMessage());
                }
                if (repository != null) {
                    repository.saveDocument(doc);
                }
                indexedDocs++;
                // ★ 修复：原实现第三个实参误传 totalChunks（该位语义是 failedDocuments），
                //   → 库级状态里 "失败数" 长期等于总块数，属必须纠正的错位。
                status.updateProgress(indexedDocs - failedDocs, totalChunks, failedDocs);
            }
            
            status.complete();
            if (failedDocs > 0) {
                status.setErrorMessage(failedDocs + " 篇文档索引失败（其余已成功），详见应用日志");
            }
            kb.setIndexStatus(IndexStatus.INDEXED);
            
            if (repository != null) {
                repository.saveIndexStatus(status);
                repository.saveKnowledgeBase(kb);
            }
            
            log.info("Index rebuilt for kb: {}, docs: {}, chunks: {}, failed: {}",
                kbId, docs.size(), totalChunks, failedDocs);
            
        } catch (Exception e) {
            status.fail(e.getMessage());
            if (repository != null) {
                repository.saveIndexStatus(status);
            }
            log.error("Failed to rebuild index for kb: {}", kbId, e);
            throw new RuntimeException("Failed to rebuild index: " + e.getMessage(), e);
        }
    }

    /**
     * ★ 2026-09-26：文档有效大小 —— 优先 {@code fileSize}，未赋值（≤0）时按内容 UTF-8 字节数计。
     * 供 {@link #addDocument} 与 {@link #rebuildIndex} 共用，保证"库规模"统计口径一致且非零。
     */
    private static long effectiveSize(Document doc) {
        if (doc == null) {
            return 0L;
        }
        if (doc.getFileSize() > 0) {
            return doc.getFileSize();
        }
        String content = doc.getContent();
        return content != null ? content.getBytes(java.nio.charset.StandardCharsets.UTF_8).length : 0L;
    }
    
    @Override
    public IndexStatus getIndexStatus(String kbId) {
        if (repository != null) {
            IndexStatus status = repository.findIndexStatus(kbId);
            if (status == null) {
                status = new IndexStatus(kbId);
                repository.saveIndexStatus(status);
            }
            return status;
        }
        return new IndexStatus(kbId);
    }
    
    // ========== 权限管理 ==========
    
    @Override
    public boolean hasPermission(String kbId, String userId, String permission) {
        KnowledgeBase kb = get(kbId);
        if (kb == null) {
            return false;
        }
        
        if (userId.equals(kb.getOwnerId())) {
            return true;
        }
        
        if (kb.isPublic() && "read".equals(permission)) {
            return true;
        }
        
        if (repository != null) {
            String userPerm = repository.findPermission(kbId, userId);
            if (userPerm != null) {
                return comparePermissions(userPerm, permission) >= 0;
            }
        }
        
        return false;
    }
    
    @Override
    public void grantPermission(String kbId, String userId, String permission) {
        if (repository != null) {
            repository.savePermission(kbId, userId, permission);
            log.info("Permission granted: kb={}, user={}, perm={}", kbId, userId, permission);
        }
    }
    
    @Override
    public void revokePermission(String kbId, String userId) {
        if (repository != null) {
            repository.deletePermission(kbId, userId);
            log.info("Permission revoked: kb={}, user={}", kbId, userId);
        }
    }
    
    // ========== 统计聚合 ==========
    
    @Override
    public KnowledgeBaseStats getStats() {
        log.debug("Getting knowledge base statistics");
        
        KnowledgeBaseStats stats = new KnowledgeBaseStats();
        
        List<KnowledgeBase> allKbs = listAll();
        stats.setTotalKb(allKbs.size());
        
        int totalDocs = 0;
        long totalSize = 0;
        int totalChunks = 0;
        Map<String, Integer> layerStats = new HashMap<>();
        Map<String, Integer> visibilityStats = new HashMap<>();
        Map<String, Integer> statusStats = new HashMap<>();
        String defaultEmbeddingModel = null;
        
        for (KnowledgeBase kb : allKbs) {
            totalDocs += kb.getDocumentCount();
            totalSize += kb.getTotalSize();
            
            if (kb.getEmbeddingModel() != null && defaultEmbeddingModel == null) {
                defaultEmbeddingModel = kb.getEmbeddingModel();
            }
            
            String visibility = kb.getVisibility();
            visibilityStats.merge(visibility, 1, Integer::sum);
            
            String indexStatus = kb.getIndexStatus();
            if (indexStatus != null) {
                statusStats.merge(indexStatus, 1, Integer::sum);
            }
            
            if (repository != null) {
                List<Document> docs = repository.findDocumentsByKnowledgeBase(kb.getKbId());
                for (Document doc : docs) {
                    totalChunks += doc.getChunkCount();
                }
            }
        }
        
        stats.setTotalDocs(totalDocs);
        stats.setTotalSize(totalSize);
        stats.setTotalChunks(totalChunks);
        stats.setEmbeddingModel(defaultEmbeddingModel != null ? defaultEmbeddingModel : embeddingService.getModel());
        stats.setVisibilityStats(visibilityStats);
        stats.setStatusStats(statusStats);
        
        layerStats.put("GENERAL", 0);
        layerStats.put("PROFESSIONAL", 0);
        layerStats.put("SCENE", 0);
        stats.setLayerStats(layerStats);
        
        int totalBindings = 0;
        for (KnowledgeBase kb : allKbs) {
            totalBindings += getBindingCount(kb.getKbId());
        }
        stats.setTotalBindings(totalBindings);
        
        log.debug("Knowledge base statistics: totalKb={}, totalDocs={}, totalBindings={}", 
                  stats.getTotalKb(), stats.getTotalDocs(), stats.getTotalBindings());
        
        return stats;
    }
    
    @Override
    public List<KnowledgeBase> listAll() {
        if (repository != null) {
            return repository.findAllKnowledgeBases();
        }
        return new ArrayList<>();
    }
    
    @Override
    public int getBindingCount(String kbId) {
        if (repository != null) {
            return repository.countSceneBindings(kbId);
        }
        return 0;
    }
    
    // ========== 私有方法 ==========
    
    private void indexDocumentAsync(KnowledgeBase kb, Document doc) {
        doc.markProcessing();
        
        try {
            List<DocumentChunk> chunks = indexDocument(kb, doc);
            doc.markIndexed(chunks.size());
            if (repository != null) {
                repository.saveDocument(doc);
            }
        } catch (Exception e) {
            doc.markFailed(e.getMessage());
            if (repository != null) {
                repository.saveDocument(doc);
            }
            log.error("Failed to index document: {}", doc.getDocId(), e);
        }
    }
    
    private List<DocumentChunk> indexDocument(KnowledgeBase kb, Document doc) {
        List<DocumentChunk> chunks = chunker.chunk(doc, kb);
        
        if (chunks.isEmpty()) {
            return chunks;
        }
        
        List<String> texts = new ArrayList<>();
        for (DocumentChunk chunk : chunks) {
            texts.add(chunk.getContent());
        }
        
        List<float[]> vectors = embeddingService.embedBatch(texts);
        
        for (int i = 0; i < chunks.size(); i++) {
            DocumentChunk chunk = chunks.get(i);
            float[] vector = vectors.get(i);
            
            Map<String, Object> metadata = new HashMap<>();
            metadata.put("kbId", kb.getKbId());
            metadata.put("docId", doc.getDocId());
            metadata.put("chunkId", chunk.getChunkId());
            metadata.put("chunkIndex", chunk.getChunkIndex());
            // ★ P0(2026-11-02)：向量元数据携带分块正文，检索时可直接回填 content
            //（JsonVectorStore 此前不返回正文；旧索引缺失时由 resolveVectorContent 兜底）。
            metadata.put("content", chunk.getContent());
            
            vectorStore.insert(chunk.getChunkId(), vector, metadata);
            chunk.setVectorId(chunk.getChunkId());
        }
        
        return chunks;
    }
    
    /**
     * 构造向量检索过滤条件。
     *
     * <p>★ T1-3 修复：原实现无条件 {@code filters.put("kbId", request.getKbId())}，
     * 当调用方只传 kbId 方法参数而未回填 {@code request.kbId}（旧 {@code /{kbId}/search} 端点是如此，
     * 新增的统一检索最初亦如此）时，过滤条件会变成 {@code kbId=null} → 向量库匹配为空 →
     * **检索恒返回 0 条且无任何报错**。此处改为空白值不参与过滤。</p>
     */
    private Map<String, Object> buildFilters(KnowledgeSearchRequest request) {
        Map<String, Object> filters = new HashMap<>();
        if (request.getKbId() != null && !request.getKbId().trim().isEmpty()) {
            filters.put("kbId", request.getKbId());
        }

        if (request.getTags() != null && !request.getTags().isEmpty()) {
            filters.put("tags", request.getTags());
        }

        if (request.getFilters() != null) {
            filters.putAll(request.getFilters());
        }
        return filters;
    }
    
    private int comparePermissions(String p1, String p2) {
        Map<String, Integer> weights = new HashMap<>();
        weights.put("read", 1);
        weights.put("write", 2);
        weights.put("admin", 3);
        
        return Integer.compare(
            weights.getOrDefault(p1, 0),
            weights.getOrDefault(p2, 0)
        );
    }
    
    private String generateId(String prefix) {
        return prefix + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    // ══════════════════════════════════════════════════════════
    // ★ 流程绑定实现 — 知识库与业务流程关联
    // ══════════════════════════════════════════════════════════

    @Override
    public void bindToProcess(String kbId, String processDefId) {
        if (kbId == null || processDefId == null) {
            throw new IllegalArgumentException("kbId and processDefId must not be null");
        }
        KnowledgeBase kb = get(kbId);
        if (kb == null) {
            throw new IllegalArgumentException("Knowledge base not found: " + kbId);
        }
        kb.addProcessBinding(processDefId);
        repository.saveKnowledgeBase(kb);
        log.info("[KB] ★ 知识库绑定流程: kbId={}, processDefId={}", kbId, processDefId);
    }

    @Override
    public void unbindFromProcess(String kbId, String processDefId) {
        if (kbId == null || processDefId == null) return;
        KnowledgeBase kb = get(kbId);
        if (kb == null) return;
        kb.removeProcessBinding(processDefId);
        repository.saveKnowledgeBase(kb);
        log.info("[KB] ★ 知识库解除流程绑定: kbId={}, processDefId={}", kbId, processDefId);
    }

    @Override
    public List<String> getBoundProcesses(String kbId) {
        if (kbId == null) return Collections.emptyList();
        KnowledgeBase kb = get(kbId);
        return kb != null && kb.getProcessBindingIds() != null
            ? kb.getProcessBindingIds() : Collections.emptyList();
    }

    @Override
    public List<KnowledgeBase> findByProcess(String processDefId) {
        if (processDefId == null) return Collections.emptyList();
        List<KnowledgeBase> allKbs = repository != null ? repository.findAllKnowledgeBases() : Collections.emptyList();
        return allKbs.stream()
            .filter(kb -> kb.isBoundToProcess(processDefId))
            .collect(Collectors.toList());
    }
}
