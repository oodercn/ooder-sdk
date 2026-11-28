package net.ooder.scene.skill.executor.adapter;

import net.ooder.skills.executor.SkillExecutor;
import net.ooder.skills.executor.SkillInvocation;
import net.ooder.skills.executor.SkillResult;
import net.ooder.scene.skill.registry.SkillCarrierKind;
import net.ooder.scene.skill.registry.SkillDefinitions;

import net.ooder.scene.action.ActionContext;
import net.ooder.scene.action.ActionExecutor;
import net.ooder.scene.action.ActionResult;
import net.ooder.scene.skill.unit.action.UnifiedAction;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * ★ S3 二期 二-2(2026-10-02)：{@code UnifiedAction} 载体的 {@link SkillExecutor} 适配器。
 *
 * <p><b>只读委托</b>：不复制状态、不改注册机制 —— 执行仍走
 * {@link ActionExecutor#execute(String, ActionContext)}（含其权限检查与审计事件发布），
 * 本类只做"参数装箱 / 结果折返"。**不绕过权限检查**：这是刻意选择，门面不得成为越权旁路。</p>
 *
 * <p><b>前置补丁</b>：{@code ActionExecutor} 原本**没有"列出全部动作"的 API**（S1 遗留缺口），
 * 二-2 先以 {@code default} 方法补 {@code getAllActions()}（对既有实现零破坏），
 * 实现类 {@code ActionExecutorImpl} 返回内部注册表副本；本适配器据此自述 {@link #skillIds()}。</p>
 *
 * <p><b>原生上下文</b>：动作用 {@code ActionContext}（sceneGroupId/userId/role/params），
 * 与 {@code NlpSkill} 的流程上下文不同 ⇒ {@link #requiresNativeContext()} 同样为 {@code true}，
 * 两类载体的原生上下文**各自独立**（门面只透传、不解释，这正是 {@code SkillInvocation.nativeContext} 的设计动因）。</p>
 */
@Component
public class UnifiedActionExecutorAdapter implements SkillExecutor {

    /** 适配器自身的登记 id（不等于任何具体 actionId）。 */
    public static final String ADAPTER_ID = "carrier-unified-action";

    private final ActionExecutor actionExecutor;

    public UnifiedActionExecutorAdapter(ActionExecutor actionExecutor) {
        this.actionExecutor = actionExecutor;
    }

    @Override
    public net.ooder.skills.api.SkillDefinition definition() {
        Map<String, String> b = new LinkedHashMap<>();
        b.put("carrier", "UnifiedAction");
        b.put("registrySize", String.valueOf(skillIds().size()));
        return SkillDefinitions.of(ADAPTER_ID, SkillCarrierKind.UNIFIED_ACTION,
                "UnifiedAction 载体适配器",
                "以 ActionExecutor 为后端的 SkillExecutor 门面（S3 二期 二-2）；动作用 ActionContext，执行仍走权限检查与审计",
                ActionExecutor.class.getName(), b);
    }

    @Override
    public Set<String> skillIds() {
        Set<String> ids = new LinkedHashSet<>();
        for (UnifiedAction a : actionExecutor.getAllActions()) {
            if (a.getActionId() != null) ids.add(a.getActionId());
        }
        return Collections.unmodifiableSet(ids);
    }

    @Override
    public boolean requiresNativeContext() {
        return true;
    }

    @Override
    public SkillResult execute(SkillInvocation invocation) {
        String actionId = invocation.skillId();
        if (ADAPTER_ID.equals(actionId)) {
            return SkillResult.fail("需指定具体 actionId（如 snapshot.list），当前传入的是适配器 id");
        }
        if (actionExecutor.getAction(actionId) == null) {
            return SkillResult.fail("未注册的动作: " + actionId);
        }
        ActionContext ctx = invocation.nativeContextAs(ActionContext.class);
        if (ctx == null) {
            return SkillResult.fail("UnifiedAction 需 ActionContext（nativeContext=ActionContext，含 sceneGroupId/userId/role/params）");
        }
        try {
            ActionResult r = actionExecutor.execute(actionId, ctx);
            return (r != null && r.isSuccess())
                    ? SkillResult.ok(r)
                    : SkillResult.fail("动作执行失败: " + (r != null ? (r.getErrorCode() + " / " + r) : "null result"));
        } catch (Throwable t) {
            return SkillResult.fail("动作执行异常: " + t);
        }
    }
}
