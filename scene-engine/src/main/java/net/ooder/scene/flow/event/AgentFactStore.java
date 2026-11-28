package net.ooder.scene.flow.event;

import net.ooder.scene.flow.persistence.UnifiedVFSManager;
import net.ooder.scene.flow.persistence.VfsFolder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;

/**
 * Agent事实网络存储 — 基于VFS的Agent间共享状态数据底座
 *
 * <p>职责：</p>
 * <ol>
 *   <li>Agent产出物写入VFS事实层</li>
 *   <li>事件发布时自动触发事实写入</li>
 *   <li>其他Agent可查询消费事实数据</li>
 * </ol>
 *
 * <p>VFS路径：process-inst/{processInstId}/facts/{factType}</p>
 */
public class AgentFactStore {

    private static final Logger log = LoggerFactory.getLogger(AgentFactStore.class);

    private final UnifiedVFSManager vfsManager;

    public AgentFactStore(UnifiedVFSManager vfsManager) {
        this.vfsManager = vfsManager;
    }

    /**
     * 发布事实 — Agent产出物写入VFS
     *
     * @param processInstId 流程实例ID
     * @param factType 事实类型标识（如 component_generated, compile_completed）
     * @param factData 事实数据
     */
    public void publishFact(String processInstId, String factType, Map<String, Object> factData) {
        if (vfsManager == null) {
            log.debug("[AgentFactStore] VFS不可用，跳过事实发布: processInstId={}, factType={}", processInstId, factType);
            return;
        }

        try {
            // ★ 使用VfsFolder构建路径，统一VFS路径规范
            String factPath = VfsFolder.processInst(processInstId).file("facts/" + factType);
            Map<String, Object> factRecord = new HashMap<>(factData);
            factRecord.put("_factType", factType);
            factRecord.put("_publishedAt", System.currentTimeMillis());
            factRecord.put("_processInstId", processInstId);

            vfsManager.writeFile(factPath, factRecord);
            log.info("[AgentFactStore] 事实已发布: processInstId={}, factType={}", processInstId, factType);
        } catch (Exception e) {
            log.warn("[AgentFactStore] 事实发布失败(非致命): processInstId={}, factType={}, err={}", 
                processInstId, factType, e.getMessage());
        }
    }

    /**
     * 查询事实 — Agent消费其他Agent的产出物
     *
     * @param processInstId 流程实例ID
     * @param factType 事实类型标识
     * @return 事实数据，不存在时返回null
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> queryFact(String processInstId, String factType) {
        if (vfsManager == null) {
            log.debug("[AgentFactStore] VFS不可用，无法查询事实: processInstId={}, factType={}", processInstId, factType);
            return null;
        }

        try {
            // ★ 使用VfsFolder构建路径
            String factPath = VfsFolder.processInst(processInstId).file("facts/" + factType);
            Object data = vfsManager.readFile(factPath);
            if (data instanceof Map) {
                return (Map<String, Object>) data;
            }
            return null;
        } catch (Exception e) {
            log.debug("[AgentFactStore] 事实查询失败: processInstId={}, factType={}, err={}", 
                processInstId, factType, e.getMessage());
            return null;
        }
    }

    /**
     * 查询事实 — 跨流程实例查询（场景外参与者）
     *
     * @param sourceProcessInstId 发布者的流程实例ID
     * @param factType 事实类型标识
     * @return 事实数据
     */
    public Map<String, Object> queryCrossProcessFact(String sourceProcessInstId, String factType) {
        return queryFact(sourceProcessInstId, factType);
    }

    /**
     * 删除事实 — 流程归档时清理
     */
    public void deleteFact(String processInstId, String factType) {
        if (vfsManager == null) return;

        try {
            // ★ 使用VfsFolder构建路径
            String factPath = VfsFolder.processInst(processInstId).file("facts/" + factType);
            vfsManager.delete(factPath);
            log.info("[AgentFactStore] 事实已删除: processInstId={}, factType={}", processInstId, factType);
        } catch (Exception e) {
            log.warn("[AgentFactStore] 事实删除失败: processInstId={}, factType={}, err={}", 
                processInstId, factType, e.getMessage());
        }
    }

    /**
     * 清理流程实例的所有事实
     */
    public void cleanupFacts(String processInstId) {
        if (vfsManager == null) return;

        try {
            // ★ 使用VfsFolder构建路径
            String factsPath = VfsFolder.processInst(processInstId).file("facts");
            vfsManager.delete(factsPath);
            log.info("[AgentFactStore] 事实已清理: processInstId={}", processInstId);
        } catch (Exception e) {
            log.warn("[AgentFactStore] 事实清理失败: processInstId={}, err={}", processInstId, e.getMessage());
        }
    }
}
