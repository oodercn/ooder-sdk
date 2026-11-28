package net.ooder.sc.client.registration;

import com.alibaba.fastjson2.JSONObject;

import java.io.InputStream;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;

/**
 * ★ 2026-10-17（P1-a / R5）：集群注册载荷的 **metadata** 构建器（只读、无副作用）。
 *
 * <h3>要解决的坑</h3>
 * <p>{@code CLUSTER_NODE} 表本来就有 {@code METADATA} 列，但注册端**从不写**（实测全为 {@code null}）
 * ⇒ 同款多实例（studio-8014/8016/8017/8018/8098/8104）在 console 上只能靠端口猜，
 * 分不清"谁是什么角色、属于哪个组、跑的是哪个包"。</p>
 *
 * <h3>写什么</h3>
 * <table>
 *   <tr><td>{@code role}</td><td>注册角色（与 CLUSTER_NODE.ROLE 同源）</td></tr>
 *   <tr><td>{@code instanceId}</td><td>节点名（命名规范 §2.4：{@code <sysId>-<port>}）</td></tr>
 *   <tr><td>{@code group}</td><td>{@code -Dooder.instance.group} / {@code INSTANCE_GROUP}；留空=未分组</td></tr>
 *   <tr><td>{@code desc}</td><td>{@code -Dooder.instance.desc} / {@code INSTANCE_DESC}</td></tr>
 *   <tr><td>{@code version}</td><td>classpath 上 {@code META-INF/build-info.properties} 的 {@code build.version}</td></tr>
 *   <tr><td>{@code jarMd5}</td><td>运行 jar 的 MD5（进程内只算一次，222MB 约 0.3s）</td></tr>
 *   <tr><td>{@code bizJars}</td><td>{@code loader.path} 目录下的外置 jar 名（不含 *.bak）</td></tr>
 *   <tr><td>{@code startedAt}</td><td>进程启动时刻（ISO-8601）</td></tr>
 *   <tr><td>{@code capabilities}</td><td>能力串（与注册体同值，便于单表阅读）</td></tr>
 * </table>
 *
 * <p>不含任何密钥：只读进程参数与文件元数据，不读 systemd Environment。</p>
 */
public final class NodeMetadata {

    private NodeMetadata() {
    }

    public static String build(String role, String nodeName, String applicationName, String capabilities) {
        JSONObject m = new JSONObject();
        m.put("role", nz(role, nz(applicationName, "UNKNOWN")));
        m.put("instanceId", nz(nodeName, applicationName));
        m.put("group", firstNonBlank(System.getProperty("ooder.instance.group"), System.getenv("INSTANCE_GROUP")));
        m.put("desc", firstNonBlank(System.getProperty("ooder.instance.desc"), System.getenv("INSTANCE_DESC")));
        m.put("version", buildVersion());
        m.put("jarMd5", jarMd5());
        m.put("bizJars", bizJars());
        m.put("startedAt", startedAt());
        m.put("capabilities", capabilities == null ? "" : capabilities);
        return m.toJSONString();
    }

    /** {@code -Dooder.instance.group} > {@code INSTANCE_GROUP} > ""。 */
    private static String firstNonBlank(String... values) {
        if (values == null) {
            return "";
        }
        for (String v : values) {
            if (v != null && !v.trim().isEmpty()) {
                return v.trim();
            }
        }
        return "";
    }

    private static String nz(String v, String fallback) {
        return v == null || v.trim().isEmpty() ? (fallback == null ? "" : fallback) : v.trim();
    }

    /** 构建信息：{@code META-INF/build-info.properties} 的 {@code build.version}；取不到返回 ""。 */
    private static String buildVersion() {
        try (InputStream in = NodeMetadata.class.getClassLoader().getResourceAsStream("META-INF/build-info.properties")) {
            if (in == null) {
                return "";
            }
            Properties p = new Properties();
            p.load(in);
            String v = p.getProperty("build.version");
            return v == null ? "" : v;
        } catch (Exception e) {
            return "";
        }
    }

    /** 运行 jar 的 MD5（{@code java.class.path} 里第一个 .jar）；无 jar 或失败返回 ""。 */
    private static String jarMd5() {
        String cp = System.getProperty("java.class.path", "");
        for (String seg : cp.split(java.io.File.pathSeparator)) {
            if (!seg.toLowerCase().endsWith(".jar")) {
                continue;
            }
            java.io.File f = new java.io.File(seg);
            if (!f.isFile()) {
                continue;
            }
            try {
                MessageDigest md = MessageDigest.getInstance("MD5");
                byte[] buf = new byte[1 << 20];
                try (InputStream in = new java.io.FileInputStream(f)) {
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        md.update(buf, 0, n);
                    }
                }
                StringBuilder sb = new StringBuilder(32);
                for (byte b : md.digest()) {
                    sb.append(String.format("%02x", b));
                }
                return sb.toString();
            } catch (Exception e) {
                return "";
            }
        }
        return "";
    }

    /** {@code loader.path} 目录下的外置 jar 名（去重、排除 *.bak*）。 */
    private static List<String> bizJars() {
        Set<String> out = new LinkedHashSet<String>();
        String lp = System.getProperty("loader.path");
        if (lp == null || lp.trim().isEmpty()) {
            lp = System.getenv("LOADER_PATH");
        }
        if (lp == null || lp.trim().isEmpty()) {
            return new ArrayList<String>();
        }
        // 分隔符：逗号优先（Boot 通用）；单条 Windows 盘符路径（C:\…）不能被 ':' 拆开；其余按 ':' 拆。
        java.util.List<String> segs = new ArrayList<String>();
        if (lp.indexOf(',') >= 0) {
            segs.addAll(Arrays.asList(lp.split(",")));
        } else if (lp.matches("^[A-Za-z]:[\\\\/].*")) {
            segs.add(lp);
        } else {
            segs.addAll(Arrays.asList(lp.split(":")));
        }
        for (String seg : segs) {
            String p = seg.trim();
            if (p.isEmpty()) {
                continue;
            }
            java.io.File dir = new java.io.File(p);
            if (!dir.isDirectory()) {
                continue;
            }
            String[] names = dir.list();
            if (names == null) {
                continue;
            }
            Arrays.sort(names);
            for (String n : names) {
                if (n.toLowerCase().endsWith(".jar") && !n.contains(".bak")) {
                    out.add(n);
                }
            }
        }
        return new ArrayList<String>(out);
    }

    private static String startedAt() {
        try {
            return ProcessHandle.current().info().startInstant()
                    .map(Instant::toString).orElse("");
        } catch (Throwable t) {
            return "";
        }
    }
}
