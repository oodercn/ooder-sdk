package net.ooder.bpm.metadata.service;

import net.ooder.bpm.metadata.enums.DeploymentProfile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 基础设施健康检测与自动修复服务。
 *
 * <p>职责：</p>
 * <ul>
 *   <li>检测各服务（AIServer/OODER-Test/Redis等）的可用性</li>
 *   <li>提供自动启动脚本执行能力</li>
 *   <li>收集环境诊断信息供LLM决策</li>
 * </ul>
 */
@Service
public class InfrastructureHealthService {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureHealthService.class);

    private final DeploymentProfile profile;
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2);

    /** 服务健康状态缓存 */
    private final Map<String, ServiceHealth> healthCache = new ConcurrentHashMap<>();

    /** ★ 2026-09-01: 远程 aiserver 地址（本地 studio 直连远端时，本地 localhost:9004 无监听会误判不可用） */
    @Value("${ooder.agent-sdk.aiserver-url:}")
    private String aiserverUrl;

    @Value("${user.serverUrl:}")
    private String userServerUrl;

    public InfrastructureHealthService() {
        this.profile = DeploymentProfile.current();
    }

    // ===== 健康检测 =====

    /**
     * 检测指定服务是否可用
     */
    public ServiceHealth checkService(String serviceName) {
        return checkService(serviceName, null);
    }

    /**
     * 检测指定服务是否可用（指定端口覆盖）
     * ★ 重构：aiserver检测优先使用ESB SDK（归一读取），不再HTTP直连
     */
    public ServiceHealth checkService(String serviceName, Integer overridePort) {
        Integer port = overridePort != null ? overridePort : profile.getServicePorts().get(serviceName);
        if (port == null) {
            return new ServiceHealth(serviceName, false, "未知服务: " + serviceName, null);
        }

        // ★ aiserver：优先通过ESB SDK检测VFSDiskService（归一读取，避免HTTP直连硬编码路径）
        // 注意：ooder-common-client不直接依赖vfs包，通过EsbUtil反射获取
        if ("aiserver".equals(serviceName)) {
            try {
                // 通过ESB反射获取VFSDiskService，不直接import vfs包
                Object diskService = net.ooder.jds.core.esb.EsbUtil.parExpression(
                    "VFSDiskService", Class.forName("net.ooder.vfs.service.VFSDiskService"));
                if (diskService != null) {
                    return new ServiceHealth(serviceName, true, "服务正常 (ESB SDK)", port);
                }
            } catch (ClassNotFoundException e) {
                log.debug("[InfrastructureHealth] VFSDiskService类不在classpath，fallback到远程/端口检测");
            } catch (Exception e) {
                log.debug("[InfrastructureHealth] ESB SDK检测aiserver失败，fallback到远程/端口检测: {}", e.getMessage());
            }
            // ★ 2026-09-01: 远程模式优先探测远端 aiserver（本地 studio 直连远端时 localhost:9004 无监听）
            String remoteUrl = resolveAiserverUrl();
            if (remoteUrl != null && !isLocalhostUrl(remoteUrl)) {
                ServiceHealth remoteHealth = checkHttpUrl(serviceName, remoteUrl);
                if (remoteHealth != null && remoteHealth.isHealthy()) {
                    return remoteHealth;
                }
                log.debug("[InfrastructureHealth] 远端 aiserver {} 探测失败，回退本地端口检测", remoteUrl);
            }
            // fallback: 端口连通性检测（不依赖具体URL路径）
            return checkPortConnectivity(serviceName, port);
        }

        // 其他服务：保持端口连通性检测
        return checkPortConnectivity(serviceName, port);
    }

    /**
     * ★ 端口连通性检测（归一抽取，不硬编码HTTP路径）
     */
    private ServiceHealth checkPortConnectivity(String serviceName, Integer port) {
        try {
            Socket socket = new Socket();
            socket.connect(new InetSocketAddress("localhost", port), 3000);
            socket.close();
            return new ServiceHealth(serviceName, true, "服务正常 (端口可达)", port);
        } catch (ConnectException e) {
            return new ServiceHealth(serviceName, false, "服务未启动 - Connection refused", port);
        } catch (Exception e) {
            return new ServiceHealth(serviceName, false, "检测失败: " + e.getMessage(), port);
        }
    }

    // ===== ★ 2026-09-01: 远程 aiserver 探测（本地 studio 直连远端时使用） =====

    /** 解析 aiserver 实际地址：优先 ooder.agent-sdk.aiserver-url，其次 user.serverUrl，最后本地端口配置。 */
    private String resolveAiserverUrl() {
        String url = aiserverUrl != null && !aiserverUrl.trim().isEmpty() ? aiserverUrl.trim()
                : userServerUrl != null && !userServerUrl.trim().isEmpty() ? userServerUrl.trim() : null;
        if (url == null || url.trim().isEmpty()) {
            url = System.getProperty("ooder.agent-sdk.aiserver-url");
        }
        if (url == null || url.trim().isEmpty()) {
            url = System.getProperty("user.serverUrl");
        }
        return url;
    }

    /** 判断 URL 是否指向本机（localhost/127.0.0.1）—— 本机地址仍走端口探测，不重复 HTTP 探测。 */
    private boolean isLocalhostUrl(String url) {
        try {
            String host = new URL(url).getHost();
            return host == null || "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host);
        } catch (Exception e) {
            return true;
        }
    }

    /** HTTP 探测远端服务（GET 基址/健康端点，3s 超时），任何 2xx/3xx/404 均视为可达。 */
    private ServiceHealth checkHttpUrl(String serviceName, String baseUrl) {
        String[] paths = { baseUrl, baseUrl + "/actuator/health" };
        for (String path : paths) {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(path).openConnection();
                conn.setConnectTimeout(3000);
                conn.setReadTimeout(3000);
                conn.setRequestMethod("GET");
                conn.setInstanceFollowRedirects(false);
                int code = conn.getResponseCode();
                conn.disconnect();
                if (code >= 200 && code < 500) {
                    return new ServiceHealth(serviceName, true, "服务正常 (HTTP " + code + ")", null);
                }
            } catch (Exception e) {
                log.debug("[InfrastructureHealth] HTTP 探测 {} 失败: {}", path, e.getMessage());
            }
        }
        return new ServiceHealth(serviceName, false, "远程 HTTP 探测失败: " + baseUrl, null);
    }

    /**
     * 检测所有必需服务的健康状态
     */
    public Map<String, ServiceHealth> checkAllServices() {
        Map<String, ServiceHealth> results = new LinkedHashMap<>();
        for (String service : profile.getRequiredServices()) {
            results.put(service, checkService(service));
        }
        return results;
    }

    /**
     * 快速检测 AIServer 是否可用（仅用于 SSE 预检）
     */
    public boolean isAIServerReady() {
        ServiceHealth health = checkService("aiserver");
        healthCache.put("aiserver", health);
        return health.isHealthy();
    }

    // ===== 自动修复 =====

    /**
     * 尝试启动指定服务
     *
     * @return 启动结果：success/error/message
     */
    public Map<String, Object> tryStartService(String serviceName) {
        Map<String, Object> result = new LinkedHashMap<>();
        String script = profile.getServiceStartScripts().get(serviceName);

        if (script == null) {
            result.put("success", false);
            result.put("error", "unknown_service");
            result.put("message", "未找到服务 " + serviceName + " 的启动脚本");
            result.put("suggestion", "请手动启动该服务");
            return result;
        }

        File scriptFile = new File(script);
        if (!scriptFile.exists()) {
            result.put("success", false);
            result.put("error", "script_not_found");
            result.put("message", "启动脚本不存在: " + script);
            result.put("suggestion", "请检查 OODER_HOME 环境变量配置，或手动启动服务");
            return result;
        }

        try {
            // Windows 下使用 cmd /c 执行脚本
            ProcessBuilder pb = new ProcessBuilder("cmd", "/c", script);
            pb.redirectErrorStream(true);
            Process process = pb.start();

            // 异步等待，不阻塞
            scheduler.submit(() -> {
                try {
                    int exitCode = process.waitFor();
                    log.info("[InfrastructureHealth] 启动脚本 {} 执行完成，退出码: {}", script, exitCode);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });

            result.put("success", true);
            result.put("message", "已触发服务启动，请稍候检查服务状态");
            result.put("script", script);
            return result;

        } catch (Exception e) {
            result.put("success", false);
            result.put("error", "execution_failed");
            result.put("message", "启动脚本执行失败: " + e.getMessage());
            result.put("suggestion", "请以管理员权限手动执行: " + script);
            return result;
        }
    }

    /**
     * 尝试自动修复所有不可用服务
     */
    public Map<String, Map<String, Object>> tryRepairAll() {
        Map<String, Map<String, Object>> results = new LinkedHashMap<>();
        Map<String, ServiceHealth> healthMap = checkAllServices();

        for (Map.Entry<String, ServiceHealth> entry : healthMap.entrySet()) {
            if (!entry.getValue().isHealthy()) {
                results.put(entry.getKey(), tryStartService(entry.getKey()));
            }
        }

        return results;
    }

    // ===== 诊断信息 =====

    /**
     * 获取完整的环境诊断报告（供 LLM 消费）
     */
    public Map<String, Object> getDiagnostics() {
        Map<String, Object> diagnostics = new LinkedHashMap<>();

        // 1. 部署版本信息
        diagnostics.put("profile", profile.toMap());

        // 2. 系统环境
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("javaVersion", System.getProperty("java.version"));
        env.put("osName", System.getProperty("os.name"));
        env.put("osVersion", System.getProperty("os.version"));
        env.put("userDir", System.getProperty("user.dir"));
        env.put("ooderHome", System.getProperty("ooder.home",
            System.getenv().getOrDefault("OODER_HOME", "未配置")));
        diagnostics.put("environment", env);

        // 3. 服务健康状态
        diagnostics.put("services", checkAllServices());

        // 4. 启动脚本路径
        diagnostics.put("startScripts", profile.getServiceStartScripts());

        // 5. ★ 常见错误检测
        diagnostics.put("commonErrors", detectCommonErrors());

        // 6. ★ 建议修复操作
        diagnostics.put("suggestedActions", suggestRepairActions(diagnostics));

        return diagnostics;
    }

    // ===== ★ 常见错误检测与修复 =====

    /**
     * 检测常见运行时错误
     */
    public Map<String, Object> detectCommonErrors() {
        Map<String, Object> errors = new LinkedHashMap<>();

        // 1. 端口冲突检测
        errors.put("portConflicts", detectPortConflicts());

        // 2. 磁盘空间检测
        errors.put("diskSpace", checkDiskSpace());

        // 3. Java版本兼容性
        errors.put("javaCompatibility", checkJavaCompatibility());

        // 4. 关键进程存活检测
        errors.put("processStatus", checkProcessStatus());

        return errors;
    }

    /**
     * 检测端口冲突 — 检查所有必需服务端口是否被非OODER进程占用
     */
    public List<Map<String, Object>> detectPortConflicts() {
        List<Map<String, Object>> conflicts = new ArrayList<>();
        Map<String, Integer> ports = profile.getServicePorts();

        for (Map.Entry<String, Integer> entry : ports.entrySet()) {
            String serviceName = entry.getKey();
            int port = entry.getValue();

            try {
                // 尝试连接端口
                Socket socket = new Socket();
                socket.connect(new InetSocketAddress("localhost", port), 1000);
                socket.close();

                // 端口已被占用 — 检查是否为OODER服务
                ServiceHealth health = checkService(serviceName);
                if (!health.isHealthy()) {
                    // 端口被占用但非OODER服务 → 冲突
                    Map<String, Object> conflict = new LinkedHashMap<>();
                    conflict.put("port", port);
                    conflict.put("expectedService", serviceName);
                    conflict.put("status", "OCCUPIED_BY_OTHER");
                    conflict.put("message", "端口" + port + "被非" + serviceName + "进程占用");
                    conflict.put("suggestion", "终止占用端口的进程或修改" + serviceName + "端口配置");
                    conflicts.add(conflict);
                }
            } catch (ConnectException e) {
                // 端口未被占用，正常
            } catch (Exception e) {
                // 忽略
            }
        }

        return conflicts;
    }

    /**
     * 检测磁盘空间
     */
    public Map<String, Object> checkDiskSpace() {
        Map<String, Object> diskInfo = new LinkedHashMap<>();
        try {
            File userDir = new File(System.getProperty("user.dir", "."));
            long freeSpace = userDir.getFreeSpace();
            long totalSpace = userDir.getTotalSpace();
            long usableSpace = userDir.getUsableSpace();
            double freePercent = totalSpace > 0 ? (double) usableSpace / totalSpace * 100 : 0;

            diskInfo.put("freeGB", String.format("%.1f", usableSpace / 1024.0 / 1024.0 / 1024.0));
            diskInfo.put("totalGB", String.format("%.1f", totalSpace / 1024.0 / 1024.0 / 1024.0));
            diskInfo.put("freePercent", String.format("%.1f%%", freePercent));
            diskInfo.put("healthy", usableSpace > 1024 * 1024 * 1024); // 至少1GB

            if (usableSpace < 1024 * 1024 * 1024) {
                diskInfo.put("warning", "磁盘可用空间不足1GB，可能影响文件写入和VFS操作");
            }
        } catch (Exception e) {
            diskInfo.put("error", "磁盘空间检测失败: " + e.getMessage());
        }
        return diskInfo;
    }

    /**
     * 检测Java版本兼容性
     */
    public Map<String, Object> checkJavaCompatibility() {
        Map<String, Object> compat = new LinkedHashMap<>();
        String javaVersion = System.getProperty("java.version");
        compat.put("javaVersion", javaVersion);

        // 解析主版本号
        int majorVersion = 8; // 默认
        try {
            if (javaVersion.startsWith("1.")) {
                majorVersion = Integer.parseInt(javaVersion.substring(2, 3));
            } else {
                int dotIdx = javaVersion.indexOf('.');
                if (dotIdx > 0) {
                    majorVersion = Integer.parseInt(javaVersion.substring(0, dotIdx));
                } else {
                    majorVersion = Integer.parseInt(javaVersion);
                }
            }
        } catch (NumberFormatException e) {
            // 保持默认
        }

        compat.put("majorVersion", majorVersion);
        boolean compatible = majorVersion >= 8;
        compat.put("compatible", compatible);
        compat.put("minimumRequired", 8);
        if (!compatible) {
            compat.put("warning", "Java版本低于JDK 8，可能导致运行时错误");
        }
        return compat;
    }

    /**
     * 检查关键进程状态 — 检测Java进程是否运行
     */
    public Map<String, Object> checkProcessStatus() {
        Map<String, Object> processInfo = new LinkedHashMap<>();
        try {
            ProcessBuilder pb = new ProcessBuilder("cmd", "/c", "tasklist", "/FI", "IMAGENAME eq java.exe", "/FO", "CSV", "/NH");
            pb.redirectErrorStream(true);
            Process process = pb.start();
            BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
            List<String> javaProcesses = new ArrayList<>();
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.contains("java")) {
                    javaProcesses.add(line);
                }
            }
            process.waitFor(5, TimeUnit.SECONDS);
            processInfo.put("javaProcessCount", javaProcesses.size());
            processInfo.put("processes", javaProcesses);
        } catch (Exception e) {
            processInfo.put("error", "进程检测失败: " + e.getMessage());
        }
        return processInfo;
    }

    /**
     * 根据诊断结果生成建议修复操作列表
     */
    private List<String> suggestRepairActions(Map<String, Object> diagnostics) {
        List<String> actions = new ArrayList<>();

        // 检查不可用服务
        @SuppressWarnings("unchecked")
        Map<String, ServiceHealth> services = (Map<String, ServiceHealth>) diagnostics.get("services");
        if (services != null) {
            for (Map.Entry<String, ServiceHealth> entry : services.entrySet()) {
                if (!entry.getValue().isHealthy()) {
                    actions.add("启动" + entry.getKey() + "服务(端口" + entry.getValue().getPort() + ")");
                }
            }
        }

        // 检查端口冲突
        @SuppressWarnings("unchecked")
        Map<String, Object> commonErrors = (Map<String, Object>) diagnostics.get("commonErrors");
        if (commonErrors != null) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> portConflicts = (List<Map<String, Object>>) commonErrors.get("portConflicts");
            if (portConflicts != null && !portConflicts.isEmpty()) {
                for (Map<String, Object> conflict : portConflicts) {
                    actions.add("解决端口冲突: " + conflict.get("message"));
                }
            }

            // 检查磁盘空间
            @SuppressWarnings("unchecked")
            Map<String, Object> diskSpace = (Map<String, Object>) commonErrors.get("diskSpace");
            if (diskSpace != null && Boolean.FALSE.equals(diskSpace.get("healthy"))) {
                actions.add("释放磁盘空间（当前可用不足1GB）");
            }
        }

        if (actions.isEmpty()) {
            actions.add("所有服务正常运行，无需修复");
        }

        return actions;
    }

    /**
     * 获取健康状态摘要（简短版本）
     */
    public String getHealthSummary() {
        Map<String, ServiceHealth> healthMap = checkAllServices();
        StringBuilder sb = new StringBuilder();
        sb.append("部署版本: ").append(profile.getLabel()).append("\n");
        sb.append("服务状态:\n");
        healthMap.forEach((name, health) -> {
            sb.append("  - ").append(name).append(": ")
              .append(health.isHealthy() ? "✅ 正常" : "❌ " + health.getMessage())
              .append("\n");
        });
        return sb.toString();
    }

    // ===== 内部类 =====

    public static class ServiceHealth {
        private final String serviceName;
        private final boolean healthy;
        private final String message;
        private final Integer port;

        public ServiceHealth(String serviceName, boolean healthy, String message, Integer port) {
            this.serviceName = serviceName;
            this.healthy = healthy;
            this.message = message;
            this.port = port;
        }

        public String getServiceName() { return serviceName; }
        public boolean isHealthy() { return healthy; }
        public String getMessage() { return message; }
        public Integer getPort() { return port; }

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("serviceName", serviceName);
            map.put("healthy", healthy);
            map.put("message", message);
            map.put("port", port);
            return map;
        }
    }
}