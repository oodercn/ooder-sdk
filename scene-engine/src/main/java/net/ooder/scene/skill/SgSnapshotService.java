package net.ooder.scene.skill;

import net.ooder.scene.flow.SkillFlowEngine;
import net.ooder.scene.flow.dto.ExecutionResultDTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * SG快照服务 - 基于SkillFlowEngine的checkpoint机制提供SG级快照。
 *
 * 能力:
 * 1. 保存当前SG执行快照
 * 2. 从任意SG快照恢复
 * 3. 列出所有可用快照
 */
@Component
public class SgSnapshotService {
    
    private static final Logger log = LoggerFactory.getLogger(SgSnapshotService.class);
    
    @Autowired(required = false)
    private SkillFlowEngine engine;
    
    /**
     * 保存快照
     */
    public boolean saveSnapshot(String instanceId) {
        if (engine == null) return false;
        engine.checkpoint(instanceId);
        log.info("[SgSnapshotService] Snapshot saved: instanceId={}", instanceId);
        return true;
    }
    
    /**
     * 从快照恢复
     */
    public boolean restoreSnapshot(String instanceId) {
        if (engine == null) return false;
        boolean success = engine.resumeFromCheckpoint(instanceId);
        log.info("[SgSnapshotService] Snapshot restore: instanceId={}, success={}", instanceId, success);
        return success;
    }
    
    /**
     * 获取流程实例当前状态
     */
    public ExecutionResultDTO getInstanceState(String instanceId) {
        if (engine == null) return null;
        return engine.getResult(instanceId);
    }
    
    /**
     * 获取当前执行进度
     */
    public double getProgress(String instanceId) {
        if (engine == null) return 0;
        return engine.getProgress(instanceId);
    }
    
    /**
     * 获取当前步骤
     */
    public String getCurrentStep(String instanceId) {
        if (engine == null) return null;
        return engine.getCurrentStep(instanceId);
    }
}
