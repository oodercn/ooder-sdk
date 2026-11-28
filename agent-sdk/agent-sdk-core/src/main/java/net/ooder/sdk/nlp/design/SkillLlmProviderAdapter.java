package net.ooder.sdk.nlp.design;

import java.lang.reflect.Method;

/**
 * Skill层 LlmProvider → SDK设计层 LlmProvider 的适配器
 *
 * <p>将 scene.skill.llm.LlmProvider 的3参数 complete(model, prompt, options)
 * 适配为 sdk.nlp.design.LlmProvider 的1参数 complete(prompt)。</p>
 *
 * <p>使用方式：
 * <pre>
 * net.ooder.scene.skill.llm.LlmProvider skillProvider = ...;
 * LlmProvider designProvider = SkillLlmProviderAdapter.adapt(skillProvider);
 * </pre>
 * </p>
 */
public class SkillLlmProviderAdapter implements LlmProvider {

    private static final String DEFAULT_MODEL = "default";

    private final Object skillProvider;
    private final String defaultModel;
    private volatile Method cachedMethod;  // 缓存反射方法，避免每次调用都查找
    private final Object lock = new Object();

    private SkillLlmProviderAdapter(Object skillProvider, String defaultModel) {
        if (skillProvider == null) {
            throw new IllegalArgumentException("skillProvider must not be null");
        }
        this.skillProvider = skillProvider;
        this.defaultModel = defaultModel != null ? defaultModel : DEFAULT_MODEL;
    }

    /**
     * 适配 Skill层 LlmProvider 为 SDK设计层 LlmProvider
     *
     * @param skillProvider scene.skill.llm.LlmProvider 实例
     * @return 适配后的 LlmProvider
     */
    public static LlmProvider adapt(Object skillProvider) {
        return adapt(skillProvider, null);
    }

    /**
     * 适配 Skill层 LlmProvider 为 SDK设计层 LlmProvider
     *
     * @param skillProvider scene.skill.llm.LlmProvider 实例
     * @param defaultModel 默认模型名称
     * @return 适配后的 LlmProvider
     */
    public static LlmProvider adapt(Object skillProvider, String defaultModel) {
        if (skillProvider instanceof LlmProvider) {
            return (LlmProvider) skillProvider;
        }
        return new SkillLlmProviderAdapter(skillProvider, defaultModel);
    }

    @Override
    public String complete(String prompt) {
        try {
            Method method = resolveMethod();
            if (method.getParameterCount() == 3) {
                return (String) method.invoke(skillProvider, defaultModel, prompt, null);
            } else {
                return (String) method.invoke(skillProvider, defaultModel, prompt);
            }
        } catch (Exception e) {
            throw new RuntimeException("Failed to invoke LlmProvider.complete(model, prompt[, options]) on "
                + skillProvider.getClass().getName() + " with model=" + defaultModel + ": " + e.getMessage(), e);
        }
    }

    /**
     * 解析并缓存反射方法
     */
    private Method resolveMethod() throws NoSuchMethodException {
        if (cachedMethod != null) return cachedMethod;
        synchronized (lock) {
            if (cachedMethod != null) return cachedMethod;
            // 优先尝试3参数版本 complete(model, prompt, options)
            try {
                Method m = skillProvider.getClass()
                    .getMethod("complete", String.class, String.class, java.util.Map.class);
                cachedMethod = m;
                return m;
            } catch (NoSuchMethodException e) {
                // 尝试2参数版本 complete(model, prompt)
                Method m = skillProvider.getClass()
                    .getMethod("complete", String.class, String.class);
                cachedMethod = m;
                return m;
            }
        }
    }

    /**
     * 获取当前默认模型名
     */
    public String getDefaultModel() {
        return defaultModel;
    }
}
