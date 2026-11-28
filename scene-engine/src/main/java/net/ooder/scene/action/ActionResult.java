package net.ooder.scene.action;

import java.util.HashMap;
import java.util.Map;

/**
 * 动作执行结果
 *
 * <p>统一的结果对象，支持转换为 ToolResult 和 REST API Response 两种格式。</p>
 */
public class ActionResult {

    private final boolean success;
    private final Object data;
    private final String message;
    private final String errorCode;

    private ActionResult(boolean success, Object data, String message, String errorCode) {
        this.success = success;
        this.data = data;
        this.message = message;
        this.errorCode = errorCode;
    }

    public static ActionResult success(Object data) {
        return new ActionResult(true, data, null, null);
    }

    public static ActionResult success(String message, Object data) {
        return new ActionResult(true, data, message, null);
    }

    public static ActionResult failure(String message) {
        return new ActionResult(false, null, message, null);
    }

    public static ActionResult failure(String errorCode, String message) {
        return new ActionResult(false, null, message, errorCode);
    }

    /**
     * 转换为 ToolResult 格式（供 LLM ToolCall 返回）
     */
    public Map<String, Object> toToolResult() {
        Map<String, Object> result = new HashMap<>();
        result.put("success", success);
        if (data != null) {
            result.put("data", data);
        }
        if (message != null) {
            result.put("message", message);
        }
        if (errorCode != null) {
            result.put("errorCode", errorCode);
        }
        return result;
    }

    /**
     * 转换为 REST API Response 格式
     */
    public Map<String, Object> toApiResponse() {
        Map<String, Object> result = new HashMap<>();
        result.put("code", success ? 0 : (errorCode != null ? parseErrorCode(errorCode) : -1));
        result.put("data", data);
        result.put("message", message);
        return result;
    }

    private static int parseErrorCode(String errorCode) {
        try {
            return Integer.parseInt(errorCode);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public boolean isSuccess() { return success; }
    public Object getData() { return data; }
    public String getMessage() { return message; }
    public String getErrorCode() { return errorCode; }
}
