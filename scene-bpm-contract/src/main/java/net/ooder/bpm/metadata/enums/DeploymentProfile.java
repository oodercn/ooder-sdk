package net.ooder.bpm.metadata.enums;

import java.util.*;

/**
 * 部署版本配置 — 定义 dev/强化版/企业版 三种部署形态。
 *
 * <p>不同版本对应不同的基础设施要求和功能集：</p>
 * <ul>
 *   <li>DEV — 简化版，最小化依赖，适合开发调试</li>
 *   <li>ENHANCED — 强化版，完整AI能力，适合专业用户</li>
 *   <li>ENTERPRISE — 企业版，分布式部署，高可用架构</li>
 * </ul>
 */
public enum DeploymentProfile {

    /**
     * 开发版（默认）— 简化配置
     * - 仅需要 Studio + AIServer 两个服务
     * - AIServer 内嵌 VFS，无需独立数据库
     * - 无需 Redis/MinIO 等外部依赖
     */
    DEV("dev", "开发版", "简化配置，最小化依赖",
        Arrays.asList("studio", "aiserver"),
        Collections.emptyList(),
        false, false),

    /**
     * 强化版 — 完整AI能力
     * - Studio + AIServer + OODER-Test
     * - 支持 VFS 持久化到数据库
     * - 支持流程调试和测试
     */
    ENHANCED("enhanced", "强化版", "完整AI能力，支持调试",
        Arrays.asList("studio", "aiserver", "ooder-test"),
        Arrays.asList("database"),
        true, true),

    /**
     * 企业版 — 分布式部署
     * - 所有服务 + 高可用配置
     * - Redis 缓存、MinIO 对象存储
     * - 多节点负载均衡
     */
    ENTERPRISE("enterprise", "企业版", "分布式部署，高可用架构",
        Arrays.asList("studio", "aiserver", "ooder-test", "redis", "minio"),
        Arrays.asList("database", "cache", "storage"),
        true, true);

    private final String code;
    private final String label;
    private final String description;
    private final List<String> requiredServices;
    private final List<String> externalDeps;
    private final boolean requiresDatabase;
    private final boolean supportsDebug;

    DeploymentProfile(String code, String label, String description,
                      List<String> requiredServices, List<String> externalDeps,
                      boolean requiresDatabase, boolean supportsDebug) {
        this.code = code;
        this.label = label;
        this.description = description;
        this.requiredServices = Collections.unmodifiableList(requiredServices);
        this.externalDeps = Collections.unmodifiableList(externalDeps);
        this.requiresDatabase = requiresDatabase;
        this.supportsDebug = supportsDebug;
    }

    public String getCode() { return code; }
    public String getLabel() { return label; }
    public String getDescription() { return description; }
    public List<String> getRequiredServices() { return requiredServices; }
    public List<String> getExternalDeps() { return externalDeps; }
    public boolean isRequiresDatabase() { return requiresDatabase; }
    public boolean isSupportsDebug() { return supportsDebug; }

    /**
     * 从环境变量或配置获取当前部署版本
     */
    public static DeploymentProfile current() {
        String profile = System.getProperty("ooder.profile",
            System.getenv().getOrDefault("OODER_PROFILE", "dev"));
        return fromCode(profile);
    }

    public static DeploymentProfile fromCode(String code) {
        if (code == null) return DEV;
        for (DeploymentProfile p : values()) {
            if (p.code.equalsIgnoreCase(code)) return p;
        }
        return DEV;
    }

    /**
     * 获取服务默认端口映射
     */
    public Map<String, Integer> getServicePorts() {
        Map<String, Integer> ports = new LinkedHashMap<>();
        // ★ 2026-08-22 Loop 修复: studio 端口从 STUDIO_PORT 环境变量读取，避免硬编码 8099
        //   根因: ooder-pro 用 STUDIO_PORT=8100 启动时，InfrastructureHealthService.checkService("studio")
        //         仍检测 8099 → 永远判不可用 → 触发 aiserver 降级，流程只执行 1 步就提前结束。
        //   修复: 对齐实际监听端口，使 studio 健康检测通过，流程可完整执行（含 LLM 转换）。
        int studioPort = 8099;
        String envPort = System.getenv("STUDIO_PORT");
        if (envPort != null && envPort.matches("\\d+")) {
            studioPort = Integer.parseInt(envPort);
        }
        ports.put("studio", studioPort);
        ports.put("aiserver", 9004);
        ports.put("ooder-test", 9005);
        ports.put("redis", 6379);
        ports.put("minio", 9000);
        return ports;
    }

    /**
     * 获取服务启动脚本路径
     */
    public Map<String, String> getServiceStartScripts() {
        Map<String, String> scripts = new LinkedHashMap<>();
        String baseDir = System.getProperty("ooder.home",
            System.getenv().getOrDefault("OODER_HOME", "."));
        scripts.put("aiserver", baseDir + "/aiserver/bin/start-aiserver.bat");
        scripts.put("ooder-test", baseDir + "/ooder-test/bin/start-ooder-test.bat");
        scripts.put("studio", baseDir + "/studio/bin/start-studio.bat");
        return scripts;
    }

    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("code", code);
        map.put("label", label);
        map.put("description", description);
        map.put("requiredServices", requiredServices);
        map.put("externalDeps", externalDeps);
        map.put("requiresDatabase", requiresDatabase);
        map.put("supportsDebug", supportsDebug);
        map.put("servicePorts", getServicePorts());
        return map;
    }
}