package net.ooder.scene.flow.persistence;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class ProcessInstCloner {
    private static final Logger log = LoggerFactory.getLogger(ProcessInstCloner.class);

    @Autowired(required = false)
    private UnifiedVFSManager vfsManager;

    public void cloneForNewRound(String oldProcessInstId, String newProcessInstId,
                                  String oldProcessDefId, String newProcessDefId) {
        if (vfsManager == null) { log.warn("[ProcessInstCloner] VFS unavailable"); return; }
        log.info("[ProcessInstCloner] Cloning: old={}, new={}", oldProcessInstId, newProcessInstId);
        cloneFile(oldProcessInstId, newProcessInstId, VfsPathDef.CONVERSATION_CONTEXT, false);
        cloneFile(oldProcessInstId, newProcessInstId, VfsPathDef.CONVERSATION_RESULT, true);
        // ★ 2026-08-11: 克隆完整对话JSON（元数据+消息），并替换 processInstId 引用为新实例
        cloneFile(oldProcessInstId, newProcessInstId, VfsPathDef.CONVERSATION, true);
        compressHistoryAsContext(oldProcessInstId, newProcessInstId);
        writePredecessorRef(oldProcessInstId, newProcessInstId, oldProcessDefId, newProcessDefId);
        log.info("[ProcessInstCloner] Clone complete: old={}, new={}", oldProcessInstId, newProcessInstId);
    }

    /**
     * 克隆单个VFS文件 — 优先使用VFS原生copy方法，仅在需要替换引用时使用read+write。
     * <p>★ 2026-08-11 重构: 使用 vfsManager.copyFile() 替代手动 readFileString+writeFileString，
     * 确保文件复制操作通过VFS原生通道完成，避免自行实现copy逻辑。</p>
     *
     * @param replaceRefs 是否需要替换流程实例ID引用（true=需要替换，使用read+write）
     */
    private void cloneFile(String oldPi, String newPi, VfsPathDef pathDef, boolean replaceRefs) {
        try {
            String sourcePath = pathDef.vfsPath(oldPi);
            String targetPath = pathDef.vfsPath(newPi);

            if (replaceRefs) {
                // ★ 需要替换流程实例ID引用 — 使用read+write（必须修改内容）
                String content = vfsManager.readFileString(sourcePath);
                if (content != null && !content.isEmpty()) {
                    content = content.replace(oldPi, newPi);
                    vfsManager.writeFileString(targetPath, content);
                }
            } else {
                // ★ 纯文件复制 — 使用VFS原生copy方法
                vfsManager.copyFile(sourcePath, targetPath);
            }
        } catch (Exception e) { log.debug("[ProcessInstCloner] No file to clone: {}", pathDef.name()); }
    }

    private void compressHistoryAsContext(String oldPi, String newPi) {
        try {
            String hist = vfsManager.readFileString(VfsPathDef.CONVERSATION_HISTORY.vfsPath(oldPi));
            if (hist == null || hist.isEmpty()) return;
            JSONArray msgs = JSON.parseArray(hist);
            JSONObject ctx = new JSONObject();
            JSONArray intents = new JSONArray();
            for (int i = 0; i < msgs.size(); i++) {
                JSONObject m = msgs.getJSONObject(i);
                if ("user".equals(m.getString("role"))) {
                    JSONObject intent = new JSONObject();
                    intent.put("round", i/2+1);
                    String c = m.getString("content");
                    intent.put("query", c != null && c.length() > 200 ? c.substring(0,200)+"..." : c);
                    intents.add(intent);
                }
            }
            ctx.put("predecessorProcessInstId", oldPi);
            ctx.put("totalRounds", msgs.size()/2);
            ctx.put("userIntents", intents);
            ctx.put("compressedAt", System.currentTimeMillis());
            vfsManager.writeFileString(VfsPathDef.CONVERSATION_CONTEXT.vfsPath(newPi), JSON.toJSONString(ctx));
        } catch (Exception e) { log.warn("[ProcessInstCloner] Compress history failed: {}", e.getMessage()); }
    }

    private void writePredecessorRef(String oldPi, String newPi, String oldDef, String newDef) {
        try {
            JSONObject ref = new JSONObject();
            ref.put("predecessorProcessInstId", oldPi);
            ref.put("predecessorProcessDefId", oldDef);
            ref.put("currentProcessDefId", newDef);
            ref.put("createdAt", System.currentTimeMillis());
            vfsManager.writeFileString(VfsPathDef.PREDECESSOR_REF.vfsPath(newPi), JSON.toJSONString(ref));
        } catch (Exception e) { log.warn("[ProcessInstCloner] Write predecessor ref failed: {}", e.getMessage()); }
    }
}
