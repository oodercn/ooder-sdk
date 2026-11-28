package net.ooder.scene.context;

import com.alibaba.fastjson2.JSON;
import net.ooder.scene.flow.persistence.UnifiedVFSManager;
import net.ooder.sdk.nlp.context.NlpResolutionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * NlpResolutionContext VFS持久化工具 — 提供VFS同源持久化与懒加载。
 *
 * <p>VFS地址规范：{@code /process-instances/{processInstanceId}/resolution-context.json}</p>
 *
 * <p>设计原则：</p>
 * <ul>
 *   <li><b>VFS同源</b>：所有消费端通过VFS路径引用同一份数据</li>
 *   <li><b>懒加载</b>：子流程不依赖Map顶级key，通过VFS路径按需读取</li>
 *   <li><b>可审计</b>：resolution-context.json可直接查看确认数据正确性</li>
 * </ul>
 *
 * @since 2.5.0
 */
public class NlpResolutionContextVfsHelper {
    private static final Logger log = LoggerFactory.getLogger(NlpResolutionContextVfsHelper.class);

    private static volatile UnifiedVFSManager vfsManager;

    /**
     * 设置VFS管理器（由Spring AutoConfiguration注入）
     */
    public static void setVfsManager(UnifiedVFSManager manager) {
        vfsManager = manager;
    }

    /**
     * 将NlpResolutionContext持久化到VFS。
     *
     * @param ctx    解析上下文
     * @param instId 流程实例ID
     * @return VFS路径，持久化失败返回null
     */
    public static String persist(NlpResolutionContext ctx, String instId) {
        if (ctx == null || instId == null) return null;
        if (vfsManager == null) {
            log.warn("[NlpResolutionContextVfsHelper] vfsManager未注入, 无法持久化");
            return null;
        }

        String vfsPath = "/process-instances/" + instId + "/resolution-context.json";
        try {
            String json = JSON.toJSONString(ctx);
            vfsManager.writeFileString(vfsPath, json);
            ctx.setVfsPath(vfsPath);
            ctx.setProcessInstanceId(instId);
            log.info("[NlpResolutionContextVfsHelper] 持久化成功: path={}, isComplete={}", vfsPath, ctx.isComplete());
            return vfsPath;
        } catch (Exception e) {
            log.error("[NlpResolutionContextVfsHelper] 持久化失败: path={}, error={}", vfsPath, e.getMessage());
            return null;
        }
    }

    /**
     * 从VFS懒加载NlpResolutionContext。
     *
     * @param vfsPath VFS路径
     * @return 解析上下文，加载失败返回null
     */
    public static NlpResolutionContext load(String vfsPath) {
        if (vfsPath == null || vfsPath.isEmpty()) return null;
        if (vfsManager == null) {
            log.warn("[NlpResolutionContextVfsHelper] vfsManager未注入, 无法加载");
            return null;
        }

        try {
            String json = vfsManager.readFileString(vfsPath);
            if (json == null || json.isEmpty()) {
                log.warn("[NlpResolutionContextVfsHelper] VFS文件为空: path={}", vfsPath);
                return null;
            }
            NlpResolutionContext ctx = JSON.parseObject(json, NlpResolutionContext.class);
            if (ctx != null) {
                ctx.setVfsPath(vfsPath);
                log.info("[NlpResolutionContextVfsHelper] 加载成功: path={}, isComplete={}", vfsPath, ctx.isComplete());
            }
            return ctx;
        } catch (Exception e) {
            log.warn("[NlpResolutionContextVfsHelper] 加载失败: path={}, error={}", vfsPath, e.getMessage());
            return null;
        }
    }

    /**
     * 更新VFS中已有的NlpResolutionContext（合并新字段）。
     *
     * @param vfsPath   VFS路径
     * @param newFields 新产生的字段（合并到已有数据中）
     * @return 更新后的上下文
     */
    public static NlpResolutionContext update(String vfsPath, NlpResolutionContext newFields) {
        NlpResolutionContext existing = load(vfsPath);
        if (existing == null) {
            existing = new NlpResolutionContext();
        }
        existing.mergeFrom(newFields);
        if (existing.getProcessInstanceId() != null) {
            persist(existing, existing.getProcessInstanceId());
        }
        return existing;
    }

    /**
     * 构建VFS路径（不执行IO操作）
     */
    public static String buildVfsPath(String instId) {
        return "/process-instances/" + instId + "/resolution-context.json";
    }
}
