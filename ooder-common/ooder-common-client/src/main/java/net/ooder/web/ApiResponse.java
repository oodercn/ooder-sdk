package net.ooder.web;

import com.alibaba.fastjson2.annotation.JSONField;

/**
 * 通用 Web 响应信封（{@code {code, message, data, dataSource}}）。
 *
 * <p>★ 2026-10-04（B · 集群域模块化）：由 {@code net.ooder.bpm.dto.ApiResponse} 迁至
 * {@code ooder-common-client}（包 {@code net.ooder.web}）。原因：{@code ooder-cluster} 的
 * {@code ClusterController} 需要它，而原位置在 bpm-server ⇒ 引用它会形成
 * 「ooder-cluster → bpm-server → ooder-cluster」循环依赖。本模块（ooder-common-client）
 * 是 bpm-server 与 ooder-cluster 共同依赖的底座，故作为唯一权威位置。
 * JSON 字段名经 {@link JSONField} 显式声明，<b>对外契约不变</b>。</p>
 */
public class ApiResponse<T> {

    @JSONField(name = "code")
    private int code;

    @JSONField(name = "message")
    private String message;

    @JSONField(name = "data")
    private T data;

    @JSONField(name = "dataSource")
    private String dataSource;

    public ApiResponse() {
    }

    public ApiResponse(int code, String message, T data) {
        this.code = code;
        this.message = message;
        this.data = data;
    }

    public static <T> ApiResponse<T> success(T data) {
        return new ApiResponse<>(200, "success", data);
    }

    public static <T> ApiResponse<T> success() {
        return new ApiResponse<>(200, "success", null);
    }

    public static <T> ApiResponse<T> successWithSource(T data, String dataSource) {
        ApiResponse<T> response = new ApiResponse<>(200, "success", data);
        response.dataSource = dataSource;
        return response;
    }

    public static <T> ApiResponse<T> error(int code, String message) {
        return new ApiResponse<>(code, message, null);
    }

    public static <T> ApiResponse<T> error(String message) {
        return new ApiResponse<>(500, message, null);
    }

    public static <T> ApiResponse<T> notFound(String message) {
        return new ApiResponse<>(404, message, null);
    }

    public int getCode() {
        return code;
    }

    public void setCode(int code) {
        this.code = code;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public T getData() {
        return data;
    }

    public void setData(T data) {
        this.data = data;
    }

    public String getDataSource() {
        return dataSource;
    }

    public void setDataSource(String dataSource) {
        this.dataSource = dataSource;
    }
}
