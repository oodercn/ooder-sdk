package net.ooder.scene.skill.tool.builtin;

import net.ooder.scene.flow.SkillFlowEngine;
import net.ooder.scene.skill.tool.Tool;
import net.ooder.scene.skill.tool.ToolContext;
import net.ooder.scene.skill.tool.ToolResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

/**
 * RouteTo工具 — LLM_AGENT节点专用，LLM通过Function Calling调用此工具指定流程路由
 *
 * <p>使用场景：</p>
 * <ul>
 *   <li>LLM_AGENT节点中，LLM完成分析后调用routeTo指定下一个活动</li>
 *   <li>LLM根据当前流程状态和可用路径，选择最合适的路由目标</li>
 *   <li>路由目标必须是当前活动的出边所指向的活动ID</li>
 * </ul>
 *
 * <p>调用流程：</p>
 * <pre>
 * LLM分析 → Function Calling调用routeTo(activityId="xxx") →
 *   SkillFlowEngine.resumeActivity → RouteToEngine.resolveRoute → 推进到指定活动
 * </pre>
 */
public class RouteToTool implements Tool {

    private static final Logger log = LoggerFactory.getLogger(RouteToTool.class);

    private static final String ID = "route_to";
    private static final String NAME = "routeTo";
    private static final String DESCRIPTION =
        "流程路由工具。在流程编排中，指定流程应该推进到哪个活动节点。" +
        "你必须根据当前流程状态和可用路径，选择最合适的路由目标。" +
        "可用的路由目标已在上下文中的_availableRoutes字段中列出。" +
        "调用此工具后，流程将自动推进到指定的活动。";

    private final SkillFlowEngine skillFlowEngine;

    public RouteToTool(SkillFlowEngine skillFlowEngine) {
        this.skillFlowEngine = skillFlowEngine;
    }

    @Override
    public String getId() {
        return ID;
    }

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public String getDescription() {
        return DESCRIPTION;
    }

    @Override
    public String getCategory() {
        return "flow-routing";
    }

    @Override
    public List<String> getTags() {
        return Arrays.asList("routing", "flow", "process", "navigation");
    }

    @Override
    public Map<String, Object> getParameters() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");

        Map<String, Object> properties = new LinkedHashMap<>();

        Map<String, Object> activityIdProp = new LinkedHashMap<>();
        activityIdProp.put("type", "string");
        activityIdProp.put("description", "目标活动ID。必须是当前活动出边指向的有效活动ID，可从_availableRoutes中获取。");
        properties.put("activityId", activityIdProp);

        Map<String, Object> reasonProp = new LinkedHashMap<>();
        reasonProp.put("type", "string");
        reasonProp.put("description", "选择此路由的原因说明");
        properties.put("reason", reasonProp);

        Map<String, Object> transitionIdProp = new LinkedHashMap<>();
        transitionIdProp.put("type", "string");
        transitionIdProp.put("description", "转换ID（可选，如果已知）");
        properties.put("transitionId", transitionIdProp);

        schema.put("properties", properties);
        schema.put("required", Collections.singletonList("activityId"));

        return schema;
    }

    @Override
    public ToolResult execute(Map<String, Object> parameters, ToolContext context) {
        String targetActivityId = (String) parameters.get("activityId");
        String reason = (String) parameters.get("reason");
        String transitionId = (String) parameters.get("transitionId");

        if (targetActivityId == null || targetActivityId.isEmpty()) {
            return ToolResult.error("Missing required parameter: activityId");
        }

        try {
            // 从ToolContext获取流程实例ID
            String instanceId = context.getAttribute("_processInstanceId");
            if (instanceId == null) {
                // 降级：尝试从attributes获取
                Map<String, Object> attrs = context.getAttributes();
                instanceId = attrs != null ? (String) attrs.get("processInstanceId") : null;
            }

            if (instanceId == null || skillFlowEngine == null) {
                // 无法获取流程实例，将routeTo目标写入context供后续消费
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("success", true);
                result.put("activityId", targetActivityId);
                result.put("reason", reason);
                result.put("message", "RouteTo target recorded: " + targetActivityId +
                    (reason != null ? " (reason: " + reason + ")" : ""));
                result.put("mode", "context_write");
                // 写入context供RouteToEngine消费
                context.setAttribute("_routeToActivityId", targetActivityId);
                if (transitionId != null) {
                    context.setAttribute("_routeToTransitionId", transitionId);
                }
                log.info("[RouteToTool] RouteTo target written to context (no engine): target={}, reason={}",
                    targetActivityId, reason);
                return ToolResult.success(result);
            }

            // 有流程实例 → 通过resumeActivity推进
            Map<String, Object> resumeInput = new HashMap<>();
            resumeInput.put("_routeToActivityId", targetActivityId);
            if (transitionId != null) {
                resumeInput.put("_routeToTransitionId", transitionId);
            }
            resumeInput.put("_routeToReason", reason);

            boolean resumed = skillFlowEngine.resumeActivity(instanceId, resumeInput);

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("success", resumed);
            result.put("activityId", targetActivityId);
            result.put("reason", reason);
            result.put("message", resumed ?
                "流程已路由到: " + targetActivityId + (reason != null ? " (原因: " + reason + ")" : "") :
                "流程路由失败，流程实例可能未暂停");
            result.put("mode", "engine_resume");

            if (resumed) {
                log.info("[RouteToTool] RouteTo successful: instance={}, target={}, reason={}",
                    instanceId, targetActivityId, reason);
            } else {
                log.warn("[RouteToTool] RouteTo failed: instance={}, target={}", instanceId, targetActivityId);
            }

            return ToolResult.success(result);

        } catch (Exception e) {
            log.error("[RouteToTool] RouteTo execution error: target={}, error={}", targetActivityId, e.getMessage(), e);
            return ToolResult.error("RouteTo execution failed: " + e.getMessage());
        }
    }
}
