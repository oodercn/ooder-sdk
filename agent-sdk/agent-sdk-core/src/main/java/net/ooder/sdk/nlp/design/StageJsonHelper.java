package net.ooder.sdk.nlp.design;

/**
 * Stage 层 JSON 解析工具
 * 提取自多个 Stage 中的重复 extractJson/extractJsonArray 方法
 */
public final class StageJsonHelper {

    private StageJsonHelper() {}

    /**
     * 从 LLM 响应文本中提取 JSON 对象字符串
     * 处理 ```json ... ``` 包裹和前后多余文本
     */
    public static String extractJson(String text) {
        if (text == null) return "";
        String trimmed = text.trim();
        if (trimmed.startsWith("```json")) trimmed = trimmed.substring(7);
        else if (trimmed.startsWith("```")) trimmed = trimmed.substring(3);
        if (trimmed.endsWith("```")) trimmed = trimmed.substring(0, trimmed.length() - 3);
        int start = trimmed.indexOf('{');
        int end = trimmed.lastIndexOf('}');
        if (start >= 0 && end > start) return trimmed.substring(start, end + 1);
        return trimmed;
    }

    /**
     * 从 LLM 响应文本中提取 JSON 数组字符串
     * 处理 ```json ... ``` 包裹和前后多余文本
     */
    public static String extractJsonArray(String text) {
        if (text == null) return "";
        String trimmed = text.trim();
        if (trimmed.startsWith("```json")) trimmed = trimmed.substring(7);
        else if (trimmed.startsWith("```")) trimmed = trimmed.substring(3);
        if (trimmed.endsWith("```")) trimmed = trimmed.substring(0, trimmed.length() - 3);
        int start = trimmed.indexOf('[');
        int end = trimmed.lastIndexOf(']');
        if (start >= 0 && end > start) return trimmed.substring(start, end + 1);
        return trimmed;
    }
}
