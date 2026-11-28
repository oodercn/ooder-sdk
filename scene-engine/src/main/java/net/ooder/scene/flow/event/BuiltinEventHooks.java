package net.ooder.scene.flow.event;

/**
 * 内置钩子实现集合 — 常用事件场景的预定义钩子
 */
public final class BuiltinEventHooks {

    private BuiltinEventHooks() {}

    /**
     * 编译完成钩子 — compile_completed事件
     *
     * <p>匹配条件：success == true</p>
     * <p>超时策略：SKIP（编译超时跳过部署）</p>
     */
    public static AgentEventHook compileCompleted() {
        return new AgentEventHook() {
            @Override
            public AgentEventDecision onEvent(AgentEventContext ctx, java.util.Map<String, Object> eventData) {
                Object success = eventData.get("success");
                if (Boolean.TRUE.equals(success)) {
                    java.util.Map<String, Object> updates = ctx.getConfig().mapToContext(eventData);
                    updates.put("compileSuccess", true);
                    return AgentEventDecision.resume(updates);
                }
                // 编译失败
                java.util.Map<String, Object> errorData = new java.util.HashMap<>();
                errorData.put("compileSuccess", false);
                errorData.put("errorList", eventData.get("errorList"));
                return AgentEventDecision.resume(errorData);
            }
        };
    }

    /**
     * 组件生成完成钩子 — component_generated事件
     *
     * <p>匹配条件：无（所有组件生成事件都接受）</p>
     * <p>数据映射：componentPath → generatedComponentPath</p>
     */
    public static AgentEventHook componentGenerated() {
        return new AgentEventHook() {
            @Override
            public AgentEventDecision onEvent(AgentEventContext ctx, java.util.Map<String, Object> eventData) {
                java.util.Map<String, Object> updates = ctx.getConfig().mapToContext(eventData);
                updates.put("componentGenerated", true);
                return AgentEventDecision.resume(updates);
            }
        };
    }

    /**
     * 部署就绪钩子 — deploy_ready事件
     *
     * <p>等待部署就绪信号，超时则SKIP</p>
     */
    public static AgentEventHook deployReady() {
        return new AgentEventHook() {
            @Override
            public AgentEventDecision onTimeout(AgentEventContext ctx) {
                return AgentEventDecision.skip("部署未就绪，跳过部署步骤"); // ★ Loop#21: 英文消息中文化
            }
        };
    }

    /**
     * 测试结果钩子 — harness_test_passed/failed事件
     *
     * <p>根据测试结果决定流程走向：</p>
     * <ul>
     *   <li>passed → RESUME</li>
     *   <li>failed → RESUME（携带失败信息，由后续LLM_AGENT决策）</li>
     * </ul>
     */
    public static AgentEventHook harnessTestResult() {
        return new AgentEventHook() {
            @Override
            public AgentEventDecision onEvent(AgentEventContext ctx, java.util.Map<String, Object> eventData) {
                java.util.Map<String, Object> updates = ctx.getConfig().mapToContext(eventData);
                Object passed = eventData.get("passed");
                updates.put("testPassed", Boolean.TRUE.equals(passed));
                updates.put("testResults", eventData.get("results"));
                return AgentEventDecision.resume(updates);
            }
        };
    }

    /**
     * 数据Schema变更钩子 — data_schema_changed事件
     *
     * <p>Schema变更时触发下游Agent重新生成持久层代码</p>
     */
    public static AgentEventHook dataSchemaChanged() {
        return new AgentEventHook() {
            @Override
            public AgentEventDecision onEvent(AgentEventContext ctx, java.util.Map<String, Object> eventData) {
                java.util.Map<String, Object> updates = ctx.getConfig().mapToContext(eventData);
                updates.put("schemaChanged", true);
                updates.put("schemaChanges", eventData.get("changes"));
                return AgentEventDecision.resume(updates);
            }
        };
    }
}
