package net.ooder.scene.skill.conversation.impl;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import net.ooder.scene.flow.persistence.UnifiedVFSManager;
import net.ooder.scene.flow.persistence.VfsPathDef;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class ConversationResultService {
    private static final Logger log = LoggerFactory.getLogger(ConversationResultService.class);

    @Autowired(required = false)
    private UnifiedVFSManager vfsManager;

    public void saveResult(String processInstId, JSONObject result) {
        if (vfsManager == null || processInstId == null || result == null) return;
        try {
            result.put("updatedAt", System.currentTimeMillis());
            vfsManager.writeFileString(VfsPathDef.CONVERSATION_RESULT.vfsPath(processInstId), JSON.toJSONString(result));
            log.info("[ConversationResult] Saved: pi={}", processInstId);
        } catch (Exception e) { log.error("[ConversationResult] Save failed: {}", e.getMessage()); }
    }

    public JSONObject loadResult(String processInstId) {
        if (vfsManager == null || processInstId == null) return null;
        try {
            String content = vfsManager.readFileString(VfsPathDef.CONVERSATION_RESULT.vfsPath(processInstId));
            if (content != null && !content.isEmpty()) return JSON.parseObject(content);
        } catch (Exception e) { log.debug("[ConversationResult] Load failed: {}", e.getMessage()); }
        return null;
    }

    public String buildCacheKey(String componentType, String moduleName) {
        return componentType + ":" + moduleName;
    }
}
