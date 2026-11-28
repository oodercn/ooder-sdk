package net.ooder.scene.capability;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ChatCapabilityType ↔ SdkCapabilityType 双向映射 — ooder-pro业务域枚举 ↔ agent-sdk技术特征枚举。
 * <p>
 * 映射规则参见共识文档11.3 Step 2。
 * </p>
 *
 * @since 2.5.0
 */
public class CapabilityTypeMapping {

    /** ooder-pro bizType → agent-sdk techType 映射表 */
    private static final Map<String, String> BIZ_TO_TECH = new ConcurrentHashMap<>();
    /** agent-sdk techType → ooder-pro bizType 反向映射（多对一，仅保留第一个） */
    private static final Map<String, String> TECH_TO_BIZ = new ConcurrentHashMap<>();

    static {
        // DRIVER 区: 组件驱动类
        map("COMPONENT_READ", "DRIVER");
        map("COMPONENT_GENERATE", "DRIVER");
        map("CHART_QUICK_VIEW", "SERVICE");

        // SERVICE 区: 业务服务类
        map("PAGE_OPERATION", "SERVICE");
        map("CODE_COMPILATION", "SERVICE");
        map("SVG_GENERATION", "SERVICE");

        // MANAGEMENT 区: 管理控制类
        map("ORGANIZATION_MANAGEMENT", "MANAGEMENT");
        map("WORKFLOW_MANAGEMENT", "MANAGEMENT");
        map("FORM_MANAGEMENT", "MANAGEMENT");
        map("SCENE_MANAGEMENT", "MANAGEMENT");
        map("CONFIG_MANAGEMENT", "MANAGEMENT");
        map("SCENE_TEMPLATE_MANAGEMENT", "MANAGEMENT");
        map("CAPABILITY_DISCOVERY", "MANAGEMENT");
        map("SECURITY_CONFIG", "MANAGEMENT");
        map("AGENT_CONFIG", "MANAGEMENT");

        // AI 区: 智能推理类
        map("LLM_CONFIG", "AI");
        map("KNOWLEDGE_RETRIEVAL", "AI");

        // STORAGE 区: 数据存储类
        map("KNOWLEDGE_BASE_MANAGEMENT", "STORAGE");
        map("PERSISTENCE_LAYER", "STORAGE");

        // SKILL/WORK 区: 技能管理类
        map("SKILL_MANAGEMENT", "MANAGEMENT");
        map("WORK_MANAGEMENT", "MANAGEMENT");

        // CLI 区: 标准命令行
        map("STANDARD_CLI_ORG", "MANAGEMENT");
        map("STANDARD_CLI_WORKFLOW", "MANAGEMENT");
        map("STANDARD_CLI_FORM", "MANAGEMENT");
        map("STANDARD_CLI_SCENE", "MANAGEMENT");
    }

    private static void map(String bizType, String techType) {
        BIZ_TO_TECH.put(bizType, techType);
        TECH_TO_BIZ.putIfAbsent(techType, bizType);
    }

    /**
     * 业务域 → 技术特征映射
     *
     * @param bizType ooder-pro ChatCapabilityType枚举名
     * @return agent-sdk SdkCapabilityType枚举名，未映射时返回"SERVICE"作为默认值
     */
    public static String toTechType(String bizType) {
        return BIZ_TO_TECH.getOrDefault(bizType, "SERVICE");
    }

    /**
     * 技术特征 → 业务域反向映射
     *
     * @param techType agent-sdk SdkCapabilityType枚举名
     * @return ooder-pro ChatCapabilityType枚举名（该techType对应的第一个bizType），未映射时返回null
     */
    public static String toBizType(String techType) {
        return TECH_TO_BIZ.get(techType);
    }

    /**
     * 检查bizType是否有映射
     */
    public static boolean hasTechTypeMapping(String bizType) {
        return BIZ_TO_TECH.containsKey(bizType);
    }
}
