package net.ooder.bpm.metadata.enums;

/**
 * 强类型枚举接口 — 所有共享枚举必须实现。
 *
 * <p>保证 code/label/description 三字段一致性，用于：</p>
 * <ul>
 *   <li>序列化/反序列化：使用 code 作为传输值</li>
 *   <li>UI 展示：使用 label 作为显示文本</li>
 *   <li>文档/tooltip：使用 description 作为说明</li>
 *   <li>跨模块对齐：aiserver/ooder-pro/scene-engine 共享同一份枚举定义</li>
 * </ul>
 *
 * <p>实现示例：</p>
 * <pre>
 * public enum LlmProvider implements TypedEnum {
 *     OPENAI("OPENAI", "OpenAI", "OpenAI GPT系列模型"),
 *     QIANWEN("QIANWEN", "通义千问", "阿里云通义千问模型");
 *
 *     private final String code;
 *     private final String label;
 *     private final String description;
 *
 *     LlmProvider(String code, String label, String description) {
 *         this.code = code;
 *         this.label = label;
 *         this.description = description;
 *     }
 *
 *     &#64;Override
 *     public String getCode() { return code; }
 *
 *     &#64;Override
 *     public String getLabel() { return label; }
 *
 *     &#64;Override
 *     public String getDescription() { return description; }
 * }
 * </pre>
 *
 * @author AI Assistant
 * @version 1.0
 * @since 2026-07-14
 */
public interface TypedEnum {

    /**
     * 获取枚举编码 — 用于序列化、存储和传输。
     * <p>必须唯一，建议使用大写蛇形命名（如 OPENAI, XOR_SPLIT）。</p>
     *
     * @return 枚举编码
     */
    String getCode();

    /**
     * 获取显示名称 — 用于 UI 展示。
     * <p>中文友好名称（如 "OpenAI", "排他路由"）。</p>
     *
     * @return 显示名称
     */
    String getLabel();

    /**
     * 获取描述说明 — 用于文档和 tooltip。
     * <p>详细说明该枚举值的含义和用途。</p>
     *
     * @return 描述说明
     */
    String getDescription();
}
