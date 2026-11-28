package net.ooder.scene.skill;

import net.ooder.scene.skill.unit.nlp.NlpSkill;

import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.execution.SkillExecutionContext;
import net.ooder.scene.flow.instance.SkillExecutionSummary;
import net.ooder.scene.WorkMode;
import net.ooder.scene.context.NlpProcessContext;
import net.ooder.scene.workflow.NodeResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.ooder.sdk.llm.tool.impl.ExtensionPointRegistry;
import net.ooder.scene.context.NlpResolutionContextVfsHelper;

/**
 * NlpSkill适配器基类 - 桥接 PipelineContext/PipelineResult ↔ Map<String,Object> 上下文。
 * 子类只需实现 executeNlp(PipelineContext, PipelineResult) 方法。
 */
public abstract class NlpSkillAdapter implements NlpSkill {

    protected static final Logger log = LoggerFactory.getLogger(NlpSkillAdapter.class);

    /**
     * 从ExtensionPointRegistry延迟获取Step实例。
     * ★ 修复：Steps注册在 NlpPipelineStep.class 类型下（见 NlpDesignPlugin），
     *   需要先按 NlpPipelineStep.class 查找，再过滤具体类型。
     */
    @SuppressWarnings("unchecked")
    protected <T> T getStep(Class<T> stepClass) {
        try {
            Class<?> registryClass = Class.forName("net.ooder.sdk.llm.tool.impl.ExtensionPointRegistry");
            java.lang.reflect.Method getInstance = registryClass.getMethod("getInstance");
            Object registry = getInstance.invoke(null);
            // ★ 先按 NlpPipelineStep.class 查找（Steps实际注册的类型）
            Class<?> nlpPipelineStepClass = Class.forName("net.ooder.sdk.nlp.pipeline.NlpPipelineStep");
            java.lang.reflect.Method getExtensions = registryClass.getMethod("getExtensions", Class.class);
            List<?> extensions = (List<?>) getExtensions.invoke(registry, nlpPipelineStepClass);
            if (extensions != null && !extensions.isEmpty()) {
                for (Object ext : extensions) {
                    if (stepClass.isInstance(ext)) {
                        return (T) ext;
                    }
                }
            }
            // 兜底：也尝试直接按 stepClass 查找（兼容直接注册具体类型的场景）
            List<?> directExtensions = (List<?>) getExtensions.invoke(registry, stepClass);
            if (directExtensions != null && !directExtensions.isEmpty()) {
                for (Object ext : directExtensions) {
                    if (stepClass.isInstance(ext)) {
                        return (T) ext;
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Failed to get step from ExtensionPointRegistry: {}", e.getMessage());
        }
        return null;
    }

    // ===== ★ 技能便捷方法 — 替代硬编码 ActivityDefId =====

    /** 当前执行上下文 — 子类可通过此访问ProcessDefinition */
    protected SkillExecutionContext currentExecContext;

    /** 当前活动ID — 子类无需硬编码自己ID */
    protected String currentActivityId;

    @Override
    public Map<String, Object> execute(SkillExecutionContext execContext) {
        long startMs = System.currentTimeMillis();
        ActivityDefinition definition = execContext.getActivityDefinition();
        Map<String, Object> context = execContext.getRawContext();
        String skillId = definition.getSkillId();

        // ★ 缓存执行上下文和活动ID，供便捷方法使用
        this.currentExecContext = execContext;
        this.currentActivityId = definition.getActivityId();

        // ★ 使用 NlpSkillContextHelper 进行完整的 Map→PipelineContext/PipelineResult 转换
        // NlpProcessContext.toPipelineContext() 字段不全，缺少 userId/sceneId/llmProvider 等
        PipelineContext ctx = NlpSkillContextHelper.toPipelineContext(context);
        PipelineResult res = NlpSkillContextHelper.toPipelineResult(context);

        // ★★★ D2修复 (2026-07-28): 从VFS懒加载NlpResolutionContext
        // 根因: 跨子流程传播时Map顶级key可能缺少fieldEnglishNames等字段
        // 解决: 通过VFS路径引用原始数据，一次性apply到PipelineResult
        String resolutionVfsPath = context != null ? (String) context.get("_resolutionContextVfsPath") : null;
        if (resolutionVfsPath != null && !resolutionVfsPath.isEmpty()) {
            try {
                net.ooder.sdk.nlp.context.NlpResolutionContext resolutionCtx =
                    net.ooder.scene.context.NlpResolutionContextVfsHelper.load(resolutionVfsPath);
                if (resolutionCtx != null) {
                    // 仅补充PipelineResult中缺失的字段（不覆盖已有值）
                    resolutionCtx.applyTo(res);
                    log.info("[NlpSkillAdapter] D2修复: 从VFS加载NlpResolutionContext, vfsPath={}, isComplete={}",
                        resolutionVfsPath, resolutionCtx.isComplete());
                }
            } catch (Exception ex) {
                log.warn("[NlpSkillAdapter] D2修复VFS加载失败: {}", ex.getMessage());
            }
        }

        // ★★★ DIAG (2026-07-27): 追踪 query 丢失根因
        // 现象: ee_module_info_extract 收到 query=null，导致 moduleName=null，RadProjectIntegrator 被跳过
        Object ctxQueryRaw = context != null ? context.get("query") : null;
        log.info("[NlpSkillAdapter-DIAG] skillId={} | context.hasQuery={} ctxQueryNull={} ctxQueryLen={} | ctx.getQuery()={}",
            skillId,
            context != null && context.containsKey("query"),
            ctxQueryRaw == null,
            ctxQueryRaw != null ? String.valueOf(ctxQueryRaw).length() : -1,
            ctx.getQuery() != null ? ("len=" + ctx.getQuery().length()) : "null");

        // 注入Step.execute()中的extensions字段
        String workMode = ctx.getWorkMode();
        if (workMode == null) workMode = WorkMode.ARCHITECT.code();
        ctx.getExtensions().put("_workMode", workMode);
        // ★★★ Loop修复 (2026-07-27): query 兜底 — 若 ctx.getQuery()=null 但 context 有 "query"，重新设置
        // 根因: 某些路径下 PipelineContext.query 丢失，但 Map context 仍有 "query" 键值
        if (ctx.getQuery() == null && ctxQueryRaw != null && ctxQueryRaw instanceof String) {
            ctx.setQuery((String) ctxQueryRaw);
            log.info("[NlpSkillAdapter-DIAG] ★ query 兜底恢复: skillId={}, queryLen={}", skillId, ((String) ctxQueryRaw).length());
        }
        ctx.getExtensions().put("_query", ctx.getQuery());

        injectExtensions(ctx, definition);

        if (log.isDebugEnabled()) {
            log.debug("[NlpSkillAdapter] Executing skill: id={}, query={}, workMode={}, intent={}",
                skillId, ctx.getQuery(), workMode, res.getIntent());
        }

        NodeResult result = executeNlp(ctx, res);

        // ★ 将 PipelineContext/PipelineResult 完整写回 Map（使用Helper确保所有字段同步）
        NlpSkillContextHelper.fromPipelineContext(ctx, res, context);

        long elapsed = System.currentTimeMillis() - startMs;

        // ★★★ Loop修复#12 (2026-07-21): 将 NLP skill 执行产生的工具调用记录/产出物/LLM上下文摘要
        // 同步到 context 顶级 key (_fcLoopHistory / _llmContextSummary / _artifacts)。
        // 根因: NLP 子流程不走 FC-Loop 路径，BaseChatScene.persistFcLoopResultToWorkflow 不被调用，
        // 但 SkillFlowEngine.writeExecutionSummary 从 WORKING 层读取顶级 _fcLoopHistory/_artifacts，
        // 导致 toolCalls=0, artifacts=0, llmContextSummary=null，最终前端 DOM 渲染为空。
        // 修复: NlpSkillAdapter 在 executeNlp() 后从 ctx.extensions 提取 NLP 执行结果，
        // 构造工具调用记录/产出物写入 context 顶级 key，供 writeExecutionSummary 读取。
        collectSkillExecutionArtifacts(ctx, res, context, skillId, elapsed);

        // ★★★ Loop修复#21审计日志(2026-07-21): 戳入关键路径日志，定位 toolCalls=0 根因
        // 关键审计点：collectSkillExecutionArtifacts 是否真的写入了 _fcLoopHistory？
        int ctxToolCallsSize = 0;
        Object ctxFcHist = context.get("_fcLoopHistory");
        if (ctxFcHist instanceof List) {
            ctxToolCallsSize = ((List<?>) ctxFcHist).size();
        }
        log.info("[NlpSkillAdapter-AUDIT] skillId={} activityId={} elapsed={}ms | "
                + "exts.keys={}_count={} has_llmResponse={} has_llmStreamFailed={} has_llmFallbackPrompt={} | "
                + "context._fcLoopHistory.size={} context._artifacts.exists={} | "
                + "res.genJson.exists={} res.className.exists={}",
            skillId, definition.getActivityId(), elapsed,
            ctx.getExtensions() != null ? ctx.getExtensions().keySet() : "null",
            ctx.getExtensions() != null ? ctx.getExtensions().size() : 0,
            ctx.getExtensions() != null && ctx.getExtensions().containsKey("_llmResponse"),
            ctx.getExtensions() != null && ctx.getExtensions().containsKey("_llmStreamFailed"),
            ctx.getExtensions() != null && ctx.getExtensions().containsKey("_llmFallbackPrompt"),
            ctxToolCallsSize,
            context.containsKey("_artifacts"),
            res.getGenJson() != null && !res.getGenJson().isEmpty(),
            res.getClassName() != null && !res.getClassName().isEmpty());

        if (result.isSuccess()) {
            log.info("[NlpSkillAdapter] Skill completed: id={}, elapsed={}ms, intent={}, componentType={}, branch={}",
                skillId, elapsed, res.getIntent(), res.getComponentType(), result.getGatewayBranch());
        } else {
            log.warn("[NlpSkillAdapter] Skill FAILED: id={}, elapsed={}ms, error={}",
                skillId, elapsed, result.getError());
        }

        Map<String, Object> output = new HashMap<>();
        output.put("nodeResult", result);
        output.put("activityId", definition.getActivityId());
        output.put("intent", res.getIntent());
        output.put("componentType", res.getComponentType());
        output.put("moduleName", res.getModuleName());
        if (result.getGatewayBranch() != null) {
            output.put("branch", result.getGatewayBranch());
        }
        // ★ Loop修复#12: 同步顶级 key 到 output，供 mergeActivityOutput 合并到 instance.context
        // mergeActivityOutput 会把 output 中除 nodeResult/activityId 外的所有 key 写入 instance.context
        if (context.containsKey("_fcLoopHistory")) {
            output.put("_fcLoopHistory", context.get("_fcLoopHistory"));
        }
        if (context.containsKey("_llmContextSummary")) {
            output.put("_llmContextSummary", context.get("_llmContextSummary"));
        }
        if (context.containsKey("_artifacts")) {
            output.put("_artifacts", context.get("_artifacts"));
        }
        return output;
    }

    protected void injectExtensions(PipelineContext ctx, ActivityDefinition definition) {
        // 从ActivityDefinition.config注入到PipelineContext.extensions
        Map<String, Object> config = definition.getConfig();
        if (config != null) {
            ctx.getExtensions().putAll(config);
        }
    }

    /**
     * ★★★ Loop修复#12 (2026-07-21): 收集 NLP skill 执行产生的工具调用/产出物/LLM上下文摘要。
     *
     * <p>根据 skillId 与 PipelineContext.extensions 状态，识别 NLP 执行场景并构造相应的记录，
     * 写入 context 顶级 key（_fcLoopHistory / _artifacts / _llmContextSummary），
     * 供 SkillFlowEngine.writeExecutionSummary 从 WORKING 层读取后注入 flow_step 事件。</p>
     *
     * <p>支持识别的场景：</p>
     * <ul>
     *   <li>lf_llm_stream_call: ctx.extensions._llmResponse / _llmStreamFailed / _llmProvider</li>
     *   <li>lf_resolve_llm_config: ctx.extensions._llmProvider / _llmConfig / _llmProviderUnavailable</li>
     *   <li>lf_apply_llm_response: res.genJson / res.className / res.modulePath</li>
     *   <li>lf_persist_flywheel: 仅记录 toolCall</li>
     *   <li>lf_build_fallback_prompt: ctx.extensions._llmFallbackPrompt</li>
     *   <li>lf_is_fallback_needed: 网关判断（无 LLM 调用）</li>
     * </ul>
     */
    protected void collectSkillExecutionArtifacts(PipelineContext ctx, PipelineResult res,
                                                   Map<String, Object> context,
                                                   String skillId, long elapsedMs) {
        Map<String, Object> exts = ctx.getExtensions();
        List<Map<String, Object>> toolCalls = new ArrayList<>();
        List<Map<String, Object>> artifacts = new ArrayList<>();
        StringBuilder llmCtxSummary = new StringBuilder();

        // 1. 识别 LLM 流式调用 (lf_llm_stream_call)
        if (exts.containsKey("_llmResponse") || exts.containsKey("_llmStreamFailed")) {
            Map<String, Object> call = new LinkedHashMap<>();
            call.put("tool", "llm_stream_call");
            boolean success = !exts.containsKey("_llmStreamFailed");
            call.put("success", success);
            call.put("durationMs", elapsedMs);
            if (!success) {
                String reason = res.getQualityResult() != null
                    ? res.getQualityResult().getLlmFallbackReason() : null;
                call.put("error", reason != null ? reason : "stream_failed");
            }
            Object llmResp = exts.get("_llmResponse");
            if (llmResp != null) {
                String respStr = llmResp.toString();
                if (respStr.length() > 200) respStr = respStr.substring(0, 200) + "...";
                call.put("resultSummary", respStr);
            }
            toolCalls.add(call);

            // LLM 上下文摘要
            Object provider = exts.get("_llmProvider");
            if (provider != null) {
                llmCtxSummary.append("Provider: ").append(provider.getClass().getSimpleName());
            }
        }

        // 2. 识别 LLM 配置解析 (lf_resolve_llm_config)
        if (exts.containsKey("_llmConfig") && !exts.containsKey("_llmResponse")) {
            Map<String, Object> call = new LinkedHashMap<>();
            call.put("tool", "resolve_llm_config");
            boolean providerUnavailable = Boolean.TRUE.equals(exts.get("_llmProviderUnavailable"));
            call.put("success", !providerUnavailable);
            call.put("durationMs", elapsedMs);
            Object provider = exts.get("_llmProvider");
            call.put("resultSummary", provider != null
                ? "provider=" + provider.getClass().getSimpleName()
                : "provider unavailable");
            toolCalls.add(call);
        }

        // 3. 识别构建兜底提示词 (lf_build_fallback_prompt)
        if (exts.containsKey("_llmFallbackPrompt") && !exts.containsKey("_llmResponse")) {
            Map<String, Object> call = new LinkedHashMap<>();
            call.put("tool", "build_fallback_prompt");
            call.put("success", true);
            call.put("durationMs", elapsedMs);
            Object prompt = exts.get("_llmFallbackPrompt");
            if (prompt != null) {
                String promptStr = prompt.toString();
                if (promptStr.length() > 120) promptStr = promptStr.substring(0, 120) + "...";
                call.put("resultSummary", "prompt length=" + prompt.toString().length());
            }
            toolCalls.add(call);
        }

        // 4. 识别 LLM 响应应用 (lf_apply_llm_response) — 产出物为 genJson/className
        // ★★★ 修复(2026-08-10): genJson 设计数据最终落盘为 .cls 文件
        //   根因: genJson 是 LLM 生成的设计数据(JSON 载荷),通过后序流程保存为 .cls 文件
        //   (RadProjectIntegrator.integrate → engineService.saveModule)。
        //   落盘路径由 className 决定: className.replace('.', '/') + ".cls"
        // ★★★ P0/audit(2026-08-14): className 为空时禁止降级固定文件名 genJson.cls
        //   根因: 旧逻辑 className=null 时生成 "genJson.cls" 假路径, 前端交付物展示虚假文件,
        //   且所有活动产物同名导致产出物无法追溯。
        //   修复: 1) 先从 genJson 字符串内提取 className(view.Em)
        //        2) 仍为空 → 记录ERROR并抛错(产出物唯一路径不可规划, 禁止降级)
        if (res.getGenJson() != null && !res.getGenJson().isEmpty()) {
            String clsName = res.getClassName() != null ? res.getClassName() : "";
            // ★★★ className 兜底提取: 从 genJson 字符串内解析 className 字段
            if (clsName.isEmpty()) {
                try {
                    com.alibaba.fastjson2.JSONObject genObj = com.alibaba.fastjson2.JSON.parseObject(res.getGenJson());
                    if (genObj != null) {
                        String genClassName = genObj.getString("className");
                        if (genClassName != null && !genClassName.trim().isEmpty()) {
                            clsName = genClassName.trim();
                            // 同步回填 res, 保证后续步骤可复用
                            res.setClassName(clsName);
                        }
                    }
                } catch (Exception gnEx) {
                    log.debug("[NlpSkillAdapter] 从genJson提取className失败: {}", gnEx.getMessage());
                }
            }
            // ★★★ className 兜底提取2: moduleName 推导(view.{ModuleName}) — 概要名称兜底
            if (clsName.isEmpty() && res.getModuleName() != null && !res.getModuleName().isEmpty()) {
                clsName = "view." + res.getModuleName().trim();
                res.setClassName(clsName);
                log.info("[NlpSkillAdapter] ★ className由moduleName推导: {}", clsName);
            }
            // ★★★ 禁止降级: className 缺失时抛出错误, 而不是生成 genJson.cls 假路径
            if (clsName.isEmpty()) {
                log.error("[NlpSkillAdapter] ★★★ 产出物路径规划失败: activityId={} genJson存在但className缺失 " +
                    "(LLM响应/genJson/moduleName均无法推导), 禁止降级固定文件名 genJson.cls — 抛错中止",
                    currentActivityId);
                throw new IllegalStateException(
                    "产出物路径规划失败: genJson 存在但 className 缺失(LLM响应/genJson/moduleName均无法推导), " +
                    "禁止降级为固定文件名 genJson.cls; activityId=" + currentActivityId);
            }
            Map<String, Object> artifact = new LinkedHashMap<>();
            artifact.put("type", "genJson");
            // ★★★ 构建预期 .cls 路径: "view.Studio" → "view/Studio.cls"
            String clsPath = clsName.replace('.', '/') + ".cls";
            artifact.put("path", clsPath);
            // ★★★ 从 clsPath 提取文件名: "view/Studio.cls" → "Studio.cls"
            String fileName = clsPath;
            int lastSlash = clsPath.lastIndexOf('/');
            if (lastSlash >= 0) fileName = clsPath.substring(lastSlash + 1);
            artifact.put("title", fileName + " (设计数据)");
            artifact.put("action", "created");
            // ★★★ P0/audit(2026-08-14): 生产者标识 + 生产时间
            artifact.put("producer", "nlp_pipeline");
            artifact.put("createdAt", System.currentTimeMillis());
            String genJson = res.getGenJson();
            artifact.put("content", genJson.length() > 200
                ? genJson.substring(0, 200) + "..." : genJson);
            artifacts.add(artifact);
        }
        if (res.getClassName() != null && !res.getClassName().isEmpty()) {
            Map<String, Object> artifact = new LinkedHashMap<>();
            artifact.put("type", "className");
            String modulePath = res.getModulePath() != null && !res.getModulePath().isEmpty()
                ? res.getModulePath() : res.getClassName();
            artifact.put("path", modulePath);
            artifact.put("action", "created");
            // ★★★ 新增(2026-08-09): 从path提取文件名填充title(与ArtifactInfo构造器规则一致)
            artifact.put("title", SkillExecutionSummary.extractTitleFromPath(modulePath));
            artifacts.add(artifact);
        }

        // 5. 通用兜底：根据 skillId 记录 toolCall（确保每个 TASK 活动至少有一条 toolCall 记录）
        if (toolCalls.isEmpty() && skillId != null && skillId.startsWith("lf_")) {
            Map<String, Object> call = new LinkedHashMap<>();
            call.put("tool", skillId);
            call.put("success", true);
            call.put("durationMs", elapsedMs);
            call.put("resultSummary", "skill executed");
            toolCalls.add(call);
        }

        // 6. 写入 context 顶级 key（合并已有）
        if (!toolCalls.isEmpty()) {
            mergeListEntry(context, "_fcLoopHistory", toolCalls);
        }
        if (!artifacts.isEmpty()) {
            mergeListEntry(context, "_artifacts", artifacts);
        }
        if (llmCtxSummary.length() > 0) {
            context.put("_llmContextSummary", llmCtxSummary.toString());
        }
    }

    /**
     * 合并 List 类型的 context 顶级 key，保留已有记录。
     *
     * <p>★★★ P0/audit(2026-08-14): _artifacts 按 (path, action, type) 复合去重。
     * 根因: 子流程内多个 TASK 活动(如 lf_is_fallback_needed → lf_apply_llm_response)各自
     * collectSkillExecutionArtifacts, genJson 设计数据在 className 缺失时 path 为空,
     * 旧逻辑 addAll 不去重导致同一条 genJson 产物随活动累积(实测 24 条重复)。
     * 修复: 去重键 (path, action, type) 三者相同视为重复。</p>
     */
    @SuppressWarnings("unchecked")
    private void mergeListEntry(Map<String, Object> context, String key,
                                 List<Map<String, Object>> newEntries) {
        List<Map<String, Object>> target = new ArrayList<>();
        Object existing = context.get(key);
        if (existing instanceof List) {
            try {
                target.addAll((List<Map<String, Object>>) existing);
            } catch (Exception ignored) {
                // 类型不匹配，重建
            }
        }
        if ("_artifacts".equals(key)) {
            for (Map<String, Object> newEntry : newEntries) {
                boolean dup = target.stream().anyMatch(t -> {
                    if (!(t instanceof Map)) return false;
                    return java.util.Objects.equals(t.get("path"), newEntry.get("path"))
                        && java.util.Objects.equals(t.get("action"), newEntry.get("action"))
                        && java.util.Objects.equals(t.get("type"), newEntry.get("type"));
                });
                if (!dup) target.add(newEntry);
            }
        } else {
            target.addAll(newEntries);
        }
        context.put(key, target);
    }

    /** ★ 创建成功结果 — 使用当前活动ID，无需硬编码 */
    protected NodeResult success() {
        return NodeResult.success(currentActivityId);
    }

    /** ★ 创建分支结果 — 使用当前活动ID */
    protected NodeResult branch(String branchName) {
        return NodeResult.branch(currentActivityId, branchName);
    }

    /** ★ 创建失败结果 — 使用当前活动ID */
    protected NodeResult failure(String error) {
        return NodeResult.failure(currentActivityId, error);
    }

    /** ★ 获取当前流程定义 — 子类可按扩展属性查找活动定义(仅限定义信息读取) */
    protected ProcessDefinition getProcessDefinition() {
        return currentExecContext != null ? currentExecContext.getProcessDefinition() : null;
    }

    /** ★ 按扩展属性查找活动定义 — 替代硬编码 ActivityDefId.XXX.id()（仅限定义信息读取） */
    protected ActivityDefinition findActivityByExtension(String key, Object value) {
        if (currentExecContext == null) return null;
        List<ActivityDefinition> results = currentExecContext.findActivitiesByExtension(key, value);
        return results.isEmpty() ? null : results.get(0);
    }

    /** ★ 按标签查找活动定义（仅限定义信息读取） */
    protected List<ActivityDefinition> findActivitiesByTag(String tag) {
        if (currentExecContext == null) return java.util.Collections.emptyList();
        return currentExecContext.findActivitiesByTag(tag);
    }

    /** 子类实现：执行NLP逻辑 */
    protected abstract NodeResult executeNlp(PipelineContext ctx, PipelineResult res);
}
