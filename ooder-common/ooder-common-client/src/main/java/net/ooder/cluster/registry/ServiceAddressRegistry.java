/**
 * $RCSfile: ServiceAddressRegistry.java,v $
 * $Revision: 1.0 $
 * $Date: 2026/08/30 $
 * <p>
 * Copyright (c) 2026 ooder.net
 * </p>
 * <p>
 * Company: ooder.net
 * </p>
 * <p>
 * License: MIT License
 * </p>
 */
package net.ooder.cluster.registry;

import net.ooder.cluster.ServerNode;
import net.ooder.common.JDSConstants;
import net.ooder.common.SystemStatus;
import net.ooder.common.logging.Log;
import net.ooder.common.logging.LogFactory;
import net.ooder.server.JDSServer;

import java.util.concurrent.ConcurrentHashMap;

/**
 * 集群归一(E2) — 进程内服务地址注册中心。
 *
 * <p>职责：为 ESB Server 型 bean 提供「按 bean 分路」的目标地址解析，替代此前
 * ooder-pro {@code JDSInit} 把全局键 {@code user.serverUrl} 覆盖成本机 VFS 地址，
 * 从而导致同进程内 VFS/ORG/BPM 三路 ESB 全部打穿到同一地址的问题。</p>
 *
 * <p>解析优先级（{@link #resolve(String)}）：</p>
 * <ol>
 *   <li><b>显式注册覆盖</b>：由 {@code JDSInit} 等按 beanId 注入的静态映射（{@link #register}）；</li>
 *   <li><b>集群在线节点</b>：从 {@code JDSServer.getClusterClient().getServerNodeById(beanId)}
 *       惰性拿在线节点 URL（数据源为 E1 派生桥动态化后的 ServerNodeList），带短 TTL 缓存；</li>
 *   <li><b>返回 null</b>：让 {@code EsbFactory} 回退既有逻辑
 *       （{@code bean.getServerUrl()} → {@code beanId.serverUrl} → 全局 {@code user.serverUrl}）。</li>
 * </ol>
 *
 * <p>可靠性约束：本类<strong>绝不抛异常</strong>到 ESB 主链路——任何内部失败一律返回 null，
 * 由上层回退字面量，保证「注册表不可达回退字面量」的验收要求。</p>
 *
 * @author ooder
 */
public final class ServiceAddressRegistry {

    private static final Log log = LogFactory.getLog(JDSConstants.CONFIG_KEY, ServiceAddressRegistry.class);

    /** 集群在线节点 URL 缓存的存活时间（毫秒），避免每次 ESB 调用都回查集群客户端。 */
    private static final long CLUSTER_CACHE_TTL_MS = 5000L;

    /** 灰度总开关：为 false 时 {@link #resolve} 直接返回 null，退回既有寻址逻辑。 */
    private static volatile boolean enabled = true;

    /** 显式注册的 beanId → url 覆盖（最高优先级，供服务端按 bean 注入）。 */
    private static final ConcurrentHashMap<String, String> overrides = new ConcurrentHashMap<String, String>();

    /**
     * ★ 2026-09-18：显式配置注册（不可被集群路由下发覆盖）。
     *
     * <p>背景：{@code ooder-pro.JDSPlugs} 按 {@code bpm.server.url} 显式注册 6 个 BPM 引擎 bean，
     * 但 {@code ClusterClientImpl#syncSubSystemServiceUrls} 与 {@link RouteRegistry#applyRoutes}
     * 会在登录/心跳刷新时把集群路由表里的 "bpm" 地址再次写入 {@link #overrides} ——
     * 二者同优先级、后写覆盖先写，导致 {@code -Dbpm.server.url=http://127.0.0.1:9004}
     * 在启动约 30 秒后被改回远端网关（实测 12:24:47 注册本地 → 12:25:13 被改回
     * {@code http://bpm.ai.heb10010.com:9890}），流程定义写入因此打到远端旧引擎。</p>
     *
     * <p>本表优先级高于 {@link #overrides}：显式配置一旦注册，集群下发不得覆盖；
     * 未显式注册的 bean（如 org/vfs 由集群路由下发）行为完全不变。</p>
     */
    private static final ConcurrentHashMap<String, String> explicitOverrides = new ConcurrentHashMap<String, String>();

    /** 集群回查缓存：beanId → (url, 过期时间戳)。 */
    private static final ConcurrentHashMap<String, CacheEntry> clusterCache = new ConcurrentHashMap<String, CacheEntry>();

    private ServiceAddressRegistry() {
    }

    /**
     * 显式注册/覆盖某个 bean 的目标地址（最高优先级）。
     *
     * @param beanId ESB bean id（对应 EsbBean.getId()）
     * @param url    目标服务基址，如 {@code http://127.0.0.1:9004}；传 null/空视为撤销注册
     */
    public static void register(String beanId, String url) {
        if (beanId == null || beanId.isEmpty()) {
            return;
        }
        if (url == null || url.isEmpty()) {
            overrides.remove(beanId);
            log.info("[ServiceAddressRegistry] unregister beanId=" + beanId);
            return;
        }
        String normalized = normalize(url);
        overrides.put(beanId, normalized);
        log.info("[ServiceAddressRegistry] register beanId=" + beanId + " -> " + normalized);
    }

    /**
     * ★ 2026-09-18：显式配置注册 — 优先级高于 {@link #register}，集群路由下发不得覆盖。
     *
     * <p>用于由进程内显式配置（系统属性/环境变量/配置文件）决定的地址，例如
     * {@code JDSPlugs} 按 {@code bpm.server.url} 注册的 BPM 引擎 bean。</p>
     *
     * @param beanId ESB bean id
     * @param url    目标服务基址；传 null/空视为撤销显式注册（回落到 {@link #register} 与集群解析）
     */
    public static void registerExplicit(String beanId, String url) {
        if (beanId == null || beanId.isEmpty()) {
            return;
        }
        if (url == null || url.isEmpty()) {
            explicitOverrides.remove(beanId);
            log.info("[ServiceAddressRegistry] unregister(explicit) beanId=" + beanId);
            return;
        }
        String normalized = normalize(url);
        explicitOverrides.put(beanId, normalized);
        log.info("[ServiceAddressRegistry] register(explicit) beanId=" + beanId + " -> " + normalized);
    }

    /**
     * 解析某个 bean 的目标地址。
     *
     * @param beanId ESB bean id
     * @return 命中时返回归一化后的 URL；未命中或异常返回 {@code null}（由上层回退字面量）
     */
    public static String resolve(String beanId) {
        if (!enabled || beanId == null || beanId.isEmpty()) {
            return null;
        }

        // 0) 显式配置注册（集群路由下发不得覆盖）
        String explicit = explicitOverrides.get(beanId);
        if (explicit != null && !explicit.isEmpty()) {
            return explicit;
        }

        // 1) 显式注册覆盖
        String override = overrides.get(beanId);
        if (override != null && !override.isEmpty()) {
            return override;
        }

        // 2) 集群在线节点（带 TTL 缓存）
        try {
            return resolveFromCluster(beanId);
        } catch (Throwable t) {
            // 绝不把异常抛回 ESB 主链路，交由上层回退字面量
            log.debug("[ServiceAddressRegistry] resolveFromCluster failed for " + beanId + ": " + t.getMessage());
            return null;
        }
    }

    private static String resolveFromCluster(String beanId) {
        long now = System.currentTimeMillis();
        CacheEntry cached = clusterCache.get(beanId);
        if (cached != null && cached.expireAt > now) {
            return cached.url; // 可能为 null（负缓存，表示上次回查未命中）
        }

        String url = null;
        ServerNode node = JDSServer.getClusterClient().getServerNodeById(beanId);
        if (node != null
                && SystemStatus.ONLINE.equals(node.getStatus())
                && node.getUrl() != null
                && !node.getUrl().isEmpty()) {
            url = normalize(node.getUrl());
        }
        clusterCache.put(beanId, new CacheEntry(url, now + CLUSTER_CACHE_TTL_MS));
        return url;
    }

    /** 清空集群回查缓存（节点状态变化时可主动调用，非必需）。 */
    public static void invalidateClusterCache() {
        clusterCache.clear();
    }

    /** 灰度开关。 */
    public static void setEnabled(boolean value) {
        enabled = value;
        log.info("[ServiceAddressRegistry] enabled=" + value);
    }

    public static boolean isEnabled() {
        return enabled;
    }

    /** 去除尾部斜杠，统一为不带尾斜杠的基址（与 JDSInit VFS 处理一致）。 */
    private static String normalize(String url) {
        String u = url.trim();
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        return u;
    }

    private static final class CacheEntry {
        final String url;
        final long expireAt;

        CacheEntry(String url, long expireAt) {
            this.url = url;
            this.expireAt = expireAt;
        }
    }
}
