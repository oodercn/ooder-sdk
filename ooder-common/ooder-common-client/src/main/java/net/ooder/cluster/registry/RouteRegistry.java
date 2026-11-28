package net.ooder.cluster.registry;

import net.ooder.common.JDSConstants;
import net.ooder.common.logging.Log;
import net.ooder.common.logging.LogFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 端侧服务路由注册表（aiserver 下发路由的消费方）。
 *
 * <p>职责：</p>
 * <ol>
 *   <li>{@link #applyRoutes(List)}：把下发的路由批量注入
 *       {@link ServiceAddressRegistry}（ESB 条目）并缓存全部条目（含 HTTP 直连）；</li>
 *   <li>{@link #urlOf(String)}：为 HTTP 直连服务（模板/知识库/代理网关…）提供统一取址，
 *       替代散落各处的 {@code @Value} 硬编码；</li>
 *   <li>{@link #getVersion()}：路由版本，用于增量刷新判定。</li>
 * </ol>
 *
 * <p>本类<b>绝不抛异常</b>到主链路：任何失败仅记录并返回 null，由调用方回退本地配置。</p>
 */
public final class RouteRegistry {

    private static final Log log = LogFactory.getLog(JDSConstants.CONFIG_KEY, RouteRegistry.class);

    /** serviceKey → route（含 HTTP 与 ESB 全部条目）。 */
    private static final Map<String, ServiceRouteDTO> routes = new LinkedHashMap<String, ServiceRouteDTO>();

    /** 路由应用后的回调（端侧"登录后初始化"钩子，如模板仓库重注册）。 */
    private static final List<Runnable> appliedListeners = new ArrayList<Runnable>();

    private static volatile long version = 0L;

    private static volatile boolean applied = false;

    private RouteRegistry() {
    }

    /**
     * 应用 aiserver 下发的服务路由：
     * ESB 条目注入 ServiceAddressRegistry（按 beanId 分路），HTTP 条目仅缓存供 urlOf 使用。
     *
     * @return 实际注入 ServiceAddressRegistry 的条数
     */
    public static synchronized int applyRoutes(List<ServiceRouteDTO> routeList) {
        if (routeList == null || routeList.isEmpty()) {
            return 0;
        }
        int injected = 0;
        long maxVersion = version;
        for (ServiceRouteDTO route : routeList) {
            if (route == null || route.getServiceKey() == null) {
                continue;
            }
            routes.put(route.getServiceKey(), route);
            if (route.getVersion() > maxVersion) {
                maxVersion = route.getVersion();
            }
            if (route.isEsbTransport() && route.isApplicable()) {
                ServiceAddressRegistry.register(route.getServiceKey(), route.getUrl());
                injected++;
            }
        }
        version = maxVersion;
        applied = true;
        log.info("[RouteRegistry] applied " + routeList.size() + " routes (injected " + injected
                + " ESB, version=" + version + ")");
        notifyRoutesApplied();
        return injected;
    }

    /**
     * 注册"路由应用后"回调：登录/刷新成功应用路由时回调（后台线程执行，幂等由实现方保证）。
     * 用于端侧"登录后初始化"场景（如模板仓库在路由下发后以路由地址重注册）。
     */
    public static synchronized void onRoutesApplied(Runnable listener) {
        if (listener != null) {
            appliedListeners.add(listener);
        }
    }

    private static void notifyRoutesApplied() {
        final List<Runnable> copy;
        synchronized (RouteRegistry.class) {
            copy = new ArrayList<Runnable>(appliedListeners);
        }
        for (Runnable r : copy) {
            try {
                r.run();
            } catch (Throwable t) {
                log.warn("[RouteRegistry] routes-applied listener 执行失败: " + t.getMessage());
            }
        }
    }

    /** 取 HTTP 直连服务的完整 url（未下发/未启用返回 null，由调用方回退配置）。 */
    public static String urlOf(String serviceKey) {
        ServiceRouteDTO route = routes.get(serviceKey);
        if (route == null || !route.isApplicable()) {
            return null;
        }
        return route.getUrl();
    }

    /** 取址便捷重载：路由命中优先，否则回退本地配置。 */
    public static String urlOf(String serviceKey, String fallbackUrl) {
        String u = urlOf(serviceKey);
        return u != null ? u : fallbackUrl;
    }

    /**
     * 取 HTTP 直连服务的<b>基址</b>（url 剥去 restPrefix 后缀），供客户端自行拼接端点路径
     * （如 TemplateRegistryClient 会自行追加 /api/templates）。
     *
     * <p>例：{@code template → http://host:9004/api/templates}（restPrefix=/api/templates/）→
     * {@code http://host:9004}；restPrefix 为空时等价 {@link #urlOf}。</p>
     */
    public static String baseUrlOf(String serviceKey) {
        ServiceRouteDTO route = routes.get(serviceKey);
        if (route == null || !route.isApplicable()) {
            return null;
        }
        String url = route.getUrl();
        String prefix = route.getRestPrefix();
        if (url != null && prefix != null && !prefix.trim().isEmpty()) {
            String p = trimTrailingSlash(prefix.trim());
            if (url.endsWith(p)) {
                url = url.substring(0, url.length() - p.length());
            }
        }
        return url == null ? null : trimTrailingSlash(url);
    }

    private static String trimTrailingSlash(String url) {
        String u = url.trim();
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        return u;
    }

    public static ServiceRouteDTO get(String serviceKey) {
        return routes.get(serviceKey);
    }

    public static List<ServiceRouteDTO> getAll() {
        return Collections.unmodifiableList(new ArrayList<ServiceRouteDTO>(routes.values()));
    }

    public static long getVersion() {
        return version;
    }

    public static boolean isApplied() {
        return applied;
    }

    /** 清空（重连/重新登录时使用）。 */
    public static synchronized void clear() {
        routes.clear();
        version = 0L;
        applied = false;
    }
}
