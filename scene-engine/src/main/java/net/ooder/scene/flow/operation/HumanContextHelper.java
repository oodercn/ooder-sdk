package net.ooder.scene.flow.operation;

import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.instance.ProcessInstance;

import java.util.Map;

/**
 * ★★★ P2-4 重构(2026-07-27): HUMAN 模式上下文写入公共工具类
 *
 * <p><b>背景</b>: 原 {@code writeHumanModeContext} 与 {@code copyIfPresent} 在两处重复定义:</p>
 * <ul>
 *   <li>{@code HumanEscalationService.writeHumanModeContext} (public, 注入版)</li>
 *   <li>{@code ActivityDispatcher.writeHumanModeContext} (private, 内部版)</li>
 * </ul>
 *
 * <p>两者逻辑完全一致 — 按 {@link ActivityDefinition.HumanMode} 将活动 config 中的专属字段
 * 注入流程上下文。</p>
 *
 * <h3>★ PA-18（2026-09-11 属性体系对齐）—— 消费方现状声明（重要）：</h3>
 * <p>本类写入的 {@code _} 前缀键（{@code _formFields/_requiredFormFields/_approvers/
 * _approvalLevel/_approvalActions/_approvalTimeout/_delegateTargets/_delegateMode/
 * _delegateOptions/_h2aConfig/_withdrawEnabled}）<b>当前没有运行时读取方</b>：
 * 前端渲染 form/approval/delegate 面板走的是**事件载荷通道**
 * （{@link net.ooder.scene.flow.internal.HumanBehaviorAssembler#attach} → {@code human_confirm} /
 * {@code flow_step} 事件，键名不带 {@code _} 前缀）。</p>
 *
 * <p>保留原因（未直接删除）：① 流程实例 context 可能被外部／插件侧读取，删除前需确认无外部依赖；
 * ② 本类同时承载 {@link #copyIfPresent} 公共工具。若确认无外部读取，可连同
 * {@code scene-engine} 的 {@code HumanBehaviorDelegationTest} 对应用例一并删除，以消除重复通道。</p>
 *
 * <h3>写入规则：</h3>
 * <ul>
 *   <li>FORM — _formFields (字段定义, 优先 formSchema 后 fields), _formSubmitEndpoint, _requiredFormFields</li>
 *   <li>APPROVAL — _approvers (审批人列表), _approvalLevel, _approvalActions, _approvalTimeout</li>
 *   <li>DELEGATE — _delegateTargets (委托目标), _delegateMode (H2A/H2H/H2T), _delegateOptions,
 *       _h2aConfig, _withdrawEnabled</li>
 *   <li>CONFIRM/EXCEPTION_INTERVENTION — 无额外标记，使用通用 confirm 流程</li>
 * </ul>
 *
 * <p><b>线程安全</b>: 纯静态方法，无共享可变状态。所有操作基于入参 instance/actDef 的 context map，
 * 调用方需自行保证并发可见性 (流程实例通常单线程推进)。</p>
 *
 * @author ooder
 * @since 2.3
 * @see HumanOperationEngine
 * @see net.ooder.scene.flow.internal.HumanEscalationService
 * @see net.ooder.scene.flow.internal.ActivityDispatcher
 */
public final class HumanContextHelper {

    /** 工具类禁止实例化 */
    private HumanContextHelper() {
    }

    /**
     * 按 humanMode 将活动配置中的专属字段注入流程上下文。
     *
     * <p>不同 humanMode 携带不同的配置数据到上下文，供前端渲染对应面板
     * (confirm_panel/form_panel/approval_panel/delegate_panel) 与
     * {@link HumanOperationEngine} 校验。</p>
     *
     * @param instance   流程实例（context 被写入）；若为 null 直接返回
     * @param actDef     活动定义（config 被读取）；若为 null 或 config 为空直接返回
     * @param humanMode  人工模式；null 视为 CONFIRM (无额外标记)
     */
    public static void writeHumanModeContext(ProcessInstance instance, ActivityDefinition actDef,
                                             ActivityDefinition.HumanMode humanMode) {
        if (instance == null || actDef == null) return;
        Map<String, Object> actConfig = actDef.getConfig();
        if (actConfig == null) return;
        Map<String, Object> ctx = instance.getContext();
        if (ctx == null) return;

        if (humanMode == null) {
            humanMode = ActivityDefinition.HumanMode.CONFIRM;
        }

        switch (humanMode) {
            case FORM:
                // ★ 对齐修复(2026-09-05 审计): 先 fields 后 formSchema —— 两者同现时 formSchema 胜出。
                //   依据: 前端事件侧优先级为 confirmData.formSchema || confirmData.fields (NlpChatInlineFlow.js:7410)，
                //   原顺序(fields后拷贝)导致 context 侧 fields 反向覆盖 schema，与事件侧优先级相反。
                // ★ F-D7(2026-09-05): _formSubmitEndpoint 删除（伪配置，全链无消费者）。
                copyIfPresent(actConfig, ctx, "fields", "_formFields");
                copyIfPresent(actConfig, ctx, "formSchema", "_formFields");
                copyIfPresent(actConfig, ctx, "requiredFields", "_requiredFormFields");
                break;
            case APPROVAL:
                copyIfPresent(actConfig, ctx, "approvers", "_approvers");
                copyIfPresent(actConfig, ctx, "approvalLevel", "_approvalLevel");
                copyIfPresent(actConfig, ctx, "approvalActions", "_approvalActions");
                copyIfPresent(actConfig, ctx, "approvalTimeout", "_approvalTimeout");
                break;
            case DELEGATE:
                copyIfPresent(actConfig, ctx, "delegateTargets", "_delegateTargets");
                copyIfPresent(actConfig, ctx, "delegateMode", "_delegateMode");
                copyIfPresent(actConfig, ctx, "delegateOptions", "_delegateOptions");
                copyIfPresent(actConfig, ctx, "h2aConfig", "_h2aConfig");
                copyIfPresent(actConfig, ctx, "withdrawEnabled", "_withdrawEnabled");
                break;
            case CONFIRM:
            case EXCEPTION_INTERVENTION:
            default:
                // 通用 confirm 流程，无需额外标记
                break;
        }
    }

    /**
     * 从 src 复制字段到 dst（仅在源存在且非 null 时）。
     *
     * @param src    源 map (活动 config)
     * @param dst    目标 map (流程 context)
     * @param srcKey 源键名
     * @param dstKey 目标键名
     */
    public static void copyIfPresent(Map<String, Object> src, Map<String, Object> dst,
                                     String srcKey, String dstKey) {
        if (src == null || dst == null) return;
        Object v = src.get(srcKey);
        if (v != null) {
            dst.put(dstKey, v);
        }
    }
}
