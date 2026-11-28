package net.ooder.scene.skill;

import net.ooder.scene.flow.LlmAgentDelegate;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.execution.SkillExecutionContext;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.scene.workflow.NodeResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

/**
 * 流程通用适配器 — 让Skill通过LlmAgentDelegate统一获取LLM调用能力。
 *
 * <p>核心设计：</p>
 * <ul>
 *   <li>所有需要LLM调用的Step统一通过actInstance.getLlmDelegate()获取LLM委托</li>
 *   <li>Step不再直接依赖LlmProvider/UnifiedLlmService/NlpMetaJsonGenerator</li>
 *   <li>流程引擎负责构建LLM执行环境（守卫、上下文注入、工具注册）</li>
 *   <li>Step只需关注业务逻辑：准备prompt → 调用delegate → 解析response → 推进流程</li>
 * </ul>
 *
 * <h3>使用模式：</h3>
 * <pre>
 * // Level 1: 直接调用LLM
 * LlmAgentDelegate llm = getLlmDelegate(context);
 * LlmAgentDelegate.LlmResponse resp = llm.chatWithContext(prompt, params);
 *
 * // Level 2: 带工具的FC-Loop
 * LlmAgentDelegate.LlmResponse resp = llm.withTools()
 *     .addTool("tool1", "desc1", schema1)
 *     .maxRounds(3)
 *     .systemPrompt("你是...")
 *     .execute(userPrompt);
 *
 * // Level 3: 触发子流程
 * LlmAgentDelegate.SubProcessResult result = llm.executeSubProcess(
 *     "rad-scene", inputContext);
 * </pre>
 *
 * @author Ooder Team
 * @since 3.0.0
 */
public abstract class LlmSkillDelegateAdapter extends NlpSkillAdapter {

    protected static final Logger log = LoggerFactory.getLogger(LlmSkillDelegateAdapter.class);

    /**
     * ★ 从PipelineContext中提取LlmAgentDelegate
     *
     * <p>调用链：PipelineContext.extensions → _llmDelegate</p>
     */
    protected LlmAgentDelegate getLlmDelegate(PipelineContext ctx) {
        Object delegate = ctx.getExtensions().get("_llmDelegate");
        if (delegate instanceof LlmAgentDelegate) {
            return (LlmAgentDelegate) delegate;
        }
        log.warn("[LlmSkillDelegateAdapter] LlmAgentDelegate未注入，LLM调用将不可用: skillId={}", getSkillId());
        return null;
    }

    /**
     * ★ 从Map<String,Object>上下文中提取LlmAgentDelegate
     */
    protected LlmAgentDelegate getLlmDelegateFromContext(Map<String, Object> context) {
        Object delegate = context.get("_llmDelegate");
        if (delegate instanceof LlmAgentDelegate) {
            return (LlmAgentDelegate) delegate;
        }
        return null;
    }

    /**
     * ★ 安全调用LLM — 捕获异常并降级
     *
     * @param llmDelegate LLM委托
     * @param prompt      提示词
     * @param params      参数
     * @return LLM响应，失败时返回null
     */
    protected LlmAgentDelegate.LlmResponse safeChat(LlmAgentDelegate llmDelegate, String prompt, Map<String, Object> params) {
        if (llmDelegate == null || !llmDelegate.isAvailable()) {
            log.warn("[LlmSkillDelegateAdapter] LLM不可用，跳过LLM调用: skillId={}", getSkillId());
            return null;
        }
        try {
            return llmDelegate.chatWithContext(prompt, params);
        } catch (Exception e) {
            log.error("[LlmSkillDelegateAdapter] LLM调用失败: skillId={}, error={}", getSkillId(), e.getMessage());
            return null;
        }
    }

    /**
     * ★ 安全调用带工具的LLM — 捕获异常并降级
     */
    protected LlmAgentDelegate.LlmResponse safeChatWithTools(LlmAgentDelegate llmDelegate,
                                                               String systemPrompt,
                                                               String userPrompt,
                                                               List<LlmAgentDelegate.ToolDef> tools,
                                                               int maxRounds) {
        if (llmDelegate == null || !llmDelegate.isAvailable()) {
            log.warn("[LlmSkillDelegateAdapter] LLM不可用，跳过工具调用: skillId={}", getSkillId());
            return null;
        }
        try {
            LlmAgentDelegate.LlmCallBuilder builder = llmDelegate.withTools()
                .systemPrompt(systemPrompt)
                .maxRounds(maxRounds);
            if (tools != null) {
                builder.addTools(tools);
            }
            return builder.execute(userPrompt);
        } catch (Exception e) {
            log.error("[LlmSkillDelegateAdapter] LLM工具调用失败: skillId={}, error={}", getSkillId(), e.getMessage());
            return null;
        }
    }

    @Override
    protected void injectExtensions(PipelineContext ctx, ActivityDefinition definition) {
        super.injectExtensions(ctx, definition);
        // ★ 注入ActivityDefinition引用，让子类可以访问LlmDelegate
        ctx.getExtensions().put("_activityDefinition", definition);
    }

    /**
     * ★ 将LlmAgentDelegate注入到PipelineContext中
     * — 在NlpSkillAdapter.execute()中自动调用
     */
    protected void injectLlmDelegate(PipelineContext ctx, Map<String, Object> context) {
        Object delegate = context.get("_llmDelegate");
        if (delegate instanceof LlmAgentDelegate) {
            ctx.getExtensions().put("_llmDelegate", delegate);
        }
    }

    @Override
    public Map<String, Object> execute(SkillExecutionContext execContext) {
        // ★ 在执行前注入LlmDelegate
        Map<String, Object> context = execContext.getRawContext();
        PipelineContext ctx = NlpSkillContextHelper.toPipelineContext(context);
        injectLlmDelegate(ctx, context);
        // 将更新后的ctx写回
        context.put("extensions", new HashMap<>(ctx.getExtensions()));

        // 调用父类执行逻辑
        return super.execute(execContext);
    }
}
