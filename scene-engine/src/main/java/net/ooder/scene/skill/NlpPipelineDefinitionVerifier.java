package net.ooder.scene.skill;

import net.ooder.scene.flow.SkillFlowEngine;
import net.ooder.scene.flow.constant.FlowDefId;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;
import net.ooder.scene.WorkMode;

/**
 * NLP管线ProcessDefinition校验器 — 替代NlpPipelineProcessDefinitionBuilder。
 *
 * <p>VFS JSON流程定义已完全替代Builder的构建功能:
 * 17个definition.json文件在data/skillflow-vfs/process-def/下，
 * 由VfsFlowDefinitionLoader统一加载并注册到SkillFlowEngine。</p>
 *
 * <p>本类仅做启动校验:</p>
 * <ul>
 *   <li>验证2个pipeline定义(architect/business)已通过VFS JSON加载并注册</li>
 *   <li>验证关键子流程定义(dbfirst-build/persistence-layer-subflow等)已注册</li>
 *   <li>验证每个活动都有skillId</li>
 * </ul>
 *
 * @since 3.0
 */
@Component
public class NlpPipelineDefinitionVerifier {

    private static final Logger log = LoggerFactory.getLogger(NlpPipelineDefinitionVerifier.class);

    /** ★ v2: 2个主管线定义ID（architect/business 双模式） */
    private static final List<String> PIPELINE_IDS = Arrays.asList(
        FlowDefId.ARCHITECT_PIPELINE.id(),
        FlowDefId.BUSINESS_PIPELINE.id()
    );

    /** 关键子流程定义ID */
    private static final List<String> SUBPROCESS_IDS = Arrays.asList(
        FlowDefId.DBFIRST_BUILD.id(),
        FlowDefId.PERSISTENCE_LAYER_SUBFLOW.id(),
        FlowDefId.UNDERSTAND_SUBFLOW.id(),
        FlowDefId.COMPONENT_GENERATE_SUBFLOW.id(),
        FlowDefId.LLM_FALLBACK_SUBFLOW.id(),
        FlowDefId.INTEGRATE_SUBFLOW.id()
        // ★ 2026-08-12 重构: 移除已废弃的 QUALITY_VALIDATION_SUBFLOW
    );

    private final SkillFlowEngine engine;

    @Autowired
    public NlpPipelineDefinitionVerifier(SkillFlowEngine engine) {
        this.engine = engine;
        // ★ P0修复: 不在构造函数中verify() — 此时VfsFlowDefinitionLoader可能还没完成
        // 改为SmartInitializingSingleton，在所有单例Bean初始化完成后执行
    }

    /**
     * ★ P0修复: 延迟验证 — 在所有Bean初始化完成后异步执行
     * VfsFlowDefinitionLoader实现SmartInitializingSingleton，加载VFS流程定义
     * 由于Spring初始化顺序不确定，需要异步延迟等待VFS加载完成
     */
    @org.springframework.context.annotation.Lazy(false)
    @org.springframework.context.event.EventListener(org.springframework.context.event.ContextRefreshedEvent.class)
    public void onContextRefreshed() {
        // ★ 异步延迟验证 — 等待VfsFlowDefinitionLoader完成(最多5秒)
        Thread verifyThread = new Thread(() -> {
            try {
                for (int i = 0; i < 10; i++) {
                    net.ooder.scene.config.SceneScheduledExecutorManager _mgr =
                        net.ooder.scene.config.SceneScheduledExecutorManagerHolder.getInstance();
                    if (_mgr != null) { _mgr.sleep(500); } else { Thread.sleep(500); }
                    // 检查architect-pipeline是否已注册（作为VFS加载完成的标志）
                    if (engine.getDefinition("architect-pipeline") != null) {
                        verify();
                        return;
                    }
                }
                // 超时，仍然执行验证（会输出错误日志）
                log.warn("[NlpPipelineDefinitionVerifier] 等待VfsFlowDefinitionLoader超时(5s), 强制验证");
                verify();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "pipeline-verifier");
        verifyThread.setDaemon(true);
        verifyThread.start();
    }

    /**
     * 启动校验 — 验证VFS JSON加载的流程定义完整性
     */
    private void verify() {
        int pipelineOk = 0;
        for (String pipelineId : PIPELINE_IDS) {
            ProcessDefinition def = engine.getDefinition(pipelineId);
            if (def == null) {
                log.error("[NlpPipelineDefinitionVerifier] Pipeline NOT registered: {}", pipelineId);
                continue;
            }
            // 验证活动skillId
            List<ActivityDefinition> activities = def.getAllActivities();
            int missingSkillId = 0;
            for (ActivityDefinition act : activities) {
                if (act.getSkillId() == null || act.getSkillId().isEmpty()) {
                    missingSkillId++;
                    log.warn("[NlpPipelineDefinitionVerifier] Activity missing skillId: {} in {}", act.getActivityId(), pipelineId);
                }
            }
            pipelineOk++;
            log.info("[NlpPipelineDefinitionVerifier] Pipeline OK: {}, activities={}, missingSkillId={}",
                pipelineId, activities.size(), missingSkillId);
        }

        // 验证子流程定义
        int subOk = 0;
        for (String subId : SUBPROCESS_IDS) {
            if (engine.getDefinition(subId) != null) {
                subOk++;
            } else {
                log.warn("[NlpPipelineDefinitionVerifier] Sub-process NOT registered: {} (may load lazily)", subId);
            }
        }

        log.info("[NlpPipelineDefinitionVerifier] Verification complete: pipelines={}/{}, subProcesses={}/{}",
            pipelineOk, PIPELINE_IDS.size(), subOk, SUBPROCESS_IDS.size());
    }

    /**
     * 根据workMode解析对应的流程定义ID
     */
    public String resolveFlowId(String workMode) {
        return FlowDefId.resolvePipelineId(workMode);
    }
}
