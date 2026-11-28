package net.ooder.sc.spi.node;

import java.util.List;
import java.util.Map;

/**
 * ★ 能力域⑤：**节点快照（只读）** —— 把中心 {@code GET /api/sc/app/nodes} 契约化。
 *
 * <p><b>为什么需要</b>：消费端「按负载择优」（{@code MessageRouter.selectByLoad}）此前直连
 * {@code SkillCenterHttpClient.listNodes()}，与其它消费点一样要**自持** baseUrl / 令牌 / TTL 缓存。
 * 归入 SDK 后，消费端只认本契约，令牌与传输由 SDK 统一负责。</p>
 *
 * <h3>口径（与 {@link net.ooder.sc.spi.uplink.Uplink} 同风格）</h3>
 * <ul>
 *   <li><b>零依赖</b>：节点行用 {@code Map} 承载（契约层不引 JSON 库）；</li>
 *   <li><b>best-effort</b>：未配置 app 令牌 / 鉴权失败 / 中心不可达 / 非 2xx / 形态不符 / 解析失败
 *       ⇒ <b>空列表</b>，<b>绝不外抛</b> —— 调用方按「无数据」回落（如择优回落到本地在办计数），
 *       负载不可用<b>不得阻断</b>路由；</li>
 *   <li><b>令牌</b>：本端口属 **appClient 读面**（中心 {@code P_APP} 走 JDSServer 集群认证）
 *       ⇒ 实现方须送**配置的 app 令牌**，<b>不是</b> nodeClient 登录后的 {@code sessionToken}
 *       （送错 ⇒ 中心 {@code JDS_AUTH_FAILED} ⇒ 被 best-effort 归一为空，**静默**失效）；</li>
 *   <li><b>不解释字段</b>：本端口只做**传输 + 形态归一**，<b>不</b>内建负载公式 ——
 *       {@code loadActive/loadCpu/loadMem} 的加权口径属**消费方策略**，留在消费方
 *       （避免把策略下沉成 SDK 的隐式行为）；</li>
 *   <li><b>不缓存</b>：缓存策略归消费方（各消费面 TTL 不同，如择优侧 30s）。</li>
 * </ul>
 */
public interface NodeSnapshotPort {

    /**
     * 取节点快照（原始行）。
     *
     * <p>每行至少含 {@code nodeId}；负载字段（若上报过）为
     * {@code loadActive} / {@code loadCpu} / {@code loadMem}。</p>
     *
     * @return 节点行列表；失败/未接入 → **空列表**（不外抛）
     */
    List<Map<String, Object>> nodes();

    /**
     * 便捷：取**单个**节点的原始行。
     *
     * @param nodeId 节点 ID（{@code <sysId>-<port>}）
     * @return 该节点的行；未命中/失败/空参 → {@code null}
     */
    Map<String, Object> node(String nodeId);
}
