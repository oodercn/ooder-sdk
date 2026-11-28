package net.ooder.scene.flow.internal;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;

/**
 * A2A 上下文包在场景内核侧的本地渲染工具。
 *
 * <p>只保留场景内核真正需要的稳定键与渲染逻辑，避免内核直接 import
 * {@code net.ooder.a2a.context.A2aContextPacket}。</p>
 */
public final class A2aContextSupport {

    /** A2A 参数名。 */
    public static final String PARAM = "contextPacket";

    /** ChatContext 变量名。 */
    public static final String CONTEXT_VARIABLE = "_globalContextPacket";

    private A2aContextSupport() {
    }

    /**
     * 把上下文包渲染成系统提示词块。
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
