package net.ooder.bpm.metadata.converter;

import net.ooder.bpm.metadata.enums.TypedEnum;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 枚举强类型转换器 — 保证前后端一致性和跨模块互转。
 *
 * <p>主要功能：</p>
 * <ul>
 *   <li>{@link #fromCode} — 前端 code → 后端枚举（反序列化时使用）</li>
 *   <li>{@link #toCode} — 后端枚举 → 前端 code（序列化时使用）</li>
 *   <li>{@link #mapSceneToDesignerActivityType} — scene-engine ActivityType → ooder-pro ActivityType</li>
 *   <li>{@link #mapDesignerToSceneActivityType} — ooder-pro ActivityType → scene-engine ActivityType</li>
 * </ul>
 *
 * @author AI Assistant
 * @version 1.0
 * @since 2026-07-14
 */
public class EnumConverter {

    private static final Logger log = LoggerFactory.getLogger(EnumConverter.class);

    // =================================================================
    // 通用枚举转换
    // =================================================================

    /**
     * 前端 code → 后端枚举（反序列化时使用）。
     *
     * @param enumClass 枚举Class
     * @param code      枚举编码
     * @param <T>       枚举类型
     * @return 匹配的枚举值，未找到返回 null
     */
    public static <T extends TypedEnum> T fromCode(Class<T> enumClass, String code) {
        if (code == null) return null;
        for (T enumConstant : enumClass.getEnumConstants()) {
            if (enumConstant.getCode().equalsIgnoreCase(code)) {
                return enumConstant;
            }
        }
        log.warn("[EnumConverter] 未找到枚举值: {}.{}", enumClass.getSimpleName(), code);
        return null;
    }

    /**
     * 后端枚举 → 前端 code（序列化时使用）。
     *
     * @param enumValue 枚举值
     * @return code字符串，null输入返回null
     */
    public static String toCode(TypedEnum enumValue) {
        return enumValue != null ? enumValue.getCode() : null;
    }

    /**
     * 后端枚举 → 前端 label（UI展示用）。
     *
     * @param enumValue 枚举值
     * @return label字符串，null输入返回空字符串
     */
    public static String toLabel(TypedEnum enumValue) {
        return enumValue != null ? enumValue.getLabel() : "";
    }

    // =================================================================
    // 跨模块 ActivityType 转换
    // =================================================================

    /**
     * scene-engine ActivityType → ooder-pro ActivityType（跨模块转换）。
     *
     * <p>scene-engine 使用细分类型（11种），ooder-pro 使用精简核心类型（9种）。
     * 此方法将细分类型映射到核心类型：</p>
     * <ul>
     *   <li>LLM_AGENT / HUMAN_AGENT / AGENT_EVENT / LLM_CALL → AGENT_TASK</li>
     *   <li>GATEWAY / LOOP → TASK（路由语义由 splitMode/joinMode 承载）</li>
     *   <li>TASK / HUMAN_TASK / START / END / SUB_PROCESS → 保持不变</li>
     * </ul>
     *
     * @param sceneType scene-engine 的 ActivityType 名称
     * @return ooder-pro 的 ActivityType code
     */
    public static String mapSceneToDesignerActivityType(String sceneType) {
        if (sceneType == null) return "TASK";
        switch (sceneType.toUpperCase()) {
            case "LLM_AGENT":
            case "HUMAN_AGENT":
            case "AGENT_EVENT":
            case "LLM_CALL":
                return "AGENT_TASK";
            case "GATEWAY":
            case "LOOP":
                return "TASK";
            case "TASK":
            case "HUMAN_TASK":
            case "START":
            case "END":
            case "SUB_PROCESS":
                return sceneType.toUpperCase();
            default:
                return "TASK";
        }
    }

    /**
     * ooder-pro ActivityType → scene-engine ActivityType（反向转换）。
     *
     * <p>由于 ooder-pro 的 AGENT_TASK 是 scene-engine 多种细分类型的合并，
     * 反向转换时需要根据上下文（如 agentConfig 中的字段）判断具体类型。
     * 默认将 AGENT_TASK 映射为 LLM_AGENT。</p>
     *
     * @param designerType ooder-pro 的 ActivityType code
     * @return scene-engine 的 ActivityType 名称
     */
    public static String mapDesignerToSceneActivityType(String designerType) {
        if (designerType == null) return "TASK";
        switch (designerType.toUpperCase()) {
            case "AGENT_TASK":
                return "LLM_AGENT"; // 默认映射为 LLM_AGENT
            case "TASK":
            case "HUMAN_TASK":
            case "START":
            case "END":
            case "SUB_PROCESS":
                return designerType.toUpperCase();
            case "SERVICE":
            case "SCRIPT":
                return "TASK"; // scene-engine 没有 SERVICE/SCRIPT，映射为 TASK
            case "SCHEDULED_TRIGGER":
                return "START"; // scene-engine 没有定时触发，映射为 START
            default:
                return "TASK";
        }
    }

    /**
     * ooder-pro ActivityType → scene-engine ActivityType（带上下文反向转换）。
     *
     * <p>根据 agentConfig 的字段内容判断 AGENT_TASK 应映射为哪种 scene-engine 类型：</p>
     * <ul>
     *   <li>有 humanConfirmRequired → HUMAN_AGENT</li>
     *   <li>有 waitEvent/eventType → AGENT_EVENT</li>
     *   <li>有 llmConfig/model → LLM_AGENT</li>
     *   <li>默认 → LLM_AGENT</li>
     * </ul>
     *
     * @param designerType     ooder-pro 的 ActivityType code
     * @param agentConfig      Agent配置JSON（可为null）
     * @return scene-engine 的 ActivityType 名称
     */
    public static String mapDesignerToSceneActivityType(String designerType, Object agentConfig) {
        if (designerType == null) return "TASK";

        if ("AGENT_TASK".equalsIgnoreCase(designerType)) {
            // 根据上下文判断具体Agent类型
            if (agentConfig != null) {
                String configStr = agentConfig.toString();
                if (configStr.contains("humanConfirmRequired") && configStr.contains("true")) {
                    return "HUMAN_AGENT";
                }
                if (configStr.contains("waitEvent") || configStr.contains("eventType")) {
                    return "AGENT_EVENT";
                }
            }
            return "LLM_AGENT"; // 默认
        }

        return mapDesignerToSceneActivityType(designerType);
    }
}
