package net.ooder.scene.flow.display;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ★ 事件展现配置 — 单个事件类型的前端展现属性。
 *
 * <p>作为 {@code ActivityDefinition.config.eventDisplayConfigs} 数组的一部分,
 * 随流程定义JSON一起加载,与具体业务流程绑定(非全局注册表)。</p>
 *
 * <h3>设计原则(对齐用户反馈):</h3>
 * <ul>
 *   <li>不使用业务领域枚举(如dbfirst/crud),业务由流程定义本身区分</li>
 *   <li>stage 等业务属性已在 activity.config.stage 中,本配置不重复</li>
 *   <li>仅描述通用展示属性: icon/label/status/template/detailKey/defaultDetail</li>
 *   <li>挂载到 activity.config 而非独立注册表,保持流程定义内聚</li>
 * </ul>
 *
 * <h3>JSON配置示例(在 activity.config.eventDisplayConfigs 中):</h3>
 * <pre>{@code
 * {
 *   "eventType": "flow_dbfirst_connect_start",
 *   "icon": "ri-plug-line",
 *   "label": "连接数据库",
 *   "status": "running",
 *   "template": "plain_text",
 *   "detailKey": "configKey",
 *   "defaultDetail": "正在连接数据源",
 *   "appendChatOnDone": false,
 *   "autoCollapseDelayMs": 0
 * }
 * }</pre>
 *
 * <p>对齐前端原 dbfirstMetaMap/crudMetaMap 的每条条目,迁移后端配置化。</p>
 *
 * @author Flow Display Abstraction v2
 * @since 2026-07-18
 */
public class EventDisplayConfig {

    /** 事件类型(如 flow_dbfirst_connect_start / flow_crud_parse_done) */
    private String eventType;

    /** Remix Icon CSS class(如 ri-plug-line) */
    private String icon;

    /** 步骤显示名(如 "连接数据库") */
    private String label;

    /** 步骤状态 */
    private StepStatus status;

    /** 展现模板(决定前端渲染组件,默认 PLAIN_TEXT) */
    private DisplayTemplate template;

    /** 详情数据字段Key(从eventData中提取的字段名,如 configKey/tables/recommendations) */
    private String detailKey;

    /** 默认详情文本(当detailKey提取不到时使用) */
    private String defaultDetail;

    /** 是否在完成时追加Chat消息(如 ✅ 阶段完成总结) */
    private boolean appendChatOnDone;

    /** 完成后自动折叠延迟(ms,0=不折叠,2000=2秒后折叠) */
    private long autoCollapseDelayMs;

    public EventDisplayConfig() {
        this.template = DisplayTemplate.PLAIN_TEXT;
        this.status = StepStatus.RUNNING;
        this.autoCollapseDelayMs = 0L;
    }

    // ===== Getters & Setters =====

    public String getEventType() { return eventType; }
    public void setEventType(String eventType) { this.eventType = eventType; }

    public String getIcon() { return icon; }
    public void setIcon(String icon) { this.icon = icon; }

    public String getLabel() { return label; }
    public void setLabel(String label) { this.label = label; }

    public StepStatus getStatus() { return status; }
    public void setStatus(StepStatus status) { this.status = status != null ? status : StepStatus.RUNNING; }

    public DisplayTemplate getTemplate() { return template; }
    public void setTemplate(DisplayTemplate template) { this.template = template != null ? template : DisplayTemplate.PLAIN_TEXT; }

    public String getDetailKey() { return detailKey; }
    public void setDetailKey(String detailKey) { this.detailKey = detailKey; }

    public String getDefaultDetail() { return defaultDetail; }
    public void setDefaultDetail(String defaultDetail) { this.defaultDetail = defaultDetail; }

    public boolean isAppendChatOnDone() { return appendChatOnDone; }
    public void setAppendChatOnDone(boolean appendChatOnDone) { this.appendChatOnDone = appendChatOnDone; }

    public long getAutoCollapseDelayMs() { return autoCollapseDelayMs; }
    public void setAutoCollapseDelayMs(long autoCollapseDelayMs) { this.autoCollapseDelayMs = autoCollapseDelayMs; }

    // ===== 序列化(供SSE payload使用) =====

    /**
     * 转换为Map(供SSE payload的meta字段使用)
     * 前端通过 data.meta.icon / data.meta.label 等访问
     */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("eventType", eventType);
        m.put("icon", icon);
        m.put("label", label);
        m.put("status", status != null ? status.getCode() : null);
        m.put("template", template != null ? template.getCode() : null);
        m.put("detailKey", detailKey);
        m.put("defaultDetail", defaultDetail);
        m.put("appendChatOnDone", appendChatOnDone);
        m.put("autoCollapseDelayMs", autoCollapseDelayMs);
        return m;
    }

    /**
     * 从Map构造(从流程定义JSON的activity.config.eventDisplayConfigs加载)
     *
     * @param m 配置Map(来自JSON解析)
     * @return EventDisplayConfig实例
     */
    @SuppressWarnings("unchecked")
    public static EventDisplayConfig fromMap(Map<String, Object> m) {
        if (m == null) return null;
        EventDisplayConfig c = new EventDisplayConfig();
        c.setEventType(asString(m.get("eventType")));
        c.setIcon(asString(m.get("icon")));
        c.setLabel(asString(m.get("label")));
        c.setStatus(StepStatus.fromCode(asString(m.get("status"))));
        c.setTemplate(DisplayTemplate.fromCode(asString(m.get("template"))));
        c.setDetailKey(asString(m.get("detailKey")));
        c.setDefaultDetail(asString(m.get("defaultDetail")));
        Object appendObj = m.get("appendChatOnDone");
        if (appendObj instanceof Boolean) {
            c.setAppendChatOnDone((Boolean) appendObj);
        } else if (appendObj instanceof String) {
            c.setAppendChatOnDone(Boolean.parseBoolean((String) appendObj));
        }
        Object delayObj = m.get("autoCollapseDelayMs");
        if (delayObj instanceof Number) {
            c.setAutoCollapseDelayMs(((Number) delayObj).longValue());
        } else if (delayObj instanceof String) {
            try { c.setAutoCollapseDelayMs(Long.parseLong((String) delayObj)); }
            catch (NumberFormatException ignored) {}
        }
        return c;
    }

    /**
     * 批量从List<Map>转换
     */
    public static List<EventDisplayConfig> fromList(List<Object> list) {
        List<EventDisplayConfig> result = new ArrayList<>();
        if (list == null) return result;
        for (Object item : list) {
            if (item instanceof Map) {
                EventDisplayConfig c = fromMap((Map<String, Object>) item);
                if (c != null && c.getEventType() != null) {
                    result.add(c);
                }
            }
        }
        return result;
    }

    private static String asString(Object o) {
        return o == null ? null : o.toString();
    }

    // ===== Builder =====

    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {
        private final EventDisplayConfig instance = new EventDisplayConfig();

        public Builder eventType(String eventType) { instance.eventType = eventType; return this; }
        public Builder icon(String icon) { instance.icon = icon; return this; }
        public Builder label(String label) { instance.label = label; return this; }
        public Builder status(StepStatus status) { instance.status = status; return this; }
        public Builder template(DisplayTemplate template) { instance.template = template; return this; }
        public Builder detailKey(String detailKey) { instance.detailKey = detailKey; return this; }
        public Builder defaultDetail(String defaultDetail) { instance.defaultDetail = defaultDetail; return this; }
        public Builder appendChatOnDone(boolean append) { instance.appendChatOnDone = append; return this; }
        public Builder autoCollapseDelayMs(long delay) { instance.autoCollapseDelayMs = delay; return this; }

        public EventDisplayConfig build() { return instance; }
    }

    @Override
    public String toString() {
        return "EventDisplayConfig{" +
                "eventType='" + eventType + '\'' +
                ", icon='" + icon + '\'' +
                ", label='" + label + '\'' +
                ", status=" + status +
                ", template=" + template +
                ", detailKey='" + detailKey + '\'' +
                ", appendChatOnDone=" + appendChatOnDone +
                '}';
    }
}