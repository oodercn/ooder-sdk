package net.ooder.domain.spi.flow;

import java.util.List;
import java.util.Map;

/**
 * ★ 2026-10-07（契约迁址）：**HUMAN 决策卡贡献端口（SPI）** —— 原
 * {@code net.ooder.scene.spi.flow.HumanDecisionCardContributor}。
 *
 * <h3>为什么需要它</h3>
 * <p>宿主 SSE 推送器在 HUMAN 活动暂停时，对"业务歧义消解门"会发一张 CHOICE 卡（中文选项，交用户点选）。
 * "哪些流程需要发卡"与"定义未提供选项时的兜底选项/文案"原硬编码在宿主，
 * 构成"宿主 → 业务语义"的耦合。</p>
 *
 * <p>本端口只决定 <b>要不要发卡</b> 与 <b>兜底选项/文案</b>；载荷组装、SSE 推送、
 * 定义分支选项构建等**机制留在宿主**。缺席即不发业务卡（宿主只走通用路径）。</p>
 *
 * <p>本接口零依赖（仅 JDK），由 {@code ooder-domain-spi} 模块承载。</p>
 */
public interface HumanDecisionCardContributor {

    /**
     * 该 HUMAN 活动暂停是否需要业务 CHOICE 卡。
     *
     * @param flowDefId  流程定义 id
     * @param activityId 当前活动 id
     */
    boolean applies(String flowDefId, String activityId);

    /**
     * 兜底选项（当流程定义未提供分支选项时使用）。
     *
     * @return 选项列表（每项至少含 {@code value}/{@code label}）；不支持/为空 → 空列表
     */
    List<Map<String, Object>> fallbackOptions(String flowDefId, String activityId);

    /** 兜底提示文案（定义未配置 {@code activity.config.message} 时）。无 → {@code null}。 */
    String fallbackMessage();
}
