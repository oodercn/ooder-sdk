package net.ooder.scene.skill;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Mock LLM Provider
 *
 * <p>默认的 Mock 实现，用于测试和开发</p>
 */
public class MockLlmProvider implements LlmProvider {

    @Override
    public String getProviderType() {
        return "mock";
    }

    @Override
    public List<String> getSupportedModels() {
        List<String> models = new ArrayList<String>();
        models.add("mock-gpt-4");
        models.add("mock-gpt-3.5-turbo");
        models.add("mock-embedding");
        return models;
    }

    @Override
    public Map<String, Object> chat(String model, List<Map<String, Object>> messages, Map<String, Object> options) {
        Map<String, Object> result = new HashMap<String, Object>();
        result.put("content", "This is a mock response from " + model);
        result.put("role", "assistant");
        
        Map<String, Object> tokens = new HashMap<String, Object>();
        tokens.put("prompt", 10);
        tokens.put("completion", 5);
        result.put("tokens", tokens);
        
        return result;
    }

    @Override
    public String complete(String model, String prompt, Map<String, Object> options) {
        if (prompt != null && (prompt.contains("moduleName") || prompt.contains("componentType") || prompt.contains("JSON"))) {
            return buildNlpFallbackResponse(prompt);
        }
        return "Mock completion for: " + prompt.substring(0, Math.min(prompt.length(), 50)) + "...";
    }

    private String buildNlpFallbackResponse(String prompt) {
        String moduleName = "MockModule";
        String caption = "模拟模块";
        String componentType = "FormLayout";

        if (prompt.contains("请假")) {
            moduleName = "QingjiaDan"; caption = "请假单"; componentType = "FormLayout";
        } else if (prompt.contains("列表") || prompt.contains("记录")) {
            moduleName = "JiLuLieBiao"; caption = "记录列表"; componentType = "TreeGrid";
        } else if (prompt.contains("导航") || prompt.contains("菜单")) {
            moduleName = "DaoHang"; caption = "导航"; componentType = "NavTree";
        } else if (prompt.contains("订单")) {
            moduleName = "DingDan"; caption = "订单"; componentType = "FormLayout";
        } else if (prompt.contains("员工")) {
            moduleName = "YuanGong"; caption = "员工"; componentType = "FormLayout";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("{");
        sb.append("\"moduleName\":\"").append(moduleName).append("\",");
        sb.append("\"caption\":\"").append(caption).append("\",");
        sb.append("\"componentType\":\"").append(componentType).append("\",");
        sb.append("\"fields\":[\"编号\",\"名称\",\"类型\",\"日期\",\"状态\"],");
        sb.append("\"genJson\":\"{}\"");
        sb.append("}");
        return sb.toString();
    }

    @Override
    public List<double[]> embed(String model, List<String> texts) {
        List<double[]> result = new ArrayList<double[]>();
        for (int i = 0; i < texts.size(); i++) {
            result.add(new double[]{0.1 * i, 0.2 * i, 0.3 * i, 0.4 * i, 0.5 * i});
        }
        return result;
    }

    @Override
    public String translate(String model, String text, String targetLanguage, String sourceLanguage) {
        return "[Mock translation to " + targetLanguage + "]: " + text;
    }

    @Override
    public String summarize(String model, String text, int maxLength) {
        return "Mock summary: " + text.substring(0, Math.min(text.length(), maxLength)) + "...";
    }
}
