package net.ooder.scene.skill.knowledge;

import java.util.List;

/**
 * 知识库管理服务接口
 *
 * <p>提供知识库的完整生命周期管理，包括：</p>
 * <ul>
 *   <li>知识库 CRUD 操作</li>
 *   <li>文档管理</li>
 *   <li>索引管理</li>
 *   <li>权限管理</li>
 * </ul>
 *
 * <p>架构层次：知识增强层 - 知识库管理</p>
 *
 * @author ooder
 * @since 2.3
 */
public interface KnowledgeBaseService {
    
    // ========== 知识库管理 ==========
    
    /**
     * 创建知识库
     *
     * @param request 创建请求
     * @return 创建的知识库
     */
    KnowledgeBase create(KnowledgeBaseCreateRequest request);
    
    /**
     * 列出用户的知识库
     *
     * @param ownerId 所有者ID
     * @return 知识库列表
     */
    List<KnowledgeBase> listByOwner(String ownerId);
    
    /**
     * 列出所有公开知识库
     *
     * @return 知识库列表
     */
    List<KnowledgeBase> listPublic();
    
    /**
     * 检查知识库是否存在
     *
     * @param kbId 知识库ID
     * @return 是否存在
     */
    boolean exists(String kbId);
    
    /**
     * 获取知识库
     *
     * @param kbId 知识库ID
     * @return 知识库信息
     */
    KnowledgeBase get(String kbId);
    
    /**
     * 更新知识库
     *
     * @param kbId 知识库ID
     * @param request 更新请求
     * @return 更新后的知识库
     */
    KnowledgeBase update(String kbId, KnowledgeBaseUpdateRequest request);
    
    /**
     * 删除知识库
     *
     * @param kbId 知识库ID
     */
    void delete(String kbId);
    
    // ========== 文档管理 ==========
    
    /**
     * 添加文档
     *
     * @param kbId 知识库ID
     * @param request 文档创建请求
     * @return 创建的文档
     */
    Document addDocument(String kbId, DocumentCreateRequest request);
    
    /**
     * 批量添加文档
     *
     * @param kbId 知识库ID
     * @param requests 文档创建请求列表
     * @return 创建的文档列表
     */
    List<Document> addDocuments(String kbId, List<DocumentCreateRequest> requests);
    
    /**
     * 获取文档
     *
     * @param kbId 知识库ID
     * @param docId 文档ID
     * @return 文档信息
     */
    Document getDocument(String kbId, String docId);
    
    /**
     * 删除文档
     *
     * @param kbId 知识库ID
     * @param docId 文档ID
     */
    void deleteDocument(String kbId, String docId);
    
    /**
     * 列出知识库中的所有文档
     *
     * @param kbId 知识库ID
     * @return 文档列表
     */
    List<Document> listDocuments(String kbId);
    
    /**
     * 搜索知识库
     *
     * @param kbId 知识库ID
     * @param request 搜索请求
     * @return 搜索结果
     */
    List<KnowledgeSearchResult> search(String kbId, KnowledgeSearchRequest request);

    /**
     * ★ T1-3(2026-09-14)：记录文档被检索命中（{@code usageCount + 1}）。
     *
     * <p>用于「检索 → 注入会话」链路的用量统计。出于写入量的考虑，调用方应只在**真实注入**
     * 场景（携带会话/消息标识）调用，去重探测等内部检索不应计入。</p>
     *
     * @param kbId  知识库 ID
     * @param docId 文档 ID
     * @return 是否更新成功（文档不存在或未落盘时为 false）
     */
    boolean incrementDocumentUsage(String kbId, String docId);

    /**
     * ★ T4-2(2026-09-15)：保存文档（治理字段回写 —— 质量分 {@code qualityScore} / 采纳数 {@code adoptCount}）。
     *
     * <p>与 {@link #incrementDocumentUsage} 同为「读改写」语义：调用方先 {@link #getDocument} 取文档、
     * 改字段，再调用本方法落盘。未启用持久化（{@code repository == null}）时返回 false，
     * 明确告知调用方未落盘，避免误以为已生效。</p>
     *
     * @param doc 文档（{@code docId} 必填，{@code kbId} 取文档自身字段）
     * @return 是否更新成功
     */
    boolean updateDocument(Document doc);
    
    // ========== 索引管理 ==========
    
    /**
     * 重建索引
     *
     * @param kbId 知识库ID
     */
    void rebuildIndex(String kbId);
    
    /**
     * 获取索引状态
     *
     * @param kbId 知识库ID
     * @return 索引状态
     */
    IndexStatus getIndexStatus(String kbId);
    
    // ========== 权限管理 ==========
    
    /**
     * 检查用户是否有权限访问知识库
     *
     * @param kbId 知识库ID
     * @param userId 用户ID
     * @param permission 权限类型 (read/write/admin)
     * @return 是否有权限
     */
    boolean hasPermission(String kbId, String userId, String permission);
    
    /**
     * 授予用户权限
     *
     * @param kbId 知识库ID
     * @param userId 用户ID
     * @param permission 权限类型
     */
    void grantPermission(String kbId, String userId, String permission);
    
    /**
     * 撤销用户权限
     *
     * @param kbId 知识库ID
     * @param userId 用户ID
     */
    void revokePermission(String kbId, String userId);
    
    // ========== 统计聚合 ==========
    
    /**
     * 获取知识库统计数据
     *
     * @return 统计数据
     */
    KnowledgeBaseStats getStats();
    
    /**
     * 获取所有知识库
     *
     * @return 知识库列表
     */
    List<KnowledgeBase> listAll();
    
    /**
     * 获取场景绑定数量
     *
     * @param kbId 知识库ID
     * @return 绑定数量
     */
    int getBindingCount(String kbId);

    // ========== ★ 流程绑定 ==========

    /**
     * ★ 将知识库绑定到流程定义
     */
    void bindToProcess(String kbId, String processDefId);

    /**
     * ★ 解除知识库与流程定义的绑定
     */
    void unbindFromProcess(String kbId, String processDefId);

    /**
     * ★ 获取知识库绑定的所有流程定义ID
     */
    List<String> getBoundProcesses(String kbId);

    /**
     * ★ 根据流程定义ID查找关联的知识库
     */
    List<KnowledgeBase> findByProcess(String processDefId);
}
