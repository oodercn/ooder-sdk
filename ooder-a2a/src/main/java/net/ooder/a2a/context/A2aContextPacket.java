package net.ooder.a2a.context;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;

import java.util.Map;

/**
 * ★ 2026-11-14（全局感知）：A2A 可选上下文包（{@code parameters.contextPacket}）的执行端渲染。
 *
 * <p><b>为什么放在 L2</b>：{@code contextPacket} 是 A2A 任务参数的一部分，发送端（Studio/SuperAgent）
 * 与执行端（AgentService/业务执行体）都必须能读同一份格式。放在这里可以避免执行端反向依赖
 * Studio 的 superagent 包，也避免每个 Handler 各写一套解析。</p>
 *
 * <p><b>边界</b>：只认稳定键（identity/project/task/constraints）；未知字段忽略。
 * 解析失败返回空串，绝不影响任务主链。</p>
 */
public final class A2aContextPacket {

    /** A2A 参数名。 */
    public static final String PARAM = "contextPacket";

    /** ChatContext 变量名：执行端放入后，PromptEngine 会自动追加本块。 */
    public static final String CONTEXT_VARIABLE = "_globalContextPacket";

    private A2aContextPacket() {
    }

    /**
     * 从 A2A 载荷中取上下文包 JSON。
     *
     * <p>兼容三种形态：扁平 {@code payload.contextPacket}、{@code payload.parameters.contextPacket}、
     * {@code payload.params.contextPacket}（A2ARequest 信封）。</p>
     *
     * @return JSON 文本；不存在返回 null
     */
    @SuppressWarnings("unchecked")
    public static String extract(Map<String, Object> payload) {
        if (payload == null || payload.isEmpty()) {
            return null;
        }
        Object v = payload.get(PARAM);
        if (v == null) {
            Object params = payload.get("parameters");
            if (params instanceof Map) {
                v = ((Map<String, Object>) params).get(PARAM);
            }
        }
        if (v == null) {
            Object params = payload.get("params");
            if (params instanceof Map) {
                v = ((Map<String, Object>) params).get(PARAM);
            }
        }
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }

    /**
     * 把上下文包渲染成系统提示词块（Worker 投影）。
     *
     * @param json 上下文包 JSON（可为 null）
     * @return 可直接追加到 systemPrompt 的文本；空包返回空串
     */
    public static String promptText(String json) {
        if (json == null || json.trim().isEmpty()) {
            return "";
        }
        try {
            JSONObject o = JSON.parseObject(json);
            if (o == null) {
                return "";
            }
            StringBuilder sb = new StringBuilder("【全局上下文（SuperAgent 事实包）】");
            JSONObject identity = o.getJSONObject("identity");
            if (identity != null) {
                sb.append("\n- 租户/用户: ").append(safe(identity.getString("tenant")))
                        .append(" / ").append(safe(identity.getString("user")));
                if (!safe(identity.getString("entryProfile")).isEmpty()) {
                    sb.append(" | 入口: ").append(identity.getString("entryProfile"));
                }
            }
            JSONObject project = o.getJSONObject("project");
            if (project != null && !project.isEmpty()) {
                sb.append("\n- 项目: ").append(safe(project.getString("projectKey")))
                        .append(" | ").append(safe(project.getString("status")));
                if (project.get("progress") != null) {
                    sb.append(" | ").append(project.get("progress")).append('%');
                }
                if (project.get("openTasks") != null) {
                    sb.append(" | 未完成 ").append(project.get("openTasks"));
                }
                if (!safe(project.getString("summary")).isEmpty()) {
                    sb.append(" | ").append(project.getString("summary"));
                }
            }
            JSONObject task = o.getJSONObject("task");
            if (task != null && !task.isEmpty()) {
                sb.append("\n- 本次任务: ").append(safe(task.getString("taskId")))
                        .append(" | 执行体 ").append(safe(task.getString("agentId")))
                        .append(" | 节点 ").append(safe(task.getString("nodeId")))
                        .append(" | 状态 ").append(safe(task.getString("state")));
            }
            JSONObject constraints = o.getJSONObject("constraints");
            if (constraints != null && !constraints.isEmpty()) {
                sb.append("\n- 约束: timeoutMs=").append(safe(constraints.getString("timeoutMs")))
                        .append(", deliveryTimeoutMs=").append(safe(constraints.getString("deliveryTimeoutMs")));
            }
            sb.append("\n（以上只用于保持与项目一致；不得修改项目状态，缺信息就问。）");
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** 把上下文块追加到现有 systemPrompt（空则直接返回块）。 */
    public static String appendToSystemPrompt(String systemPrompt, String packetJson) {
        String block = promptText(packetJson);
        if (block.isEmpty()) {
            return systemPrompt;
        }
        if (systemPrompt == null || systemPrompt.trim().isEmpty()) {
            return block;
        }
        return systemPrompt.trim() + "\n\n" + block;
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }
}
