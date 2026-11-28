package net.ooder.sc.spi.uplink;

import java.util.Map;

/**
 * ★ 上行上报端口（**能力域④**，契约层）—— 对齐标准北向协议 nodeClient 写端点。
 *
 * <h3>为什么入参是 {@code Map} 而不是协议 DTO</h3>
 * <p>本接口位于 {@code ooder-sc-spi}（**零依赖契约**），而协议 DTO 位于 {@code ooder-sc-client}
 * （携带 fastjson2 注解）。若此处引用 DTO，spi 就必须依赖 fastjson2，破坏"C 层可无脑依赖的零依赖契约"。
 * 因此本端口用 {@code Map} 承载报文：调用方若已持有协议 DTO，直接
 * {@code ProtocolJson.toMap(dto)} 即可（**零转换成本**）。</p>
 *
 * <h3>端点与必填（§附B；实现方自动附 {@code sessionToken}）</h3>
 * <table border="1">
 *   <tr><th>方法</th><th>HTTP</th><th>路径</th><th>必填</th><th>语义</th></tr>
 *   <tr><td>{@link #reportSkills}</td><td>PUT</td><td>{@code /api/sc/node/{nodeId}/skills}</td>
 *       <td>{@code skills[].skillId}</td><td>字段缺失⇒不修改；{@code []}⇒清空；{@code [..]}⇒全量覆盖</td></tr>
 *   <tr><td>{@link #reportScene}</td><td>POST</td><td>{@code /api/sc/node/report/scene}</td>
 *       <td>{@code scenes[].sceneId}</td><td>同上（全量覆盖语义）</td></tr>
 *   <tr><td>{@link #reportKb}</td><td>POST</td><td>{@code /api/sc/node/report/kb}</td>
 *       <td>{@code kbs[].kbId}</td><td>知识库**目录**（兼容单条平铺对象）</td></tr>
 *   <tr><td>{@link #reportKbAddress}</td><td>POST</td><td>{@code /api/sc/node/report/kb-address}</td>
 *       <td>{@code kbId} + {@code nodeId}</td><td>知识**地址**（在哪，非内容）</td></tr>
 *   <tr><td>{@link #reportRoster}</td><td>POST</td><td>{@code /api/sc/node/report/roster}</td>
 *       <td>{@code nodeId} + {@code agents[].agentId}</td><td>名册镜像（Studio 单主 ⇒ 中心只读镜像）</td></tr>
 *   <tr><td>{@link #reportSummary}</td><td>POST</td><td>{@code /api/sc/node/report/summary}</td>
 *       <td>{@code nodeId} + ({@code context} 或 {@code tasks})</td><td>上下文/任务摘要</td></tr>
 * </table>
 *
 * <h3>鉴权与错误</h3>
 * <ul>
 *   <li>均为 <b>nodeClient 写</b> ⇒ 需登录后的 {@code sessionToken}（实现方自动携带）；
 *       未登录即调用 ⇒ 抛 {@code NOT_LOGGED_IN}（**快速失败**，不产生静默 401）；</li>
 *   <li>中心 {@code 400}（{@code errors[]}）⇒ 抛 {@code UPLINK_FAILED}，异常消息含 {@code errors} 明细
 *       （**不在客户端重复实现校验**，保持"校验单一真源"）。</li>
 * </ul>
 */
public interface Uplink {

    /** 技能上报（{@code PUT}）。 */
    Map<String, Object> reportSkills(Map<String, Object> payload);

    /** 场景实体上报。 */
    Map<String, Object> reportScene(Map<String, Object> payload);

    /** 知识库目录上报。 */
    Map<String, Object> reportKb(Map<String, Object> payload);

    /** 知识库地址上报。 */
    Map<String, Object> reportKbAddress(Map<String, Object> payload);

    /** 名册镜像上报。 */
    Map<String, Object> reportRoster(Map<String, Object> payload);

    /** 摘要上报（上下文/任务）。 */
    Map<String, Object> reportSummary(Map<String, Object> payload);
}
