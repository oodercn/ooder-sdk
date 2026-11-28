package net.ooder.cluster.registry;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import net.ooder.common.JDSConstants;
import net.ooder.common.logging.Log;
import net.ooder.common.logging.LogFactory;
import org.apache.http.client.fluent.Request;
import org.apache.http.entity.ContentType;

/**
 * 端侧服务路由拉取客户端：登录成功后从集群管理面拉取完整服务路由并应用。
 *
 * <p>调 aiserver {@code POST /api/sys/serviceRoutes}（返回 requestStatus/data/routeVersion），
 * 经 {@link RouteRegistry#applyRoutes} 注入：ESB 条目 → ServiceAddressRegistry，
 * HTTP 条目 → RouteRegistry 缓存（供 RouteUrlProvider 取址）。</p>
 *
 * <p>失败不抛异常（返回 0），由调用方回退端侧兜底逻辑。</p>
 */
public final class RouteClient {

    private static final Log log = LogFactory.getLog(JDSConstants.CONFIG_KEY, RouteClient.class);

    private RouteClient() {
    }

    /**
     * 拉取并应用服务路由。
     *
     * @param serverUrl 集群管理面基址（通常为 UserBean.serverUrl）
     * @param role      请求节点角色（如 BPM_AGENT/STUDIO_AGENT，可空）
     * @return 注入 ServiceAddressRegistry 的条数；失败返回 0
     */
    public static int fetchAndApply(String serverUrl, String role) {
        try {
            if (serverUrl == null || serverUrl.trim().isEmpty()) {
                return 0;
            }
            String url = trimTrailingSlash(serverUrl.trim()) + "/api/sys/serviceRoutes";
            if (role != null && !role.trim().isEmpty()) {
                url = url + "?role=" + role.trim();
            }
            String json = Request.Post(url)
                    .bodyString("{}", ContentType.APPLICATION_JSON)
                    .execute().returnContent().asString();
            JSONObject obj = JSONObject.parseObject(json);
            if (obj == null || obj.getIntValue("requestStatus") != 0) {
                log.warn("[RouteClient] 拉取服务路由失败: "
                        + (json == null ? "null" : json.substring(0, Math.min(200, json.length()))));
                return 0;
            }
            String data = obj.getString("data");
            java.util.List<ServiceRouteDTO> routes = JSONArray.parseArray(data, ServiceRouteDTO.class);
            return RouteRegistry.applyRoutes(routes);
        } catch (Throwable t) {
            log.warn("[RouteClient] fetchAndApply 异常(回退端侧兜底): " + t.getMessage());
            return 0;
        }
    }

    private static String trimTrailingSlash(String url) {
        String u = url.trim();
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        return u;
    }
}
