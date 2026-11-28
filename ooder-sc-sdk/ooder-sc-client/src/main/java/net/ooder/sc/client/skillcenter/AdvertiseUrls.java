package net.ooder.sc.client.skillcenter;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URI;
import java.util.Enumeration;

/**
 * ★ 2026-11-04（P0-2 修复）：**对外可达基址（advertiseUrl）的单一解析口径**。
 *
 * <p>背景：历史实现允许产出 {@code http://:8099} / {@code http://:8110} 这类
 * <b>缺 host</b> 的形态 —— 中心侧能看到记录，但跨节点按该地址投递必然失败。
 * 本类把「合法 URL 校验 + host 探测 + 端口重建」收敛到一处，
 * 旧上报器（{@link SkillCenterNodeReporter}）与 SDK 客户端（{@link net.ooder.sc.client.DefaultSkillCenterClient}）
 * 共用，避免两套逻辑各自漂移。</p>
 *
 * <h3>host 取值优先级</h3>
 * <ol>
 *   <li>{@code skill.center.advertise-host}（系统属性 → 环境变量 {@code SKILL_CENTER_ADVERTISE_HOST}）；</li>
 *   <li>调用方给定的 ip（须非 {@code 0.0.0.0} / {@code 127.0.0.1} / {@code localhost}）；</li>
 *   <li>{@link InetAddress#getLocalHost()}（须非回环/非任意地址）；</li>
 *   <li>枚举网卡取第一个非回环 IPv4。</li>
 * </ol>
 */
public final class AdvertiseUrls {

    private AdvertiseUrls() {
    }

    /**
     * 校验 {@code http(s)://host[:port]}：scheme 合法且 host 非空 ⇒ 原样返回；否则 {@code null}。
     */
    public static String normalize(String candidate) {
        if (!hasText(candidate)) {
            return null;
        }
        try {
            URI uri = URI.create(candidate.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null
                    || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                    || !hasText(host)) {
                return null;
            }
            return candidate.trim();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * 解析对外基址：候选值合法 ⇒ 直接用；否则按探测 host + 本节点端口重建。
     *
     * @param configured 宿主显式配置（可为 null）
     * @param ip         调用方已知的本节点 ip（可为 null）
     * @param port       本节点端口（可为 null ⇒ 不带端口）
     */
    public static String resolve(String configured, String ip, Integer port) {
        String normalized = normalize(configured);
        if (normalized != null) {
            return normalized;
        }
        String host = detectHost(ip);
        if (!hasText(host)) {
            // 探测不到非回环地址 ⇒ 宁可**不上报**，也不产出 http://:port 这种坏形态
            return null;
        }
        return scheme() + "://" + formatHost(host) + (port == null ? "" : ":" + port);
    }

    /** 方案名（默认 http；可用 {@code skill.center.advertise-scheme} 覆盖）。 */
    public static String scheme() {
        String s = System.getProperty("skill.center.advertise-scheme",
                System.getenv().getOrDefault("SKILL_CENTER_ADVERTISE_SCHEME", "http")).trim();
        return s.isEmpty() ? "http" : s;
    }

    /** host 探测（见类注释的优先级）。探测不到 ⇒ {@code null}。 */
    public static String detectHost(String ip) {
        String configured = System.getProperty("skill.center.advertise-host");
        if (!hasText(configured)) {
            configured = System.getenv("SKILL_CENTER_ADVERTISE_HOST");
        }
        if (hasText(configured)) {
            return configured.trim();
        }
        String i = ip == null ? "" : ip.trim();
        if (hasText(i) && !"0.0.0.0".equals(i) && !"127.0.0.1".equals(i) && !"localhost".equalsIgnoreCase(i)) {
            return i;
        }
        try {
            InetAddress local = InetAddress.getLocalHost();
            if (local != null && !local.isLoopbackAddress() && !local.isAnyLocalAddress()) {
                return local.getHostAddress();
            }
        } catch (Exception ignore) {
            // 解析失败 ⇒ 继续枚举网卡
        }
        try {
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            while (nis != null && nis.hasMoreElements()) {
                NetworkInterface ni = nis.nextElement();
                if (!ni.isUp() || ni.isLoopback()) {
                    continue;
                }
                Enumeration<InetAddress> as = ni.getInetAddresses();
                while (as.hasMoreElements()) {
                    InetAddress a = as.nextElement();
                    if (a instanceof java.net.Inet4Address
                            && !a.isLoopbackAddress() && !a.isLinkLocalAddress()) {
                        return a.getHostAddress();
                    }
                }
            }
        } catch (Exception ignore) {
            // 无可用网卡 ⇒ null
        }
        return null;
    }

    /** IPv6 需要方括号。 */
    public static String formatHost(String host) {
        return host != null && host.indexOf(':') >= 0 && !host.startsWith("[") ? "[" + host + "]" : host;
    }

    private static boolean hasText(String s) {
        return s != null && !s.trim().isEmpty();
    }
}
