package net.ooder.scene.step;

import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.sdk.nlp.pipeline.NlpPipelineStep;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import net.ooder.sdk.llm.tool.impl.ExtensionPointRegistry;

/**
 * Skills 调用步骤：在 NlpPipeline 中接入 SkillRegistry，让 Skills 真正参与 NLP loop。
 *
 * <p>执行顺序：在 entity_resolution(22) 与 module_decomposition(25) 之间，
 * 即能力推断已就绪、模块分解尚未开始时调用，让 Skill 提供领域知识。</p>
 *
 * <p>设计：scene-engine 不强依赖 agent-sdk/skills-framework（避免循环依赖），
 * 通过反射调用 SkillRegistry，运行时由 ooder-pro 注入实例。</p>
 */
public class SkillExecutionStep implements NlpPipelineStep {

    private static final Logger log = LoggerFactory.getLogger(SkillExecutionStep.class);
    private static final String SKILL_REGISTRY_FQCN = "net.ooder.skills.api.SkillRegistry";
    public static final String CTX_KEY_SKILL_REGISTRY = "skillRegistry";
    public static final String META_KEY_SKILL_RESULTS = "_skillExecutionResults";

    @Override
    public String getStepName() {
        return "skill_execution";
    }

    @Override
    public int getOrder() {
        return 23;
    }

    @Override
    public boolean isEnabled(PipelineContext context) {
        // 有 _agentRouteResult 时启用（路由产物含 capabilities）
        // 或有 sceneGroupId 时也启用（可从 SkillRegistry 直接查询场景绑定的 Skill）
        return context != null
            && (context.getExtension("_agentRouteResult") != null
                || context.getSceneGroupId() != null);
    }

    @Override
    public PipelineResult execute(PipelineContext context, PipelineResult previousResult) {
        if (previousResult == null) previousResult = PipelineResult.success();

        Object skillRegistry = resolveSkillRegistry(context);
        if (skillRegistry == null) {
            log.debug("[SkillExecutionStep] SkillRegistry 不可用，跳过");
            return previousResult;
        }

        Object routeResult = context.getExtension("_agentRouteResult");
        String sceneGroupId = context.getSceneGroupId();

        // ★ 收集 capabilities：优先从路由结果获取，否则从 SkillRegistry 直接查询
        java.util.List<String> capabilities = new java.util.ArrayList<>();
        if (routeResult != null) {
            try {
                Method getCapabilities = routeResult.getClass().getMethod("getInferredCapabilities");
                Object capsObj = getCapabilities.invoke(routeResult);
                if (capsObj instanceof java.util.List) {
                    @SuppressWarnings("unchecked")
                    java.util.List<String> routeCaps = (java.util.List<String>) capsObj;
                    capabilities.addAll(routeCaps);
                }
            } catch (Exception e) {
                log.debug("[SkillExecutionStep] 读取路由能力失败: {}", e.getMessage());
            }
        }

        // ★ 无路由结果时，使用默认能力列表让 SkillRegistry 查询
        if (capabilities.isEmpty() && sceneGroupId != null) {
            capabilities.add("nlp_design");
            log.debug("[SkillExecutionStep] 无路由结果，使用默认能力: nlp_design");
        }

        if (capabilities.isEmpty()) {
            return previousResult;
        }

        Map<String, Object> skillResults = new HashMap<>();

        // ★ 使用 SkillRegistry 已有的 API：getServicesByType(sceneId, skillType)
        // capability 映射为 skillType，sceneGroupId 映射为 sceneId
        Method getServicesByType = findMethodSafely(skillRegistry.getClass(),
            "getServicesByType", String.class, String.class);
        Method listDefinitions = findMethodSafely(skillRegistry.getClass(),
            "listDefinitions", String.class);

        for (String cap : capabilities) {
            if (cap == null) continue;
            try {
                // 优先按 skillType 查询
                if (getServicesByType != null) {
                    Object skills = getServicesByType.invoke(skillRegistry, sceneGroupId, cap);
                    if (skills != null && skills instanceof java.util.List && !((java.util.List<?>) skills).isEmpty()) {
                        skillResults.put(cap, skills);
                        log.debug("[SkillExecutionStep] 按类型查到 Skill: capability={}, count={}",
                            cap, ((java.util.List<?>) skills).size());
                        continue;
                    }
                }
                // 回退：按 sceneId 列出所有定义，匹配 capability
                if (listDefinitions != null) {
                    Object defs = listDefinitions.invoke(skillRegistry, sceneGroupId);
                    if (defs instanceof java.util.List) {
                        java.util.List<?> defList = (java.util.List<?>) defs;
                        if (!defList.isEmpty()) {
                            skillResults.put(cap + "_definitions", defList);
                            log.debug("[SkillExecutionStep] 按场景查到 Skill 定义: sceneGroupId={}, count={}",
                                sceneGroupId, defList.size());
                        }
                    }
                }
            } catch (Exception ex) {
                log.debug("[SkillExecutionStep] 查询能力对应Skill失败: capability={}, error={}", cap, ex.getMessage());
            }
        }

        if (!skillResults.isEmpty()) {
            previousResult.putExtension(META_KEY_SKILL_RESULTS, skillResults);
            // ★ 同时注入到 context.extensions，让下游 Step 可消费
            context.putExtension(META_KEY_SKILL_RESULTS, skillResults);
            log.info("[SkillExecutionStep] 命中 {} 个能力的 Skill, sceneGroupId={}",
                skillResults.size(), sceneGroupId);
        }

        return previousResult;
    }

    private Object resolveSkillRegistry(PipelineContext context) {
        // 优先从 context.skill 取
        if (context != null && context.getSkill() != null) {
            Object reg = context.getSkill().getSkillRegistry();
            if (reg != null && isSkillRegistry(reg)) return reg;
        }
        // 其次从 ExtensionPointRegistry 取
        try {
            Class<?> cls = Class.forName(SKILL_REGISTRY_FQCN);
            return ExtensionPointRegistry.getInstance().getFirstExtension(cls);
        } catch (ClassNotFoundException cnfe) {
            return null;
        } catch (Exception e) {
            log.debug("[SkillExecutionStep] 从 ExtensionPointRegistry 解析失败: {}", e.getMessage());
            return null;
        }
    }

    private boolean isSkillRegistry(Object obj) {
        try {
            Class<?> cls = Class.forName(SKILL_REGISTRY_FQCN);
            return cls.isInstance(obj);
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    private Method findMethodSafely(Class<?> cls, String name, Class<?>... params) {
        try {
            return cls.getMethod(name, params);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }
}
