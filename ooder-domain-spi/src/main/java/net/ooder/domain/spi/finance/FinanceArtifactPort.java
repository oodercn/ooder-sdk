package net.ooder.domain.spi.finance;

import net.ooder.domain.spi.flow.FlowArtifactContext;

import java.util.Map;

/**
 * ★ 2026-10-07（契约迁址 + 去 A 类型）：**审计报告产物端口（SPI）** —— 原
 * {@code net.ooder.scene.spi.finance.FinanceArtifactPort}。
 *
 * <h3>为什么需要它</h3>
 * <p>流程的活动定义声明了 {@code producedOutputs=[auditReport]}，而**写方**原落在 A 基线，
 * 却被宿主内核反向引用。按「A 零业务」口径把实现下沉 C 后，宿主需要一条**窄接口**。</p>
 *
 * <h3>★ 去 A 类型（2026-10-07）</h3>
 * <p>原签名为 {@code writeIfDeclared(ProcessInstance, ProcessDefinition, String, String)}，
 * 直接引用 A 基线类型 ⇒ 契约无法迁出 scene-engine。现改为 JDK 类型载体
 * {@link FlowArtifactContext}（由调用方在宿主侧拍平），契约零依赖成立。</p>
 *
 * <h3>契约口径</h3>
 * <ul>
 *   <li><b>可缺失</b>：宿主未装载业务模块时取不到实现 —— 调用方按"能力缺席"降级；</li>
 *   <li><b>非致命</b>：任何失败都返回 {@code null}，调用方继续原流程；</li>
 *   <li>判定依据为 {@link FlowArtifactContext#declares(String)}（当前活动声明的产出名）。</li>
 * </ul>
 *
 * <p>实现方：{@code ooder-biz-finance} 的 {@code FinanceAuditReportWriter}。
 * 本接口零依赖（仅 JDK + 本模块载体），由 {@code ooder-domain-spi} 模块承载。</p>
 */
public interface FinanceArtifactPort {

    /**
     * 若当前活动声明了某产出（实现方决定具体产出名，如 {@code auditReport}），则生成产物文件。
     *
     * @param ctx            流程载体快照（当前活动 / 声明产出 / 活动状态 / 上下文活引用）
     * @param conversationId 会话号（用于把产物登记进产出物横幅；为 {@code null}/空 ⇒ 仅落盘）
     * @param llmConclusion  本轮 LLM 给出的结论文本，可为空
     * @return {@code {fileName, localPath, markdown}}；不适用或失败返回 {@code null}（非致命）
     */
    Map<String, Object> writeIfDeclared(FlowArtifactContext ctx, String conversationId, String llmConclusion);
}
