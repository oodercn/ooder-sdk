package net.ooder.scene.knowledge;

import net.ooder.scene.flow.instance.ProcessInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import net.ooder.scene.knowledge.ProcessContextPromptBuilder;
import net.ooder.scene.knowledge.VFSPathResolver;

/**
 * 流程上下文提示词构建器 - 将流程上下文、VFS规则、动态知识层级写入LLM提示词。
 *
 * <p>LLM通过此提示词感知：</p>
 * <ul>
 *   <li>当前流程实例的基本信息（processDefId, currentActivityId, workMode等）</li>
 *   <li>VFS地址规则（所有知识在流程实例VFS目录内）</li>
 *   <li>5级知识绑定规则（flow/lane/activity/page/conversation）</li>
 *   <li>5层知识读写规则（INTENT/ENTITY/DESIGN/QUALITY/PROMPT）</li>
 *   <li>流程执行规则（串并行、分裂合并、版本控制）</li>
 *   <li>当前页面知识（如果可用）</li>
 * </ul>
 */
@Component
public class ProcessContextPromptBuilder {

    private static final Logger log = LoggerFactory.getLogger(ProcessContextPromptBuilder.class);

    @Autowired
    private VFSPathResolver pathResolver;

    /**
     * 构建完整的流程上下文提示词
     *
     * @param instance 流程实例
     * @param currentPageKnowledge 当前页面知识（来自ClsEntityResult，可为null）
     * @return 提示词JSON字符串
     */
    public String buildProcessContextPrompt(ProcessInstance instance, Map<String, Object> currentPageKnowledge) {
        if (instance == null) {
            return "{}";
        }

        Map<String, Object> prompt = new LinkedHashMap<>();

        // 1. 流程上下文
        prompt.put("processContext", buildProcessContext(instance));

        // 2. VFS上下文
        prompt.put("vfsContext", buildVfsContext(instance));

        // 3. 知识层级规则
        prompt.put("knowledgeLayerRules", buildKnowledgeLayerRules());

        // 4. 流程执行规则
        prompt.put("processExecutionRules", buildProcessExecutionRules());

        // 5. 当前页面知识
        if (currentPageKnowledge != null && !currentPageKnowledge.isEmpty()) {
            prompt.put("currentPageKnowledge", currentPageKnowledge);
        }

        return com.alibaba.fastjson2.JSON.toJSONString(prompt);
    }

    /**
     * 构建流程上下文部分
     */
    private Map<String, Object> buildProcessContext(ProcessInstance instance) {
        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("processDefId", instance.getDefinitionId());
        ctx.put("processInstanceId", instance.getInstanceId());
        ctx.put("currentActivityId", instance.getCurrentActivityId());
        ctx.put("sceneGroupId", instance.getSceneGroupId());
        ctx.put("projectId", instance.getProjectId());
        ctx.put("userId", instance.getUserId());
        ctx.put("status", instance.getStatus() != null ? instance.getStatus().name() : null);

        // 从extensions中提取
        Map<String, Object> exts = instance.getExtensions();
        if (exts != null) {
            if (exts.containsKey("workMode")) ctx.put("workMode", exts.get("workMode"));
            if (exts.containsKey("projectName")) ctx.put("projectName", exts.get("projectName"));
            if (exts.containsKey("intent")) ctx.put("previousIntent", exts.get("intent"));
            if (exts.containsKey("componentType")) ctx.put("previousComponentType", exts.get("componentType"));
        }

        return ctx;
    }

    /**
     * 构建VFS上下文部分
     */
    private Map<String, Object> buildVfsContext(ProcessInstance instance) {
        Map<String, Object> vfsCtx = new LinkedHashMap<>();
        String instanceId = instance.getInstanceId();
        Map<String, Object> exts = instance.getExtensions();

        vfsCtx.put("processBasePath", pathResolver.resolveProcessBasePath(instanceId, exts));
        vfsCtx.put("knowledgeBasePath", pathResolver.resolveKnowledgeBasePath(instanceId, exts));

        // VFS路径索引
        vfsCtx.put("pathIndex", pathResolver.buildVfsPathIndex(instanceId, exts));

        // VFS规则说明
        vfsCtx.put("rules", buildVfsRules());

        return vfsCtx;
    }

    /**
     * 构建VFS规则说明
     */
    private Map<String, Object> buildVfsRules() {
        Map<String, Object> rules = new LinkedHashMap<>();
        rules.put("storageLocation", "所有知识文件存储在流程实例VFS目录内(processInst/{instanceId}/.nlp-cache/)，不使用流程外部地址");
        rules.put("lifecycle", "知识随流程实例生命周期(创建→持久化→归档→删除)");
        rules.put("splitMerge", "流程版本分裂时.nlp-cache随版本clone，合并需human_confirm");
        rules.put("checkpoints", "关键操作前自动保存快照到activityInst/{activityId}/history/，支持回滚");
        rules.put("toolAccess", "使用read_process_knowledge/write_process_knowledge工具读写知识");
        return rules;
    }

    /**
     * 构建知识层级规则
     */
    private Map<String, Object> buildKnowledgeLayerRules() {
        Map<String, Object> rules = new LinkedHashMap<>();

        // 5级知识绑定
        Map<String, Object> bindingLevels = new LinkedHashMap<>();
        bindingLevels.put("1_flow", "流程级知识，所有活动共享，路径: .nlp-cache/flow-knowledge.json");
        bindingLevels.put("2_lane", "泳道级知识，同泳道活动共享，路径: .nlp-cache/lane-{id}-knowledge.json");
        bindingLevels.put("3_activity", "活动级知识，当前活动独享，路径: .nlp-cache/activity-{id}-knowledge.json");
        bindingLevels.put("4_page", "页面级知识，绑定当前.cls文件，路径: .nlp-cache/page-{className}.json");
        bindingLevels.put("5_conversation", "对话级知识，随会话生命周期，路径: .nlp-cache/conversation-{sessionId}.json");
        rules.put("bindingLevels", bindingLevels);

        // 5层读写规则
        Map<String, Object> readWriteRules = new LinkedHashMap<>();
        readWriteRules.put("INTENT", "READ_WRITE — 可读取意图映射，可写入分类结果");
        readWriteRules.put("ENTITY", "READ_WRITE — 可读取组件结构，可写入字段推断");
        readWriteRules.put("DESIGN", "READ — 只读布局规则");
        readWriteRules.put("QUALITY", "READ — 只读检查清单");
        readWriteRules.put("PROMPT", "READ — 只读提示词模板");
        rules.put("readWriteRules", readWriteRules);

        // 覆盖策略
        Map<String, Object> overridePolicy = new LinkedHashMap<>();
        overridePolicy.put("OVERRIDE", "子级覆盖父级同名key");
        overridePolicy.put("MERGE", "子级合并到父级（Map深度合并）");
        overridePolicy.put("APPEND", "子级追加到父级列表");
        rules.put("overridePolicy", overridePolicy);

        return rules;
    }

    /**
     * 构建流程执行规则
     */
    private Map<String, Object> buildProcessExecutionRules() {
        Map<String, Object> rules = new LinkedHashMap<>();

        // 路由模式
        Map<String, String> splitMode = new LinkedHashMap<>();
        splitMode.put("XOR_SPLIT", "排他走一条（按priority匹配第一条）");
        splitMode.put("AND_SPLIT", "并行走所有（所有出边同时走）");
        splitMode.put("COMPLEX_SPLIT", "条件走子集（所有condition匹配的出边都走）");
        rules.put("splitMode", splitMode);

        Map<String, String> joinMode = new LinkedHashMap<>();
        joinMode.put("XOR_JOIN", "任一到达触发");
        joinMode.put("AND_JOIN", "全部到达触发");
        rules.put("joinMode", joinMode);

        // 无匹配策略
        Map<String, String> noMatchPolicy = new LinkedHashMap<>();
        noMatchPolicy.put("FAIL", "终止流程");
        noMatchPolicy.put("RETRY_LAST", "重试上一节点（BACKWARD路由）");
        noMatchPolicy.put("SKIP", "跳过当前节点");
        noMatchPolicy.put("WAIT", "等待新输入（暂停）");
        rules.put("noMatchPolicy", noMatchPolicy);

        // 版本控制
        Map<String, String> versionControl = new LinkedHashMap<>();
        versionControl.put("split", "流程版本分裂时.nlp-cache随版本clone");
        versionControl.put("merge", "合并需human_confirm（知识冲突检测）");
        versionControl.put("history", "历史版本通过activityInst/{activityId}/history/保存");
        rules.put("versionControl", versionControl);

        return rules;
    }
}
