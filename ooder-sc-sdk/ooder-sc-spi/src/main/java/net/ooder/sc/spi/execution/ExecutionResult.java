package net.ooder.sc.spi.execution;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 执行结果（契约层，零依赖）。
 */
public final class ExecutionResult {

    private final boolean success;
    private final Map<String, Object> output;
    private final String errorCode;
    private final String errorMessage;
    private final long costMs;

    private ExecutionResult(boolean success, Map<String, Object> output,
                            String errorCode, String errorMessage, long costMs) {
        this.success = success;
        this.output = output == null
                ? Collections.<String, Object>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, Object>(output));
        this.errorCode = errorCode;
        this.errorMessage = errorMessage;
        this.costMs = costMs;
    }

    public static ExecutionResult ok(Map<String, Object> output, long costMs) {
        return new ExecutionResult(true, output, null, null, costMs);
    }

    public static ExecutionResult fail(String errorCode, String errorMessage, long costMs) {
        return new ExecutionResult(false, null, errorCode, errorMessage, costMs);
    }

    public boolean isSuccess() {
        return success;
    }

    public Map<String, Object> getOutput() {
        return output;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public long getCostMs() {
        return costMs;
    }

    @Override
    public String toString() {
        return success
                ? "ExecutionResult{ok, costMs=" + costMs + ", keys=" + output.keySet() + '}'
                : "ExecutionResult{fail, code=" + errorCode + ", msg=" + errorMessage + ", costMs=" + costMs + '}';
    }
}
