package net.ooder.sc.spi;

import net.ooder.sc.spi.address.AddressNotifyPort;
import net.ooder.sc.spi.address.AddressResolverPort;
import net.ooder.sc.spi.catalog.CatalogPort;
import net.ooder.sc.spi.node.NodeSnapshotPort;
import net.ooder.sc.spi.uplink.Uplink;

import java.util.Map;

/**
 * ★ skillCenter 客户端**门面契约**（认知入口唯一）。
 *
 * <p>对外只暴露：<b>一个门面 + 一个配置键族 + 一次 {@code start()}</b>；
 * 把「接入 / 寻址 / 通知 / 上报 / 节点快照 / 下发」六类能力域收口，替掉此前散落在 12+ 模块的
 * 20 处入口与 6 类冗余实现。</p>
 *
 * <h3>一次启动完成五步接入</h3>
 * <pre>
 *   register → activate(取 bootstrap) → login → 地址快照预热 → 订阅(B1–B4)
 * </pre>
 *
 * <h3>能力域落地分期（诚实登记）</h3>
 * <table border="1">
 *   <tr><th>域</th><th>方法</th><th>状态</th></tr>
 *   <tr><td>接入</td><td>{@link #access()}</td><td>S0 已落地（真实 HTTP）</td></tr>
 *   <tr><td>寻址</td><td>{@link #directory()}</td><td>S0 已落地（TTL + 负缓存）</td></tr>
 *   <tr><td>通知</td><td>{@link #address()}</td><td>S2 已落地（B1 SSE 推送 + B2 拉取 + B3 捎带 + B4 兜底）</td></tr>
 *   <tr><td>上报</td><td>{@link #uplink()}</td><td>S2 已落地（6 端点：skills/scene/kb/kb-address/roster/summary）</td></tr>
 *   <tr><td>节点快照</td><td>{@link #nodes()}</td><td>S3 已落地（{@code GET /api/sc/app/nodes}；best-effort 只读）</td></tr>
 *   <tr><td>目录读面</td><td>{@link #catalog()}</td><td>S3 已落地（运营/诊断专用 · 状态保全 · 9 读端点）</td></tr>
 *   <tr><td>下发</td><td>{@code dispatch()}</td><td>归 ooder-a2a（不在本 SDK 重复建）</td></tr>
 * </table>
 *
 * <p>实现位于 {@code ooder-sc-client}；Spring 集成见计划中的 {@code ooder-sc-spring-boot-starter}。
 * <b>C 层（ooder-biz-*）只允许依赖本契约所在模块（ooder-sc-spi），不得依赖实现。</b></p>
 */
public interface SkillCenterClient extends AutoCloseable {

    /** 启动接入（幂等；失败抛 {@link ScException}，中心不可达抛 {@code LOCAL_UNREACHABLE}）。 */
    SkillCenterClient start();

    /** 中心下发的接入自描述（bootstrap；未激活前为空 Map）。 */
    Map<String, Object> bootstrap();

    /** 能力域①：接入与存活。 */
    Access access();

    /** 能力域②：寻址（唯一"投给谁"入口）。 */
    AddressResolverPort directory();

    /** 能力域③：地址通知（订阅面）。 */
    AddressNotifyPort address();

    /**
     * 能力域④：**上行上报**（替掉各模块自建的 6 件上行器/5 处注册器）。
     *
     * <p>报文用 {@code Map} 承载（契约层零依赖）；已持有协议 DTO 时直接
     * {@code ProtocolJson.toMap(dto)} 传入。必填与语义见 {@link Uplink}。</p>
     */
    Uplink uplink();

    /**
     * 能力域⑤：**节点快照（只读）** —— 供「按负载择优」等消费面复用**同一客户端与令牌**
     * （替掉各消费点自持 baseUrl/令牌/缓存的 {@code SkillCenterHttpClient.listNodes()} 直连）。
     *
     * <p>零依赖（{@code Map/List} 承载）；best-effort：失败 ⇒ 空列表、**不外抛**；
     * <b>不内建负载公式</b>（加权口径属消费方策略）；**属 appClient 读面**（送静态 app 令牌，
     * 不依赖 {@code login}）。详见 {@link NodeSnapshotPort}。</p>
     */
    NodeSnapshotPort nodes();

    /**
     * 能力域⑥：**目录读面（运营/诊断专用 · 只读）** —— 收口 {@code /api/sc/app/**}、
     * 管理统计与 SDK 兼容面的全部读端点，替掉消费端（console 等）自建的直连 HTTP
     * 与手写取址/令牌/协议头。
     *
     * <p>与 {@link #nodes()} 的差别：本端口**状态保全**（失败返回
     * {@code ok=false + 上游状态码}，不静默）、**形态保全**（中心原始响应体直接透传）；
     * 供管理台「如实降级」视图使用。<b>路由决策</b>仍走 {@link #directory()}。</p>
     *
     * <p>详见 {@link CatalogPort}。</p>
     */
    CatalogPort catalog();

    /** 关闭（注销 + 停订阅；幂等、不抛）。 */
    @Override
    void close();

    /**
     * 接入与存活门面（对齐协议 {@code /api/sc/node/**}）。
     */
    interface Access {

        /** 节点规范名（{@code <sysId>-<port>}）。 */
        String nodeId();

        /** 账户 ID（= agentId；未激活前为 null）。 */
        String accountId();

        /** 登录后的会话令牌（供 nodeClient 写操作）。 */
        String sessionToken();

        /** 是否已登录。 */
        boolean isLoggedIn();

        /** {@code POST /api/sc/node/register}（幂等）。 */
        Map<String, Object> register();

        /** {@code POST /api/sc/node/{id}/activate}（无凭据形态）。 */
        Map<String, Object> activate();

        /** {@code POST /api/sc/node/{id}/activate}（带凭证形态）。 */
        Map<String, Object> activate(String credential);

        /** {@code POST /api/sc/node/{id}/login}。 */
        Map<String, Object> login();

        /** {@code PUT /api/sc/node/{id}/heartbeat}（响应可能捎带 {@code addressRev}）。 */
        Map<String, Object> heartbeat();
    }
}
