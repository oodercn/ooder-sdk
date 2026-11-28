package net.ooder.scene;

import net.ooder.scene.registry.ComponentTypeRegistry;
import net.ooder.sdk.llm.tool.impl.ExtensionPointRegistry;
import net.ooder.sdk.nlp.IntentClassifier;
import net.ooder.sdk.nlp.SlotFiller;
import net.ooder.sdk.nlp.pipeline.NlpConfigGenerator;
import net.ooder.sdk.nlp.pipeline.NlpDesignBridge;
import net.ooder.sdk.nlp.pipeline.NlpProjectIntegrator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Comparator;
import java.util.List;

/**
 * 场景引擎**服务定位器** —— 从原 {@code NlpPipeline} 中提取的"能力查找"职责。
 *
 * <h3>★ T30(2026-09-28) 为什么有这个类</h3>
 * <p>原 {@code net.ooder.scene.NlpPipeline}（984 行）承担两类职责：</p>
 * <ol>
 *   <li><b>管线执行</b>（{@code process}/{@code processParallel}/{@code processIntentOnly}/并行线程池/校验重试…）
 *       —— 实测**全仓 0 调用**（执行入口已迁移；旧 {@code ScenarioOrchestratorImpl} 一族亦已于 T36-③ 删除），属死代码；</li>
 *   <li><b>服务定位</b>（{@link #getBestClassifier()} 等 5 个方法 + {@link PipelineStepListener}）
 *       —— 被 7 个能力层类（{@code scene.step.*} / {@code scene.skill.*}）与引擎侧（{@code NlpOrchestrator}、
 *       {@code RadBuildCommandHandler}）实际使用。</li>
 * </ol>
 * <p>故本类**只保留第 2 类职责**，第 1 类随 {@code NlpPipeline} 一并删除（−984 行死代码），
 * 使"能力层依赖的服务定位"与"待替换的旧引擎"彻底分离。</p>
 *
 * <h3>使用方式</h3>
 * <pre>
 *   SceneServiceLocator locator = new SceneServiceLocator();
 *   IntentClassifier classifier = locator.getBestClassifier();
 * </pre>
 * <p>实现为**无状态轻量对象**（每次 {@code new} 仅取一次注册表单例），调用方无需缓存。</p>
 */
public class SceneServiceLocator {

    private static final Logger log = LoggerFactory.getLogger(SceneServiceLocator.class);

    /** 步骤进度监听器在 {@code PipelineContext.extensions} 中的键名（沿用原常量，保证兼容） */
    public static final String CTX_KEY_STEP_LISTENER = "pipelineStepListener";

    /**
     * 步骤进度回调（原 {@code NlpPipeline.PipelineStepListener}，**原样迁移**以保持调用方兼容）。
     */
    @FunctionalInterface
    public interface PipelineStepListener {
        void onStepProgress(String stepName, int order, String phase, String message, int current, int total);
    }

    private final ExtensionPointRegistry registry;

    /** SceneRouter 静态引用，由 Spring 启动时注入（{@code NlpSceneConfiguration}） */
    private static volatile SceneRouter sceneRouterInstance;

    public SceneServiceLocator() {
        this.registry = ExtensionPointRegistry.getInstance();
    }

    /** 注入 SceneRouter 实例（由 Spring 配置类调用）—— 原 {@code NlpPipeline.setSceneRouter} */
    public static void setSceneRouter(SceneRouter router) {
        sceneRouterInstance = router;
        log.debug("[SceneServiceLocator] SceneRouter 已注入: {}", router != null);
    }

    /** 获取 SceneRouter 实例 */
    public static SceneRouter getSceneRouter() {
        return sceneRouterInstance;
    }

    /** 取优先级最高的意图分类器（LLM 优先 > Simple > 其它） */
    public IntentClassifier getBestClassifier() {
        List<IntentClassifier> classifiers = registry.getExtensions(IntentClassifier.class);
        return classifiers.stream()
            .max(Comparator.comparingInt(this::getClassifierPriority))
            .orElse(null);
    }

    /** 取槽位填充器（取注册表最后一个，优先度由注册顺序决定） */
    public SlotFiller getBestSlotFiller() {
        List<SlotFiller> fillers = registry.getExtensions(SlotFiller.class);
        return fillers.isEmpty() ? null : fillers.get(fillers.size() - 1);
    }

    /** 按组件类型取配置生成器（精确匹配 → 别名解析 → 再匹配） */
    public NlpConfigGenerator getConfigGenerator(String componentType) {
        List<NlpConfigGenerator> generators = registry.getExtensions(NlpConfigGenerator.class);
        NlpConfigGenerator exactMatch = generators.stream()
            .filter(g -> g.getComponentType().equalsIgnoreCase(componentType))
            .findFirst()
            .orElse(null);
        if (exactMatch != null) return exactMatch;

        String resolvedType = ComponentTypeRegistry.getInstance().resolveConfigGeneratorType(componentType);
        if (resolvedType != null && !resolvedType.equalsIgnoreCase(componentType)) {
            return generators.stream()
                .filter(g -> g.getComponentType().equalsIgnoreCase(resolvedType))
                .findFirst()
                .orElse(null);
        }
        return null;
    }

    /** 取设计器桥接扩展 */
    public NlpDesignBridge getDesignBridge() {
        return registry.getFirstExtension(NlpDesignBridge.class);
    }

    /** 取工程集成扩展 */
    public NlpProjectIntegrator getProjectIntegrator() {
        return registry.getFirstExtension(NlpProjectIntegrator.class);
    }

    private int getClassifierPriority(IntentClassifier classifier) {
        if (classifier.getClass().getSimpleName().contains("Llm")) return 10;
        if (classifier.getClass().getSimpleName().contains("Simple")) return 5;
        return 1;
    }
}
