/**
 * $RCSfile: SuspectAckProbe.java,v $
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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * ★ SWIM 三态(低成本版) — 间接探测与存活确认工具。
 *
 * <p>当节点收到 aiserver 广播的 {@code SUSPECTED} 事件后，用它做两件事：</p>
 * <ol>
 *   <li>{@link #probeAlive(String, String)}：对可疑节点做一次轻量 HTTP GET（根路径），
 *       任意 HTTP 响应码（含 4xx/5xx）都视为进程存活——只要 TCP/HTTP 有响应即说明节点活着；
 *       只有连接异常（超时/拒绝）才判定不可达。这是对中央心跳的<em>间接确认</em>，可抵消网络抖动误杀。</li>
 *   <li>{@link #ackAliveTo(String, String, String)}：确认存活后上报 aiserver
 *       {@code POST /api/cluster/nodes/{nodeId}/ack-alive}，aiserver 将其从 suspect 拉回 alive。</li>
 * </ol>
 *
 * <p>零框架依赖（java.net.HttpURLConnection），供 aiserver / ooder-pro 等任意节点复用。</p>
 *
 * @author ooder
 */
public final class SuspectAckProbe {

    private static final Logger log = LoggerFactory.getLogger(SuspectAckProbe.class);

    private static final int CONNECT_TIMEOUT_MS = 3000;
    private static final int READ_TIMEOUT_MS = 3000;

    /**
     * 管理面令牌请求头（与 ooder-cluster 的 {@code ClusterAdminInterceptor} 一致）。
     *
     * <p><b>★ 2026-10-04（S2 补齐）</b>：本类是最初“6 处 join client”之外的**第 7 处管理面调用者** ——
     * 它直发 {@code POST /api/cluster/nodes/{id}/ack-alive} 却**不带任何令牌**，管理面开闸后一律 401，
     * 导致 SWIM **间接存活确认失效**（被误判 suspect 的节点无法由对端拉回 alive，仅中央心跳兜底）。</p>
     */
    private static final String ADMIN_TOKEN_HEADER = "X-Cluster-Admin-Token";

    private SuspectAckProbe() {
    }

    /**
     * 管理面令牌取值：系统属性 {@code ooder.cluster.admin-token} 优先，回落环境变量
     * {@code OODER_CLUSTER_ADMIN_TOKEN}；空则不带头（兼容“未开闸”环境）。
     *
     * <p>此处**刻意零框架依赖**（本类设计为 java.net 工具，供任意节点复用），故不复用 Spring 绑定。</p>
     */
    private static String adminToken() {
        String t = System.getProperty("ooder.cluster.admin-token");
        if (t == null || t.trim().isEmpty()) {
            t = System.getenv("OODER_CLUSTER_ADMIN_TOKEN");
        }
        return (t == null || t.trim().isEmpty()) ? null : t.trim();
    }

    /**
     * 间接探测：HTTP GET {@code http://ip:port/}，连接成功即视为存活。
     *
     * @param ip   目标节点 IP_ADDRESS
     * @param port 目标节点 SERVICE_PORT
     * @return true=存活（任意 HTTP 响应）；false=不可达（连接异常）
     */
    public static boolean probeAlive(String ip, String port) {
        if (ip == null || ip.isEmpty() || port == null || port.isEmpty()) {
            return false;
        }
        HttpURLConnection conn = null;
        try {
            URL url = new URL("http://" + ip + ":" + port + "/");
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestMethod("GET");
            // 任何响应码（200/4xx/5xx）都说明进程在监听端口 → 存活
            conn.getResponseCode();
            return true;
        } catch (Exception e) {
            // 连接超时/拒绝/未知主机 → 不可达
            log.debug("[SuspectAckProbe] 探测失败(不可达): {}:{}, err={}", ip, port, e.getMessage());
            return false;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /**
     * 上报存活确认到 aiserver：{@code POST {aiserver}/api/cluster/nodes/{nodeId}/ack-alive}。
     * 失败静默（aiserver 不可达不影响本地节点自身）。
     *
     * @param aiserverUrl aiserver 基址（如 http://127.0.0.1:9004）
     * @param nodeId      被确认存活的节点
     * @param ackerNodeId 执行探测并上报的节点（本节点）
     */
    public static void ackAliveTo(String aiserverUrl, String nodeId, String ackerNodeId) {
        if (aiserverUrl == null || aiserverUrl.isEmpty() || nodeId == null || nodeId.isEmpty()) {
            return;
        }
        HttpURLConnection conn = null;
        try {
            String base = aiserverUrl.replaceAll("/+$", "");
            URL url = new URL(base + "/api/cluster/nodes/" + nodeId + "/ack-alive");
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json");
            // ★ S2 补齐：携带管理面令牌，否则管理面开闸后本上报会被 401 拒绝
            String tok = adminToken();
            if (tok != null) {
                conn.setRequestProperty(ADMIN_TOKEN_HEADER, tok);
            }
            conn.setDoOutput(true);
            String body = "{\"ackerNodeId\":\"" + (ackerNodeId != null ? ackerNodeId : "unknown") + "\"}";
            conn.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
            int code = conn.getResponseCode();
            log.info("[SuspectAckProbe] 已上报存活确认: nodeId={}, acker={}, code={}", nodeId, ackerNodeId, code);
        } catch (Exception e) {
            log.debug("[SuspectAckProbe] ack-alive 上报失败(静默): nodeId={}, err={}", nodeId, e.getMessage());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }
}
