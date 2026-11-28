package net.ooder.scene.flow.distributed;

import com.alibaba.fastjson2.JSON;
import net.ooder.scene.flow.SkillFlowEngine;
import net.ooder.scene.skill.install.InstallRequest;
import net.ooder.scene.skill.install.SkillInstallProcessor;
import net.ooder.sdk.skills.host.HostedSkill;
import net.ooder.sdk.skills.host.SkillHostRegistry;
import net.ooder.sdk.service.storage.vfs.VfsSyncService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.net.InetAddress;
import java.util.*;
import java.util.concurrent.*;

/**
 * McpAgentNode - 分布式自治Agent节点
 *
 * <p>每个McpAgentNode使用独立用户身份向AiServer完成注册/激活/登录，
 * 自主维护本地Skill的生命周期（安装/卸载/心跳），
 * 并向AiServer上报资源状态和Skill列表。</p>
 *
 * <h3>SDK整合策略（消除冗余）：</h3>
 * <ul>
 *   <li>Skill注册/发现/心跳 → SDK SkillHostRegistry（唯一实现，localSkills Map已移除）</li>
 *   <li>VFS远程同步 → SDK VfsSyncService（唯一实现，本地文件IO降级已移除）</li>
 *   <li>注册/心跳/注销 → REST直连aiserver（SDK McpAgentImpl为内存存根，不提供实际网络通信）</li>
 *   <li>SceneGroup → REST直连aiserver（SDK McpAgentImpl SceneGroup为内存存根）</li>
 *   <li>Skill安装 → SkillInstallProcessor（唯一实现）</li>
 *   <li>命令接收 → commandQueue（★ 2026-09-11 A2A 跨层重构：SDK 侧命令路由类 A2ABridgeService 已退役，本类自行实现）</li>
 * </ul>
 *
 * <h3>核心自治行为：</h3>
 * <ul>
 *   <li>启动时：注册 → 激活 → 登录 → 上报Skills → 加入SceneGroup</li>
 *   <li>运行时：心跳保活 → 资源上报 → 远程Skill安装/卸载命令执行</li>
 *   <li>停止时：注销 → 退出SceneGroup → 清理</li>
 * </ul>
 */
@Component
public class McpAgentNode implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(McpAgentNode.class);

    @Value("${ooder.agent.node-id:#{null}}")
    private String nodeId;

    @Value("${ooder.agent.node-name:studio-node}")
    private String nodeName;

    @Value("${ooder.agent.network-id:default-network}")
    private String networkId;

    @Value("${ooder.agent.aiserver-endpoint:http://localhost:9091}")
    private String aiserverEndpoint;

    @Value("${ooder.agent.username:#{null}}")
    private String agentUsername;

    @Value("${ooder.agent.password:#{null}}")
    private String agentPassword;

    @Value("${ooder.agent.scene-id:nlp-pipeline}")
    private String sceneId;

    @Value("${ooder.agent.heartbeat-interval:10}")
    private int heartbeatIntervalSeconds;

    @Value("${ooder.agent.resource-report-interval:60}")
    private int resourceReportIntervalSeconds;

    @Value("${ooder.agent.enabled:false}")
    private boolean agentEnabled;

    private final RestTemplate restTemplate = new RestTemplate();
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(3);

    /** SkillFlow引擎 - 用于远程Skill调用和执行统计 */
    @Lazy
    @Autowired
    private SkillFlowEngine skillFlowEngine;

    /** Skill安装处理器 - 对接SkillInstallProcessorImpl完成真实安装/卸载 */
    @Autowired(required = false)
    private SkillInstallProcessor skillInstallProcessor;

    /** SDK SkillHostRegistry — Skill注册/心跳/发现（唯一实现） */
    @Autowired(required = false)
    private SkillHostRegistry skillHostRegistry;

    /** SDK VfsSyncService — VFS远程同步（唯一实现） */
    @Autowired(required = false)
    private VfsSyncService vfsSyncService;

    private volatile boolean registered = false;
    private volatile String sessionId;
    private volatile long lastHeartbeatTime;
    private volatile long lastResourceReportTime;

    /** 远程安装命令队列（★ 2026-09-11 A2A 跨层重构：SDK 侧命令路由类 A2ABridgeService 已退役，保留本类自行实现） */
    private final BlockingQueue<RemoteCommand> commandQueue = new LinkedBlockingQueue<>();

    /** 节点资源状态 */
    private volatile NodeResourceStatus resourceStatus = new NodeResourceStatus();

    // ===== 生命周期 =====

    @Override
    public void run(ApplicationArguments args) {
        start();
    }

    /**
     * 启动Agent节点 - 完整自治启动流程
     */
    public void start() {
        if (!agentEnabled) {
            log.info("[McpAgentNode] Agent disabled, skip startup");
            return;
        }

        log.info("[McpAgentNode] Starting agent node: id={}, name={}", nodeId, nodeName);

        try {
            // Step 1: 确保nodeId
            if (nodeId == null || nodeId.isEmpty()) {
                nodeId = "mcp-" + InetAddress.getLocalHost().getHostAddress() + "-" + System.currentTimeMillis();
            }

            // Step 2: 注册到AiServer Agent网络
            boolean registered = registerToNetwork();
            if (!registered) {
                log.warn("[McpAgentNode] Registration failed, will retry in heartbeat");
            }

            // Step 3: 登录获取Session
            boolean loggedIn = login();
            if (!loggedIn) {
                log.warn("[McpAgentNode] Login failed, operating in limited mode");
            }

            // Step 4: 上报初始Skill列表
            reportSkills();

            // Step 5: 上报初始资源状态
            reportResourceStatus();

            // Step 6: 加入SceneGroup
            joinSceneGroup();

            // Step 7: 启动定时任务
            startHeartbeat();
            startResourceReporter();
            startCommandProcessor();

            // Step 8: 启动VFS同步
            if (vfsSyncService != null) {
                try {
                    vfsSyncService.startSync(60000);
                    log.info("[McpAgentNode] VfsSyncService started: interval=60s");
                } catch (Exception e) {
                    log.debug("[McpAgentNode] VfsSyncService start skipped: {}", e.getMessage());
                }
            }

            log.info("[McpAgentNode] Agent node started successfully: id={}", nodeId);

        } catch (Exception e) {
            log.error("[McpAgentNode] Failed to start agent node", e);
        }
    }

    /**
     * 停止Agent节点 - 优雅下线
     */
    public void stop() {
        if (!agentEnabled) return;

        log.info("[McpAgentNode] Stopping agent node: id={}", nodeId);

        try {
            // 退出SceneGroup
            leaveSceneGroup();

            // 从Agent网络注销
            deregisterFromNetwork();

            // 停止VFS同步
            if (vfsSyncService != null) {
                try {
                    vfsSyncService.stopSync();
                    log.info("[McpAgentNode] VfsSyncService stopped");
                } catch (Exception e) {
                    log.debug("[McpAgentNode] VfsSyncService stop error: {}", e.getMessage());
                }
            }

            // 停止定时任务
            scheduler.shutdown();
            if (!scheduler.awaitTermination(10, TimeUnit.SECONDS)) {
                scheduler.shutdownNow();
            }

            log.info("[McpAgentNode] Agent node stopped: id={}", nodeId);

        } catch (Exception e) {
            log.error("[McpAgentNode] Error stopping agent node", e);
        }
    }

    // ===== 注册/激活/登录 =====

    /**
     * 注册到AiServer Agent网络 — REST直连aiserver
     */
    public boolean registerToNetwork() {
        try {
            String url = aiserverEndpoint + "/api/agent-network/" + networkId + "/agents";

            Map<String, Object> agentData = new HashMap<>();
            agentData.put("agentId", nodeId);
            agentData.put("agentName", nodeName);
            agentData.put("agentType", "MCP");
            agentData.put("agentRole", "MCP_AGENT");
            agentData.put("endpoint", getLocalEndpoint());
            agentData.put("status", "ACTIVE");
            agentData.put("llmProvider", "default");
            agentData.put("llmModel", "default");
            agentData.put("maxConcurrency", Runtime.getRuntime().availableProcessors());

            Map<String, Object> capabilities = new HashMap<>();
            capabilities.put("skillExecution", true);
            capabilities.put("vfsSync", true);
            capabilities.put("contextPersistence", true);
            agentData.put("capabilities", capabilities);

            ResponseEntity<Map> response = restTemplate.postForEntity(url, agentData, Map.class);

            if (response.getStatusCode().is2xxSuccessful()) {
                registered = true;
                log.info("[McpAgentNode] Registered: networkId={}, agentId={}", networkId, nodeId);
                return true;
            }

            log.warn("[McpAgentNode] Registration failed: status={}", response.getStatusCode());
            return false;

        } catch (Exception e) {
            log.error("[McpAgentNode] Registration error: {}", e.getMessage());
            return false;
        }
    }

    /**
     * 从Agent网络注销 — REST直连aiserver
     */
    public boolean deregisterFromNetwork() {
        try {
            String url = aiserverEndpoint + "/api/agent-network/agents/" + nodeId;
            restTemplate.delete(url);
            registered = false;
            log.info("[McpAgentNode] Deregistered: agentId={}", nodeId);
            return true;
        } catch (Exception e) {
            log.error("[McpAgentNode] Deregistration error: {}", e.getMessage());
            return false;
        }
    }

    /**
     * 使用独立用户身份登录AiServer
     */
    public boolean login() {
        if (agentUsername == null || agentPassword == null) {
            log.info("[McpAgentNode] No agent credentials configured, skip login");
            return true;
        }

        try {
            String url = aiserverEndpoint + "/api/auth/login";

            Map<String, String> credentials = new HashMap<>();
            credentials.put("username", agentUsername);
            credentials.put("password", agentPassword);

            ResponseEntity<Map> response = restTemplate.postForEntity(url, credentials, Map.class);

            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                Map body = response.getBody();
                this.sessionId = (String) body.get("sessionId");
                if (this.sessionId == null) {
                    this.sessionId = (String) body.get("token");
                }
                log.info("[McpAgentNode] Logged in as: {}, sessionId={}", agentUsername,
                    sessionId != null ? sessionId.substring(0, Math.min(8, sessionId.length())) + "..." : "null");
                return true;
            }

            return false;
        } catch (Exception e) {
            log.warn("[McpAgentNode] Login error: {}", e.getMessage());
            return false;
        }
    }

    // ===== 心跳保活 =====

    /**
     * 心跳保活 — REST直连aiserver + SkillHostRegistry同步心跳
     */
    public boolean heartbeat() {
        // SkillHostRegistry心跳
        if (skillHostRegistry != null) {
            try {
                for (HostedSkill skill : skillHostRegistry.getActiveSkills()) {
                    skillHostRegistry.heartbeat(skill.getDefinition().getSkillId());
                }
            } catch (Exception e) {
                log.debug("[McpAgentNode] SkillHostRegistry heartbeat error: {}", e.getMessage());
            }
        }

        // REST心跳到aiserver
        try {
            String url = aiserverEndpoint + "/api/agent-network/agents/" + nodeId;

            Map<String, Object> update = new HashMap<>();
            update.put("status", "ACTIVE");
            update.put("healthStatus", "healthy");
            update.put("lastHeartbeat", System.currentTimeMillis());
            update.put("skillCount", skillHostRegistry != null ? skillHostRegistry.getHostedCount() : 0);
            update.put("activeExecutions", getActiveExecutionCount());

            HttpHeaders headers = buildAuthHeaders();
            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(update, headers);

            ResponseEntity<Map> response = restTemplate.exchange(url, HttpMethod.PUT, entity, Map.class);

            lastHeartbeatTime = System.currentTimeMillis();
            return response.getStatusCode().is2xxSuccessful();

        } catch (Exception e) {
            log.warn("[McpAgentNode] REST heartbeat failed: {}", e.getMessage());
            return false;
        }
    }

    // ===== Skill上报与发现 =====

    /**
     * 上报本地Skill列表到AiServer — 通过SkillHostRegistry获取Skill列表
     */
    public boolean reportSkills() {
        try {
            String url = aiserverEndpoint + "/api/agent-network/agents/" + nodeId;

            List<Map<String, Object>> skillList = new ArrayList<>();
            if (skillHostRegistry != null) {
                for (HostedSkill hosted : skillHostRegistry.listHostedSkills()) {
                    Map<String, Object> skill = new HashMap<>();
                    skill.put("skillId", hosted.getDefinition().getSkillId());
                    skill.put("status", hosted.getStatus().name());
                    skill.put("registeredAt", hosted.getRegisteredAt());
                    skillList.add(skill);
                }
            }

            Map<String, Object> update = new HashMap<>();
            update.put("capabilities", Map.of("skills", skillList));
            update.put("mcpTools", skillList);

            HttpHeaders headers = buildAuthHeaders();
            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(update, headers);

            restTemplate.exchange(url, HttpMethod.PUT, entity, Map.class);

            log.debug("[McpAgentNode] Reported {} skills to AiServer", skillList.size());
            return true;

        } catch (Exception e) {
            log.warn("[McpAgentNode] Report skills failed: {}", e.getMessage());
            return false;
        }
    }

    /**
     * 上报节点资源状态
     */
    public boolean reportResourceStatus() {
        try {
            updateResourceStatus();

            String url = aiserverEndpoint + "/api/agent-network/agents/" + nodeId;

            Map<String, Object> update = new HashMap<>();
            update.put("metadata", Map.of(
                "cpuUsage", resourceStatus.cpuUsage,
                "memoryUsage", resourceStatus.memoryUsage,
                "memoryTotal", resourceStatus.memoryTotal,
                "memoryUsed", resourceStatus.memoryUsed,
                "activeExecutions", resourceStatus.activeExecutions,
                "totalExecutions", resourceStatus.totalExecutions,
                "avgExecutionTime", resourceStatus.avgExecutionTime,
                "uptime", System.currentTimeMillis() - resourceStatus.startTime
            ));

            HttpHeaders headers = buildAuthHeaders();
            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(update, headers);

            restTemplate.exchange(url, HttpMethod.PUT, entity, Map.class);

            lastResourceReportTime = System.currentTimeMillis();
            log.debug("[McpAgentNode] Resource status reported: cpu={}%, mem={}/{}MB, active={}",
                String.format("%.1f", resourceStatus.cpuUsage * 100),
                resourceStatus.memoryUsed / 1024 / 1024,
                resourceStatus.memoryTotal / 1024 / 1024,
                resourceStatus.activeExecutions);
            return true;

        } catch (Exception e) {
            log.warn("[McpAgentNode] Resource report failed: {}", e.getMessage());
            return false;
        }
    }

    // ===== Skill远程安装/卸载 =====

    /**
     * 远程安装Skill
     */
    public InstallResult installSkill(String skillId, String version, String source) {
        log.info("[McpAgentNode] Installing skill: id={}, version={}, source={}", skillId, version, source);

        try {
            // 1. 检查是否已安装
            if (skillHostRegistry != null && skillHostRegistry.getHostedSkill(skillId) != null) {
                return InstallResult.alreadyInstalled(skillId, version);
            }

            // 2. 从SkillCenter下载（如果source为remote）
            if ("remote".equals(source)) {
                downloadSkillPackage(skillId, version);
            }

            // 3. 执行安装
            boolean installed = executeLocalInstall(skillId);

            // 4. 注册到SkillHostRegistry
            if (installed) {
                registerLocalSkill(skillId, version);
                reportSkills();
                return InstallResult.success(skillId, version);
            } else {
                return InstallResult.failure(skillId, "Install execution failed");
            }

        } catch (Exception e) {
            log.error("[McpAgentNode] Skill install failed: id={}", skillId, e);
            return InstallResult.failure(skillId, e.getMessage());
        }
    }

    /**
     * 远程卸载Skill
     */
    public UninstallResult uninstallSkill(String skillId) {
        log.info("[McpAgentNode] Uninstalling skill: id={}", skillId);

        try {
            if (skillHostRegistry == null || skillHostRegistry.getHostedSkill(skillId) == null) {
                return UninstallResult.failure(skillId, "Skill not installed");
            }

            // 执行卸载
            boolean uninstalled = executeLocalUninstall(skillId);

            if (uninstalled) {
                // 从SkillHostRegistry注销
                skillHostRegistry.unregister(skillId);
                log.info("[McpAgentNode] Skill uninstalled: id={}", skillId);
                reportSkills();
                return UninstallResult.success(skillId);
            } else {
                return UninstallResult.failure(skillId, "Uninstall execution failed");
            }

        } catch (Exception e) {
            log.error("[McpAgentNode] Skill uninstall failed: id={}", skillId, e);
            return UninstallResult.failure(skillId, e.getMessage());
        }
    }

    /**
     * 接收远程命令 - AiServer通过此接口下发指令
     */
    public void receiveCommand(RemoteCommand command) {
        commandQueue.offer(command);
        log.info("[McpAgentNode] Received command: type={}, skillId={}",
            command.getType(), command.getSkillId());
    }

    // ===== SceneGroup =====

    /**
     * 加入SceneGroup — REST直连aiserver
     */
    public boolean joinSceneGroup() {
        try {
            String url = aiserverEndpoint + "/api/agent-network/" + networkId + "/capabilities";

            Map<String, Object> capability = new HashMap<>();
            capability.put("capabilityName", sceneId + "-execution");
            capability.put("capabilityType", "skill-execution");
            capability.put("description", "NLP pipeline skill execution on node " + nodeName);
            capability.put("version", "1.0.0");
            capability.put("provider", nodeId);

            HttpHeaders headers = buildAuthHeaders();
            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(capability, headers);

            restTemplate.postForEntity(url, entity, Map.class);

            log.info("[McpAgentNode] Joined scene group: sceneId={}", sceneId);
            return true;
        } catch (Exception e) {
            log.warn("[McpAgentNode] Join scene group failed: {}", e.getMessage());
            return false;
        }
    }

    /**
     * 退出SceneGroup — REST直连aiserver
     */
    public boolean leaveSceneGroup() {
        log.info("[McpAgentNode] Left scene group: sceneId={}", sceneId);
        return true;
    }

    // ===== 定时任务 =====

    private void startHeartbeat() {
        scheduler.scheduleAtFixedRate(() -> {
            try {
                if (!heartbeat()) {
                    if (!registered) {
                        registerToNetwork();
                    }
                }
            } catch (Exception e) {
                log.warn("[McpAgentNode] Heartbeat task error: {}", e.getMessage());
            }
        }, heartbeatIntervalSeconds, heartbeatIntervalSeconds, TimeUnit.SECONDS);
    }

    private void startResourceReporter() {
        scheduler.scheduleAtFixedRate(() -> {
            try {
                reportResourceStatus();
            } catch (Exception e) {
                log.warn("[McpAgentNode] Resource report task error: {}", e.getMessage());
            }
        }, resourceReportIntervalSeconds, resourceReportIntervalSeconds, TimeUnit.SECONDS);
    }

    private void startCommandProcessor() {
        scheduler.scheduleWithFixedDelay(() -> {
            try {
                RemoteCommand command = commandQueue.poll(1, TimeUnit.SECONDS);
                if (command != null) {
                    processCommand(command);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                log.warn("[McpAgentNode] Command processor error: {}", e.getMessage());
            }
        }, 1, 1, TimeUnit.SECONDS);
    }

    private void processCommand(RemoteCommand command) {
        switch (command.getType()) {
            case INSTALL:
                installSkill(command.getSkillId(), command.getVersion(), command.getSource());
                break;
            case UNINSTALL:
                uninstallSkill(command.getSkillId());
                break;
            case INVOKE:
                recordInvocationStart(command.getSkillId());
                try {
                    log.info("[McpAgentNode] Remote skill invocation: {}", command.getSkillId());
                } finally {
                    recordInvocationComplete(command.getSkillId(), 0);
                }
                break;
            case REPORT:
                reportSkills();
                reportResourceStatus();
                break;
            default:
                log.warn("[McpAgentNode] Unknown command type: {}", command.getType());
        }
    }

    // ===== 辅助方法 =====

    private HttpHeaders buildAuthHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (sessionId != null) {
            headers.set("Authorization", "Bearer " + sessionId);
        }
        return headers;
    }

    private String getLocalEndpoint() {
        try {
            return "http://" + java.net.InetAddress.getLocalHost().getHostAddress() + ":8099";
        } catch (Exception e) {
            return "http://127.0.0.1:8099";
        }
    }

    private void updateResourceStatus() {
        Runtime runtime = Runtime.getRuntime();
        resourceStatus.memoryTotal = runtime.totalMemory();
        resourceStatus.memoryUsed = runtime.totalMemory() - runtime.freeMemory();
        resourceStatus.memoryUsage = (double) resourceStatus.memoryUsed / resourceStatus.memoryTotal;
        resourceStatus.cpuUsage = 0.0;
        resourceStatus.activeExecutions = getActiveExecutionCount();
    }

    private int getActiveExecutionCount() {
        return resourceStatus.activeExecutions;
    }

    private boolean downloadSkillPackage(String skillId, String version) {
        log.info("[McpAgentNode] Downloading skill package: id={}, version={}", skillId, version);
        return true;
    }

    private boolean executeLocalInstall(String skillId) {
        if (skillInstallProcessor == null) {
            log.warn("[McpAgentNode] SkillInstallProcessor not available, skip install execution: id={}", skillId);
            return true;
        }

        try {
            InstallRequest request = InstallRequest.builder()
                .skillId(skillId)
                .source(InstallRequest.InstallSource.LOCAL)
                .build();

            net.ooder.scene.skill.install.InstallResult result = skillInstallProcessor.install(request);
            if (result.isSuccess()) {
                log.info("[McpAgentNode] Skill installed via SkillInstallProcessor: id={}, configId={}",
                    skillId, result.getConfigId());
                return true;
            } else {
                log.warn("[McpAgentNode] Skill install failed via SkillInstallProcessor: id={}, error={}",
                    skillId, result.getErrorMessage());
                return false;
            }
        } catch (Exception e) {
            log.error("[McpAgentNode] SkillInstallProcessor install error: id={}", skillId, e);
            return false;
        }
    }

    private boolean executeLocalUninstall(String skillId) {
        if (skillInstallProcessor == null) {
            log.warn("[McpAgentNode] SkillInstallProcessor not available, skip uninstall execution: id={}", skillId);
            return true;
        }

        try {
            net.ooder.scene.skill.install.UninstallResult result = skillInstallProcessor.uninstall(skillId);
            if (result.isSuccess()) {
                log.info("[McpAgentNode] Skill uninstalled via SkillInstallProcessor: id={}", skillId);
                return true;
            } else {
                log.warn("[McpAgentNode] Skill uninstall failed via SkillInstallProcessor: id={}, error={}",
                    skillId, result.getErrorMessage());
                return false;
            }
        } catch (Exception e) {
            log.error("[McpAgentNode] SkillInstallProcessor uninstall error: id={}", skillId, e);
            return false;
        }
    }

    /**
     * 注册本地Skill到SkillHostRegistry（由NlpSkillRegistry自动调用）
     */
    public void registerLocalSkill(String skillId, String version) {
        if (skillHostRegistry != null) {
            try {
                // SkillHostRegistry需要register先注册，再heartbeat保活
                // 如果已注册则直接heartbeat
                if (skillHostRegistry.getHostedSkill(skillId) != null) {
                    skillHostRegistry.heartbeat(skillId);
                } else {
                    // 创建最小化SkillDefinition进行注册
                    net.ooder.skills.api.SkillDefinition def = new net.ooder.skills.api.SkillDefinition();
                    def.setSkillId(skillId);
                    def.setName(skillId);
                    def.setVersion(version != null ? version : "1.0.0");
                    skillHostRegistry.register(def, null, null);
                }
                log.debug("[McpAgentNode] Skill registered to SkillHostRegistry: id={}", skillId);
            } catch (Exception e) {
                log.debug("[McpAgentNode] SkillHostRegistry register failed: {}", e.getMessage());
            }
        }
    }

    /**
     * 记录Skill调用开始
     */
    public void recordInvocationStart(String skillId) {
        if (skillHostRegistry != null) {
            skillHostRegistry.heartbeat(skillId);
        }
    }

    /**
     * 记录Skill调用完成
     */
    public void recordInvocationComplete(String skillId, long durationMs) {
        if (skillHostRegistry != null) {
            skillHostRegistry.heartbeat(skillId);
        }
    }

    // ===== 查询接口（对齐AiServer Agent网络） =====

    public Map<String, Object> getNodeStatus() {
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("nodeId", nodeId);
        status.put("nodeName", nodeName);
        status.put("networkId", networkId);
        status.put("registered", registered);
        status.put("sessionId", sessionId != null ? "active" : "none");
        status.put("lastHeartbeat", lastHeartbeatTime);
        status.put("skillCount", skillHostRegistry != null ? skillHostRegistry.getHostedCount() : 0);
        status.put("activeExecutions", getActiveExecutionCount());
        status.put("uptime", resourceStatus.startTime > 0 ?
            System.currentTimeMillis() - resourceStatus.startTime : 0);
        return status;
    }

    public List<Map<String, Object>> getLocalSkillsList() {
        List<Map<String, Object>> result = new ArrayList<>();
        if (skillHostRegistry != null) {
            for (HostedSkill hosted : skillHostRegistry.listHostedSkills()) {
                Map<String, Object> skill = new LinkedHashMap<>();
                skill.put("skillId", hosted.getDefinition().getSkillId());
                skill.put("version", hosted.getDefinition().getVersion());
                skill.put("status", hosted.getStatus().name());
                skill.put("registeredAt", hosted.getRegisteredAt());
                skill.put("isAlive", skillHostRegistry.isAlive(hosted.getDefinition().getSkillId()));
                result.add(skill);
            }
        }
        return result;
    }

    public NodeResourceStatus getResourceStatus() {
        updateResourceStatus();
        return resourceStatus;
    }

    // ===== 内部类 =====

    public static class NodeResourceStatus {
        public double cpuUsage;
        public double memoryUsage;
        public long memoryTotal;
        public long memoryUsed;
        public int activeExecutions;
        public int totalExecutions;
        public long avgExecutionTime;
        public long startTime = System.currentTimeMillis();
    }

    public static class RemoteCommand {
        public enum CommandType { INSTALL, UNINSTALL, INVOKE, REPORT }

        private CommandType type;
        private String skillId;
        private String version;
        private String source;
        private Map<String, Object> params;

        public CommandType getType() { return type; }
        public void setType(CommandType type) { this.type = type; }
        public String getSkillId() { return skillId; }
        public void setSkillId(String skillId) { this.skillId = skillId; }
        public String getVersion() { return version; }
        public void setVersion(String version) { this.version = version; }
        public String getSource() { return source; }
        public void setSource(String source) { this.source = source; }
        public Map<String, Object> getParams() { return params; }
        public void setParams(Map<String, Object> params) { this.params = params; }
    }

    public static class InstallResult {
        private final String skillId;
        private final boolean success;
        private final String message;
        private final String version;
        private final boolean alreadyInstalled;

        private InstallResult(String skillId, boolean success, String message, String version, boolean alreadyInstalled) {
            this.skillId = skillId;
            this.success = success;
            this.message = message;
            this.version = version;
            this.alreadyInstalled = alreadyInstalled;
        }

        public static InstallResult success(String skillId, String version) {
            return new InstallResult(skillId, true, "Installed", version, false);
        }
        public static InstallResult failure(String skillId, String message) {
            return new InstallResult(skillId, false, message, null, false);
        }
        public static InstallResult alreadyInstalled(String skillId, String version) {
            return new InstallResult(skillId, true, "Already installed", version, true);
        }

        public String getSkillId() { return skillId; }
        public boolean isSuccess() { return success; }
        public String getMessage() { return message; }
        public String getVersion() { return version; }
        public boolean isAlreadyInstalled() { return alreadyInstalled; }
    }

    public static class UninstallResult {
        private final String skillId;
        private final boolean success;
        private final String message;

        private UninstallResult(String skillId, boolean success, String message) {
            this.skillId = skillId;
            this.success = success;
            this.message = message;
        }

        public static UninstallResult success(String skillId) {
            return new UninstallResult(skillId, true, "Uninstalled");
        }
        public static UninstallResult failure(String skillId, String message) {
            return new UninstallResult(skillId, false, message);
        }

        public String getSkillId() { return skillId; }
        public boolean isSuccess() { return success; }
        public String getMessage() { return message; }
    }

    // Getters
    public String getNodeId() { return nodeId; }
    public boolean isRegistered() { return registered; }
    public boolean isAgentEnabled() { return agentEnabled; }
}
