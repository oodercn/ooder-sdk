package net.ooder.domain.spi.dingtalk;

import java.util.List;
import java.util.Map;

/**
 * ★ 2026-10-07（契约迁址）：钉钉 OA 审批 **mock 样例端口（SPI）** —— 原
 * {@code net.ooder.scene.spi.dingtalk.DingTalkMockProvider}。
 *
 * <h3>为什么需要它</h3>
 * <p>{@code mock=true} 时平台层通用钉钉客户端原先内嵌**业务表单形态**的样例，
 * 使 A 基线夹带业务语义。按「A 零业务」口径，样例构造下沉到业务模块，
 * 平台层仅保留一条**不含 A 类型**的窄接口。</p>
 *
 * <h3>契约口径</h3>
 * <ul>
 *   <li><b>可缺失</b>：宿主未装载业务模块时取不到实现 —— 调用方按"能力缺席"降级
 *       （回退**中性样例**，不抛异常、不阻断启动）；</li>
 *   <li><b>结构对齐真实接口</b>：{@link #mockInstanceDetail(String)} 返回的对象结构对齐
 *       真实审批实例查询接口的 {@code result}；</li>
 *   <li><b>平台级零业务</b>：本接口签名与语义不出现任何业务字段，样例内容完全由实现方决定。</li>
 * </ul>
 *
 * <p>实现方：{@code ooder-biz-finance} 的 {@code FinanceDingTalkMockProvider}。
 * 本接口零依赖（仅 JDK），由 {@code ooder-domain-spi} 模块承载。</p>
 */
public interface DingTalkMockProvider {

    /**
     * mock 审批实例ID列表（对齐真实分页查询返回的 id 集合）。
     *
     * @param startMs 时间窗开始（毫秒时间戳）
     * @param endMs   时间窗结束（毫秒时间戳）
     * @return 实例ID列表；能力缺席由调用方回退中性样例
     */
    List<String> mockInstanceIds(long startMs, long endMs);

    /**
     * mock 单个审批实例详情（结构对齐真实 {@code result} 对象）。
     *
     * @param instanceId 实例ID
     * @return 详情键值（可嵌套 {@code List}/{@code Map} 表达子表）；
     *         能力缺席由调用方回退中性样例
     */
    Map<String, Object> mockInstanceDetail(String instanceId);
}
