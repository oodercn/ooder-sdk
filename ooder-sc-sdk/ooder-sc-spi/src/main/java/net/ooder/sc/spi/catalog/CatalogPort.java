package net.ooder.sc.spi.catalog;

import java.util.Map;

/**
 * ★ 能力域⑥：**目录读面（运营/诊断专用 · 只读）** —— 把中心北向协议
 * {@code /api/sc/app/**}、管理统计 {@code /api/sc/admin/stats} 与 SDK 兼容面
 * {@code /api/v1/scenes} 收口为一个端口（替掉消费端自建的直连 HTTP 与手写令牌/取址）。
 *
 * <h3>与路由类读面的口径差异（★ 必读）</h3>
 * <ul>
 *   <li>门面 {@code directory()}/{@code nodes()} 是**路由消费面**：best-effort
 *       （失败 ⇒ 空/缓存兜底），因为「负载不可用不得阻断路由」；</li>
 *   <li>本端口是**运营/诊断视图**（console 管理台等）：**状态保全** —— 失败返回
 *       {@code ok=false + 上游状态码}（{@link ReadResult}），绝不静默
 *       （「如实降级，不伪造」）；</li>
 *   <li>**形态保全**：body 为中心原始响应体（{@code Map} 承载），代理面可直接透传，
 *       不做字段解释与归一；</li>
 *   <li>**只读**：本端口零写端点 —— 写通道唯一归属 {@code uplink()}（nodeClient）。</li>
 * </ul>
 *
 * <h3>令牌口径</h3>
 * <ul>
 *   <li>{@code /api/sc/app/**} 与 {@code /api/v1/scenes}（SDK 兼容面）→ **静态 app 令牌**
 *       （{@code skill.center.token}，传输层自动附）—— **不是** nodeClient 的 sessionToken；</li>
 *   <li>{@code /api/sc/admin/stats} → 另需 {@code X-Cluster-Admin-Token}（**每次调用显式传入**，
 *       本 SDK 不持有管理令牌 —— 管理凭据归管理面配置）。</li>
 * </ul>
 *
 * <h3>寻址诊断 vs 路由寻址（★ 别用错）</h3>
 * <p>{@link #resolve(Map)} 是**原始透传**（中心真实响应，供诊断面板与对账）；
 * <b>路由决策</b>必须走门面 {@code directory().resolve(AgentAddress)}
 * （六态运算 + L0 本地运算 + 缓存）—— 两者语义不同，不可互替。</p>
 *
 * <p>依据：{@code docs/skillCenter客户端SDK收敛方案-20261012.md} §12（console-ai S3 消费端改造）。</p>
 */
public interface CatalogPort {

    /**
     * 驻留层清单：{@code GET /api/sc/app/skills?capability&agentId&nodeId}（条件可任意组合）。
     *
     * <p>行口径：{@code (skillId,nodeId)} 多份；空参 ⇒ 全量。null/空串参数不带。</p>
     */
    ReadResult skills(String capability, String agentId, String nodeId);

    /** 目录层归一视图：{@code GET /api/sc/app/catalog}（每 skillId 一行，含 declaredBy/providers）。 */
    ReadResult catalogView();

    /** agent 名册镜像：{@code GET /api/sc/app/agents}（SC_AGENT 只读镜像）。 */
    ReadResult agents();

    /** 节点名册：{@code GET /api/sc/app/nodes}（SC_NODE 权威，含负载字段）。 */
    ReadResult nodes();

    /** REV 增量变更流：{@code GET /api/sc/app/skills/changes?since=}（含墓碑行）。 */
    ReadResult skillChanges(long since);

    /** 技能分类：{@code GET /api/sc/app/categories}（SKILL_KIND 归集；协议面，覆盖 {@code /api/v1/categories}）。 */
    ReadResult categories();

    /** 场景目录：{@code GET /api/v1/scenes}（SDK 兼容面；协议面暂无等价端点）。 */
    ReadResult scenes();

    /**
     * 管理统计聚合：{@code GET /api/sc/admin/stats}（admin 层）。
     *
     * @param clusterAdminToken 集群管理令牌（{@code X-Cluster-Admin-Token}）；空 ⇒ 不带头
     *                          （上游 401 ADMIN_TOKEN_INVALID，如实降级不伪造）
     */
    ReadResult adminStats(String clusterAdminToken);

    /**
     * 寻址诊断（原始透传）：{@code POST /api/sc/app/resolve}。
     *
     * <p>body = {@code {agentId?, nodeId?, skills?[], role?}}；纯查询不投递。
     * ★ 路由决策请走门面 {@code directory()}（六态 + 缓存），本方法仅供诊断/对账。</p>
     */
    ReadResult resolve(Map<String, Object> request);

    // ==================== ★ P4 步1（2026-10-13，**只增**）：补齐已存在端点 ====================

    /**
     * 驻留层清单 **+ 场景过滤**：{@code GET /api/sc/app/skills?capability&agentId&nodeId&sceneId}。
     *
     * <p>中心侧证据：{@code ScAppController:74-78}（{@code sceneId} 于 2026-10-11 支持，
     * 语义为 {@code SC_SKILL.SCENE_ID} 精确匹配且**优先于其它条件**）。
     * 旧 3 参 {@link #skills(String, String, String)} **签名保持不动**（只增不改 ✓）。</p>
     */
    ReadResult skills(String capability, String agentId, String nodeId, String sceneId);

    /**
     * 单技能详情：{@code GET /api/sc/app/skills/{skillId}?version=}（中心 {@code ScAppController:101}）。
     *
     * @param version 版本；null/空 ⇒ 中心取**最新版本**
     * @return 不存在 ⇒ 中心 404 ⇒ 本端口**状态保全**（{@code ok=false} + status=404，不外抛 ✓）
     */
    ReadResult skill(String skillId, String version);

    /** 技能版本清单：{@code GET /api/sc/app/skills/{skillId}/versions}（中心 {@code ScAppController:111}）。 */
    ReadResult skillVersions(String skillId);

    /** 技能 Manifest 信封：{@code GET /api/sc/app/skills/{skillId}/manifest}（中心 {@code ScAppController:120}）。 */
    ReadResult skillManifest(String skillId);

    /**
     * 技能检索：{@code POST /api/sc/app/skills/search}（中心 {@code ScAppController:155}）。
     *
     * <p>中心口径：{@code query} 模糊匹配 {@code skillId/name/kind}；{@code tags} 在
     * {@code CONFIG_JSON/SCHEMA_JSON} 上做 best-effort 过滤。纯查询（动作语义 POST）✓。</p>
     *
     * @param query 关键词；null/空 ⇒ 不带
     * @param tags  标签；null/空 ⇒ 不带
     */
    ReadResult searchSkills(String query, java.util.List<String> tags);
}
