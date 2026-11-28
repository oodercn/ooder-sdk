package net.ooder.scene.flow.constant;

import net.ooder.scene.WorkMode;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * SceneGroupId 辅助工具类 — 提供枚举降级后的查询/校验/排序功能。
 *
 * <p>SceneGroupId从enum降级为interface String常量后，
 * displayName/order/fromId/isValid/getActivePipeline等方法迁移至此。</p>
 *
 * @since 3.0
 */
public final class SceneGroupIds {

    private SceneGroupIds() {}

    /** 所有有效的场景组ID（认知阶段） */
    public static final Set<String> ALL_IDS = Collections.unmodifiableSet(
        Set.of(
            SceneGroupId.UNDERSTAND, SceneGroupId.DESIGN, SceneGroupId.GENERATE,
            SceneGroupId.QUALITY, SceneGroupId.INTEGRATE, SceneGroupId.WORK,
            SceneGroupId.RAD
        ));

    /**
     * ★ v2.1（2026-07-25）: 10 大业务场景组 ID（业务域视角，Toolbox 主维度）。
     * <p>与 ooder-pro 的 {@code BusinessSceneGroupId.ALL_BUSINESS_IDS} 保持同步。
     * 此处硬编码副本以避免 scene-engine → ooder-pro 循环依赖。
     * 修改时请同步更新 {@code BusinessSceneGroupId} 接口。</p>
     */
    public static final Set<String> BUSINESS_IDS = Collections.unmodifiableSet(
        Set.of(
            "SG-INTENT-DISPATCH", "SG-DATABASE-DESIGN", "SG-VIEW-CONSTRUCTION",
            "SG-ATTACHMENT", "SG-PROCESS-ORCHESTRATION", "SG-CODEGEN",
            "SG-KNOWLEDGE-RETRIEVAL", "SG-QUALITY-VALIDATION",
            "SG-HUMAN-INTERACTION", "SG-SANDBOX-DEVOPS"
        ));

    /** ID -> displayName 映射 */
    private static final Map<String, String> DISPLAY_NAMES;
    /** ID -> order 映射 */
    private static final Map<String, Integer> ORDERS;

    static {
        Map<String, String> names = new LinkedHashMap<>();
        names.put(SceneGroupId.UNDERSTAND, "理解阶段");
        names.put(SceneGroupId.DESIGN, "设计阶段");
        names.put(SceneGroupId.GENERATE, "生成阶段");
        names.put(SceneGroupId.QUALITY, "质量阶段");
        names.put(SceneGroupId.INTEGRATE, "集成阶段");
        names.put(SceneGroupId.WORK, "工作阶段");
        names.put(SceneGroupId.RAD, "RAD设计阶段");
        DISPLAY_NAMES = Collections.unmodifiableMap(names);

        Map<String, Integer> orders = new LinkedHashMap<>();
        orders.put(SceneGroupId.UNDERSTAND, 1);
        orders.put(SceneGroupId.DESIGN, 2);
        orders.put(SceneGroupId.GENERATE, 3);
        orders.put(SceneGroupId.QUALITY, 4);
        orders.put(SceneGroupId.INTEGRATE, 5);
        orders.put(SceneGroupId.WORK, 6);
        orders.put(SceneGroupId.RAD, 7);
        ORDERS = Collections.unmodifiableMap(orders);
    }

    /** 判断指定的场景组ID是否有效 */
    public static boolean isValid(String id) {
        return id != null && ALL_IDS.contains(id);
    }

    /** 根据ID字符串查找，返回ID本身或null */
    public static String fromId(String id) {
        return isValid(id) ? id : null;
    }

    /** 获取显示名称 */
    public static String displayNameOf(String id) {
        return id != null ? DISPLAY_NAMES.get(id) : null;
    }

    /** 获取排序序号 */
    public static int orderOf(String id) {
        Integer order = id != null ? ORDERS.get(id) : null;
        return order != null ? order : Integer.MAX_VALUE;
    }

    // ★ C3(2026-09-16)：`getActivePipeline(String workMode)` 已删除。
    //   原因：① 全仓无调用方（仅本文件 javadoc 与自身声明，`grep getActivePipeline` 复核）；
    //         ② 其语义（"按模式给静态阶段序列"）与权威来源冲突 —— 阶段序列应由各 pipeline 的
    //            `definition.json.phases[]`（运行时经 `ProcessDefinition.getOrderedPhases()`）决定；
    //         ③ 模式维度整体已废弃（设计文档 §3.4.6-D3）。
    //   如需阶段序列：请读 `ProcessDefinition.getOrderedPhases()`（勿再引入静态模式映射）。

    /** 获取所有场景组ID（替代SceneGroupId.values()） */
    public static Collection<String> all() {
        return ALL_IDS;
    }

    /** 获取所有场景组ID的有序数组 */
    public static String[] orderedArray() {
        return new String[]{SceneGroupId.UNDERSTAND, SceneGroupId.DESIGN,
            SceneGroupId.GENERATE, SceneGroupId.QUALITY, SceneGroupId.INTEGRATE,
            SceneGroupId.WORK, SceneGroupId.RAD};
    }

    /**
     * ★ v2.1: 判断指定 ID 是否为 10 大业务场景组之一。
     * <p>业务 SG 以业务域划分（如 SG-DATABASE-DESIGN），与认知阶段 SG（如 SG-UNDERSTAND）正交。
     * 用于 ActivityTypeMapper、SceneToProcessConverter 等场景的分派判断。</p>
     *
     * @param id 场景组ID（可为 null）
     * @return true 表示是业务场景组
     */
    public static boolean isBusinessSceneGroup(String id) {
        return id != null && BUSINESS_IDS.contains(id);
    }

    /**
     * ★ v2.1: 判断指定 ID 是否为 5 大认知阶段场景组之一（含 WORK/RAD）。
     *
     * @param id 场景组ID（可为 null）
     * @return true 表示是认知阶段场景组
     */
    public static boolean isCognitiveSceneGroup(String id) {
        return id != null && ALL_IDS.contains(id);
    }

    /**
     * ★ v2.1: 判断指定 ID 是否为任意类型的有效场景组（业务或认知）。
     *
     * @param id 场景组ID（可为 null）
     * @return true 表示是业务 SG 或认知 SG
     */
    public static boolean isAnySceneGroup(String id) {
        return isBusinessSceneGroup(id) || isCognitiveSceneGroup(id);
    }

    /** 获取所有业务场景组ID（有序数组，按 Toolbox 展示顺序） */
    public static String[] businessOrderedArray() {
        return new String[]{
            "SG-INTENT-DISPATCH", "SG-DATABASE-DESIGN", "SG-VIEW-CONSTRUCTION",
            "SG-ATTACHMENT", "SG-PROCESS-ORCHESTRATION", "SG-CODEGEN",
            "SG-KNOWLEDGE-RETRIEVAL", "SG-QUALITY-VALIDATION",
            "SG-HUMAN-INTERACTION", "SG-SANDBOX-DEVOPS"
        };
    }
}