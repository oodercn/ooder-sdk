package net.ooder.sdk.nlp.design;

/**
 * LLM Provider 简化接口（Stage层使用）
 * 完整版 LlmProvider 在 scene.skill.llm 包中
 */
public interface LlmProvider {

    /**
     * 文本补全（简化版）
     * @param prompt 提示文本
     * @return 补全结果文本
     */
    String complete(String prompt);
}
