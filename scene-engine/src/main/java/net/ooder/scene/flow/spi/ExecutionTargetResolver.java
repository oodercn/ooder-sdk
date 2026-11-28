package net.ooder.scene.flow.spi;

import java.util.Map;

/**
 * ★ 2026-10-11（执行体选择接入中心寻址）：**执行体解析端口**（L2 SPI）。
 *
 * <h3>它解决什么</h3>
 * <p>审计："执行体选择未走中心寻址（纯静态 config），{@code AgentDirectoryPort}/skill-center
 * {@code resolve} 均不在运行链"。运行层（{@code ActivityDispatcher}）此前**只认活动静态
 * {@code config.remoteAgent}**，无显式目标时无从解析"哪个 agent/节点执行该 skill"。</p>
 *
 * <h3>为什么做成 SPI 而不是内置实现</h3>
 * <p>节点坐标权威在**中心**（技能中心 {@code SC_NODE}/{@code SC_AGENT}），而运行层
 * （{@code net.ooder.scene.flow.*}）不依赖任何中心客户端。按「归一策略：消费经既有远程协议」——
 * 由宿主（如 ooder-pro 经 {@code AgentDirectoryService} / {@code SkillCenterHttpClient}）实现本接口并注入，
 * 运行层只按 skillId/capability 取目标。</p>
 *
 * <h3>口径</h3>
 * <ul>
 *   <li><b>可选</b>：未注入 ⇒ 维持现状（仅静态 {@code remoteAgent}）；</li>
 *   <li><b>best-effort</b>：实现不得外抛（或由调用方兜底）；未命中/不可用 → {@code null}；</li>
 *   <li><b>不改变本地语义</b>：仅用于**已声明远端**的活动补全/确认目标，绝不把本地活动改为远端。</li>
 * </ul>
 */
public interface ExecutionTargetResolver {

    /**
     * 按技能/能力解析执行体（中心权威）。
     *
     * @param skillId    活动绑定的技能 ID（可空）
     * @param capability 能力/场景标识（可空）
     * @param context    活动上下文（供实现侧补充线索，不得修改）
     * @return 解析结果；未命中 / 中心不可用 → {@code null}（调用方回落静态口径）
     */
    ExecutionTarget resolve(String skillId, String capability, Map<String, Object> context);
}
