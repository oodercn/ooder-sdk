package net.ooder.skills.executor;

import java.util.Collections;
import java.util.Set;

/**
 * ★ S3-二期 三-1(2026-10-07)：**统一编排门面（编排族契约）**。
 *
 * <h3>为什么"能力族"与"编排族"要分开归一</h3>
 * <p>全平台五套载体里，四套是**可被调用的能力**（有入参、有产出、可寻址）：
 * {@code ToolUnit} / {@code CapabilityUnit} / {@code NlpSkill} / {@code UnifiedAction}
 * ⇒ 归一到 {@code SkillExecutor}（一次调用一次产出）。</p>
 * <p>而 {@code ChatScene} 是**会话级编排入口**：它管多轮上下文装配、管 HUMAN 门、管场景内工具面
 * —— 「一次调用」的语义对它失真（原 {@code SkillExecutor} 类注释因此明确把它排除在外）。</p>
 * <p>故本契约与 {@code SkillExecutor} **并列**而非合并：两者各代表一族单一入口，
 * 从而达成"执行入口唯一 + 编排入口唯一 + 注册真源唯一"，而不是造一个语义混杂的大接口。</p>
 *
 * <h3>依赖方向（关键）</h3>
 * <p>本契约位于 **L0 技能契约模块**（{@code skills-framework}），**零宿主依赖**：
 * 入参/出参一律为 {@link OrchestrationRequest} / {@link OrchestrationResult}（纯 JDK）。
 * 各层（引擎层、宿主层）各自实现适配器，把自有类型装箱进上述载体
 * —— 因此契约不会被任一层的私有类型绑架，也不会形成反向依赖。</p>
 *
 * <h3>回退口径</h3>
 * <p>{@link #handle} 未受理时返回 {@link OrchestrationResult#notHandled(String)}；实现方**不得**抛异常
 * 中断调用方链路（零死局：调用方据此回退到其他链路）。</p>
 */
public interface SkillOrchestrator {

    /** 编排体标识（宿主侧通常为场景 id；须稳定且非空）。 */
    String id();

    /** 展示名（可空）。 */
    default String displayName() {
        return id();
    }

    /** 是否可处理该输入（判定须为**确定性**的，不得依赖 LLM 采样）。 */
    boolean canHandle(String input);

    /**
     * 处理一轮。
     *
     * @param request 本轮请求（会话号 / 用户 / 输入 / 附加属性）
     * @return 受理结果或"未受理"（**不得抛异常**）
     */
    OrchestrationResult handle(OrchestrationRequest request);

    /**
     * 本编排体自述的**工具面**（其内部可派发的技能 id）。
     *
     * <p>用于统一入口做"编排体 ↔ 工具"归属对账（此前该关系靠宿主硬编码清单）。
     * 默认空集 = 自述缺失（调用方不得据此判定"无工具"）。</p>
     */
    default Set<String> toolIds() {
        return Collections.emptySet();
    }

    /** 归属的业务场景组（可空；用于按域裁剪编排体可见性）。 */
    default String businessScenarioGroup() {
        return null;
    }
}
