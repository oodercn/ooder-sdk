package net.ooder.scene.collaboration;

import net.ooder.scene.collaboration.UnifiedCollaborationService.AssigneeInfo;
import net.ooder.scene.collaboration.UnifiedCollaborationService.DelegateStrategy;
import net.ooder.scene.collaboration.UnifiedCollaborationService.PerformerType;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.expression.FlowExpressionEvaluator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 统一办理人配置 — 多机多人多LLM协同方案的配置层
 *
 * <p>从 {@link ActivityDefinition#getConfig()} 中提取协同相关字段，转换为
 * {@link UnifiedCollaborationService} 能消费的 {@link AssigneeInfo} 格式。</p>
 *
 * <h3>设计原则：</h3>
 * <ul>
 *   <li>POJO 模式，无状态，线程安全（不可变）</li>
 *   <li>不依赖 ooder-pro 的 AgentConfigDTO（避免循环依赖），直接从 Map 提取字段</li>
 *   <li>兼容旧配置：未配置协同字段时返回默认 USER 办理人</li>
 *   <li>字段对齐 AgentConfigDTO 的 8 个协同字段：agentEndpoint/protocol/auth/
 *       delegateStrategy/performerList/candidateUsers/candidateGroups/sla</li>
 * </ul>
 *
 * <h3>配置结构示例（ActivityDefinition.config 中的协同字段）：</h3>
 * <pre>
 * {
 *   "performerList": [
 *     {"performerType": "USER",  "performerId": "u001", "performerName": "张三"},
 *     {"performerType": "AGENT", "performerId": "a001", "performerName": "代码评审Agent", "endpoint": "http://agent-1:8080"},
 *     {"performerType": "LLM",   "performerId": "gpt4", "performerName": "GPT-4 模型"}
 *   ],
 *   "delegateStrategy": "SIGN_OFF",
 *   "candidateUsers": ["u001", "u002"],
 *   "candidateGroups": ["reviewers"],
 *   "agentEndpoint": "http://agent-cluster:8080",
 *   "protocol": "HTTP_REST",
 *   "auth": {"type": "bearer", "token": "xxx"},
 *   "sla": {"deadline": "24h", "escalation": "manager"}
 * }
 * </pre>
 *
 * @author SE Team
 * @version 1.0.0
 * @since 多机多人协同方案 v1.1 (P2 阶段)
 */
public class UnifiedPerformerConfig {

    private static final Logger log = LoggerFactory.getLogger(UnifiedPerformerConfig.class);

    // ===== 协同字段（从 ActivityDefinition.config 提取） =====

    /** 办理人列表（多办理人协同场景） */
    private final List<Map<String, Object>> performerList;

    /** 协同策略：SINGLE | SIGN_OFF | OR_SIGN | SEQUENTIAL | CANDIDATE_POOL */
    private final String delegateStrategy;

    /** 候选用户列表（CANDIDATE_POOL 场景） */
    private final List<String> candidateUsers;

    /** 候选组列表（CANDIDATE_POOL 场景） */
    private final List<String> candidateGroups;

    /** 远程 Agent 默认端点 */
    private final String agentEndpoint;

    /** 通讯协议：LOCAL | HTTP_REST | A2A | MCP_STDIO | MCP_SSE | LLM_API */
    private final String protocol;

    /** 认证配置 */
    private final Map<String, Object> auth;

    /** SLA 配置 */
    private final Map<String, Object> sla;

    /** 原始配置（保留完整上下文） */
    private final Map<String, Object> rawConfig;

    // ===== 私有构造器 =====

    private UnifiedPerformerConfig(List<Map<String, Object>> performerList,
                                   String delegateStrategy,
                                   List<String> candidateUsers,
                                   List<String> candidateGroups,
                                   String agentEndpoint,
                                   String protocol,
                                   Map<String, Object> auth,
                                   Map<String, Object> sla,
                                   Map<String, Object> rawConfig) {
        this.performerList = performerList != null ? performerList : Collections.emptyList();
        this.delegateStrategy = delegateStrategy != null ? delegateStrategy : "SINGLE";
        this.candidateUsers = candidateUsers != null ? candidateUsers : Collections.emptyList();
        this.candidateGroups = candidateGroups != null ? candidateGroups : Collections.emptyList();
        this.agentEndpoint = agentEndpoint;
        this.protocol = protocol != null ? protocol : "LOCAL";
        this.auth = auth != null ? auth : Collections.emptyMap();
        this.sla = sla != null ? sla : Collections.emptyMap();
        this.rawConfig = rawConfig != null ? rawConfig : Collections.emptyMap();
    }

    // ===== 静态工厂方法 =====

    /**
     * 从 ActivityDefinition 提取统一办理人配置
     *
     * @param actDef 活动定义
     * @return 配置对象（永不为 null，无协同字段时返回空配置）
     */
    public static UnifiedPerformerConfig fromActivityDefinition(ActivityDefinition actDef) {
        if (actDef == null || actDef.getConfig() == null) {
            return empty();
        }
        return fromConfig(actDef.getConfig());
    }

    /**
     * 从配置 Map 提取统一办理人配置
     *
     * @param config 配置 Map
     * @return 配置对象
     */
    @SuppressWarnings("unchecked")
    public static UnifiedPerformerConfig fromConfig(Map<String, Object> config) {
        if (config == null || config.isEmpty()) {
            return empty();
        }

        Object performerListObj = config.get("performerList");
        List<Map<String, Object>> performerList = null;
        if (performerListObj instanceof List) {
            List<?> raw = (List<?>) performerListObj;
            performerList = new ArrayList<>();
            for (Object item : raw) {
                if (item instanceof Map) {
                    performerList.add((Map<String, Object>) item);
                }
            }
        } else {
            performerList = new ArrayList<>();
        }

        // ★ 2026-11-08（流程权限窗口）：把设计器权限面板的 right.* 桥接为 performerList。
        //   面板写入的是 right.performer/right.performerExpression，v1 引擎原本只读
        //   performerList，二者没有桥接，导致“面板配了办理人、路由期却报未配置”。
        if (performerList.isEmpty()) {
            Map<String, Object> right = asMap(config.get("right"));
            Object expression = right != null && right.get("performerExpression") != null
                    ? right.get("performerExpression") : config.get("performerExpression");
            if (expression != null && !String.valueOf(expression).trim().isEmpty()) {
                Map<String, Object> entry = new HashMap<>();
                entry.put("performerType", "EXPRESSION");
                entry.put("expression", String.valueOf(expression).trim());
                performerList.add(entry);
            }
            Object performer = right != null && right.get("performer") != null
                    ? right.get("performer") : config.get("performer");
            if (performer != null && !String.valueOf(performer).trim().isEmpty()) {
                String text = String.valueOf(performer).trim();
                if (FlowExpressionEvaluator.looksLikeExpression(text)) {
                    Map<String, Object> entry = new HashMap<>();
                    entry.put("performerType", "EXPRESSION");
                    entry.put("expression", text);
                    performerList.add(entry);
                } else {
                    String type = right != null && right.get("performerType") != null
                            ? String.valueOf(right.get("performerType")).trim()
                            : String.valueOf(config.getOrDefault("performerType", "USER")).trim();
                    for (String id : text.split(",")) {
                        if (id.trim().isEmpty()) {
                            continue;
                        }
                        Map<String, Object> entry = new HashMap<>();
                        entry.put("performerType", type.isEmpty() ? "USER" : type);
                        entry.put("performerId", id.trim());
                        performerList.add(entry);
                    }
                }
            }
        }

        // ★ P0(2026-11-11)：候选角色/候选组同样要进路由期候选。
        //   原先只桥接 right.performer / performerExpression，只配 candidateRoles 的人工节点
        //   在路由期没有任何办理人 ⇒ BPM 无 RT_ACTIVITY_PERSON 行、待办不可见。
        //   这里转成 ROLE/GROUP 型条目，由 RemoteWorkflowBridge#resolvePersons 经 org-server 展开；
        //   展开为空时上层 fail-closed（整条活动不创建）。
        if (performerList.isEmpty()) {
            Map<String, Object> right = asMap(config.get("right"));
            List<String> roles = asStringList(right != null && right.get("candidateRoles") != null
                    ? right.get("candidateRoles") : config.get("candidateRoles"));
            for (String role : roles) {
                if (role == null || role.trim().isEmpty()) {
                    continue;
                }
                Map<String, Object> entry = new HashMap<>();
                entry.put("performerType", "ROLE");
                entry.put("performerId", role.trim());
                performerList.add(entry);
            }
            List<String> groups = asStringList(right != null && right.get("candidateGroups") != null
                    ? right.get("candidateGroups") : config.get("candidateGroups"));
            for (String group : groups) {
                if (group == null || group.trim().isEmpty()) {
                    continue;
                }
                Map<String, Object> entry = new HashMap<>();
                entry.put("performerType", "GROUP");
                entry.put("performerId", group.trim());
                performerList.add(entry);
            }
        }

        String delegateStrategy = asString(config.get("delegateStrategy"));
        List<String> candidateUsers = asStringList(config.get("candidateUsers"));
        List<String> candidateGroups = asStringList(config.get("candidateGroups"));
        String agentEndpoint = asString(config.get("agentEndpoint"));
        String protocol = asString(config.get("protocol"));

        Map<String, Object> auth = asMap(config.get("auth"));
        Map<String, Object> sla = asMap(config.get("sla"));

        if (performerList != null && !performerList.isEmpty()) {
            log.debug("[UnifiedPerformerConfig] Loaded: performers={}, strategy={}, protocol={}",
                performerList.size(), delegateStrategy, protocol);
        }

        return new UnifiedPerformerConfig(performerList, delegateStrategy,
            candidateUsers, candidateGroups, agentEndpoint, protocol,
            auth, sla, config);
    }

    /**
     * 空配置（回退到默认 USER 办理人）
     */
    public static UnifiedPerformerConfig empty() {
        return new UnifiedPerformerConfig(null, "SINGLE", null, null,
            null, "LOCAL", null, null, null);
    }

    // ===== 转换方法 =====

    /**
     * 转换为 AssigneeInfo 列表（供 UnifiedCollaborationService 消费）
     *
     * <p>每个 performer 条目转换为独立的 AssigneeInfo，继承全局 endpoint/protocol 配置
     * （条目级配置优先于全局配置）。</p>
     *
     * @return AssigneeInfo 列表（空列表表示无配置）
     */
    public List<AssigneeInfo> toAssigneeList() {
        if (performerList.isEmpty()) {
            return Collections.emptyList();
        }

        List<AssigneeInfo> result = new ArrayList<>(performerList.size());
        for (Map<String, Object> performer : performerList) {
            result.add(toAssigneeInfo(performer));
        }
        return result;
    }

    /**
     * 转换为单个 AssigneeInfo（取第一个办理人，适用于 SINGLE 策略）
     *
     * @param fallbackUserId 办理人为空时的回退用户ID
     * @return AssigneeInfo
     */
    public AssigneeInfo toAssigneeInfo(String fallbackUserId) {
        if (performerList.isEmpty()) {
            return AssigneeInfo.user(fallbackUserId, fallbackUserId);
        }
        return toAssigneeInfo(performerList.get(0));
    }

    /**
     * 将单个 performer Map 转换为 AssigneeInfo
     */
    @SuppressWarnings("unchecked")
    private AssigneeInfo toAssigneeInfo(Map<String, Object> performer) {
        String typeStr = asString(performer.get("performerType"));
        PerformerType type = PerformerType.fromCode(typeStr);

        String performerId = asString(performer.get("performerId"));
        String performerName = asString(performer.get("performerName"));

        // 条目级 endpoint/protocol 优先于全局
        String endpoint = asString(performer.get("endpoint"));
        if (endpoint == null) {
            endpoint = this.agentEndpoint;
        }
        String protocol = asString(performer.get("protocol"));
        if (protocol == null) {
            protocol = this.protocol;
        }

        // 附加 config（包含 auth/sla 等上下文）
        Map<String, Object> config = new HashMap<>();
        if (performer.containsKey("config") && performer.get("config") instanceof Map) {
            config.putAll((Map<String, Object>) performer.get("config"));
        }
        if (!this.auth.isEmpty()) {
            config.put("auth", this.auth);
        }
        if (!this.sla.isEmpty()) {
            config.put("sla", this.sla);
        }

        return new AssigneeInfo(type, performerId, performerName, endpoint, protocol, config);
    }

    // ===== Getter 方法 =====

    public List<Map<String, Object>> getPerformerList() {
        return performerList;
    }

    public String getDelegateStrategy() {
        return delegateStrategy;
    }

    public DelegateStrategy getDelegateStrategyEnum() {
        return DelegateStrategy.fromCode(delegateStrategy);
    }

    public List<String> getCandidateUsers() {
        return candidateUsers;
    }

    public List<String> getCandidateGroups() {
        return candidateGroups;
    }

    public String getAgentEndpoint() {
        return agentEndpoint;
    }

    public String getProtocol() {
        return protocol;
    }

    public Map<String, Object> getAuth() {
        return auth;
    }

    public Map<String, Object> getSla() {
        return sla;
    }

    public Map<String, Object> getRawConfig() {
        return rawConfig;
    }

    /** 是否配置了多办理人 */
    public boolean hasMultiPerformers() {
        return performerList.size() > 1;
    }

    /** 是否为空配置 */
    public boolean isEmpty() {
        return performerList.isEmpty();
    }

    // ===== 类型转换工具 =====

    private static String asString(Object obj) {
        if (obj == null) return null;
        return String.valueOf(obj);
    }

    @SuppressWarnings("unchecked")
    private static List<String> asStringList(Object obj) {
        // ★ 2026-11-14：null 必须返回空表 —— 原实现返回 null，调用方直接 for-each
        //   ⇒ 未配置 candidateRoles/candidateGroups 的活动在路由期抛
        //   NullPointerException("Cannot invoke List.iterator() because roles is null")，
        //   导致 RouteToEngine 远程路由同步失败、BpmTodoSync 办理人域提取被跳过（待办不可见）。
        if (obj == null) return Collections.emptyList();
        if (obj instanceof List) {
            List<?> raw = (List<?>) obj;
            List<String> result = new ArrayList<>(raw.size());
            for (Object item : raw) {
                if (item != null) {
                    result.add(String.valueOf(item));
                }
            }
            return result;
        }
        // 兼容设计器把候选角色/组写成逗号分隔字符串的存量定义。
        String text = String.valueOf(obj).trim();
        if (text.isEmpty()) return Collections.emptyList();
        List<String> result = new ArrayList<>();
        for (String part : text.split(",")) {
            if (!part.trim().isEmpty()) {
                result.add(part.trim());
            }
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object obj) {
        if (obj == null) return null;
        if (obj instanceof Map) {
            return (Map<String, Object>) obj;
        }
        return null;
    }
}
