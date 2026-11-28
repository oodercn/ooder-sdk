package net.ooder.scene.flow.display;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * EventDisplayConfig 单元测试 — 验证 fromMap/toMap 序列化。
 *
 * @author Flow Display Abstraction v2
 * @since 2026-07-18
 */
@DisplayName("EventDisplayConfig 序列化测试")
class EventDisplayConfigTest {

    @Test
    @DisplayName("toMap应包含所有字段且字段名对齐前端约定")
    void toMap_shouldContainAllFields() {
        EventDisplayConfig config = EventDisplayConfig.builder()
                .eventType("flow_dbfirst_connect_start")
                .icon("ri-plug-line")
                .label("连接数据库")
                .status(StepStatus.RUNNING)
                .template(DisplayTemplate.PLAIN_TEXT)
                .detailKey("configKey")
                .defaultDetail("正在连接数据源")
                .appendChatOnDone(false)
                .autoCollapseDelayMs(0L)
                .build();

        Map<String, Object> m = config.toMap();

        assertEquals("flow_dbfirst_connect_start", m.get("eventType"));
        assertEquals("ri-plug-line", m.get("icon"));
        assertEquals("连接数据库", m.get("label"));
        assertEquals("running", m.get("status"));
        assertEquals("plain_text", m.get("template"));
        assertEquals("configKey", m.get("detailKey"));
        assertEquals("正在连接数据源", m.get("defaultDetail"));
        assertEquals(false, m.get("appendChatOnDone"));
        assertEquals(0L, m.get("autoCollapseDelayMs"));
    }

    @Test
    @DisplayName("fromMap应正确解析JSON配置(字符串status/template)")
    void fromMap_shouldParseJsonConfig() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("eventType", "flow_dbfirst_connect_done");
        json.put("icon", "ri-plug-2-line");
        json.put("label", "数据库已连接");
        json.put("status", "done");
        json.put("template", "plain_text");
        json.put("detailKey", "dataSources");
        json.put("defaultDetail", "数据源连接成功");
        json.put("appendChatOnDone", true);
        json.put("autoCollapseDelayMs", 2000);

        EventDisplayConfig config = EventDisplayConfig.fromMap(json);

        assertNotNull(config);
        assertEquals("flow_dbfirst_connect_done", config.getEventType());
        assertEquals("ri-plug-2-line", config.getIcon());
        assertEquals("数据库已连接", config.getLabel());
        assertEquals(StepStatus.DONE, config.getStatus());
        assertEquals(DisplayTemplate.PLAIN_TEXT, config.getTemplate());
        assertEquals("dataSources", config.getDetailKey());
        assertEquals("数据源连接成功", config.getDefaultDetail());
        assertTrue(config.isAppendChatOnDone());
        assertEquals(2000L, config.getAutoCollapseDelayMs());
    }

    @Test
    @DisplayName("fromMap对null/空值应安全降级(不抛NPE)")
    void fromMap_shouldHandleNullSafely() {
        EventDisplayConfig config = EventDisplayConfig.fromMap(null);
        assertNull(config);

        // 空Map应返回默认实例
        EventDisplayConfig empty = EventDisplayConfig.fromMap(new HashMap<>());
        assertNotNull(empty);
        assertEquals(StepStatus.RUNNING, empty.getStatus());
        assertEquals(DisplayTemplate.PLAIN_TEXT, empty.getTemplate());
        assertFalse(empty.isAppendChatOnDone());
    }

    @Test
    @DisplayName("toMap→fromMap往返序列化应保持数据一致")
    void roundTrip_shouldPreserveData() {
        EventDisplayConfig original = EventDisplayConfig.builder()
                .eventType("flow_dbfirst_view_recommend")
                .icon("ri-lightbulb-line")
                .label("视图推荐")
                .status(StepStatus.DONE)
                .template(DisplayTemplate.RECOMMENDATION_CARD)
                .detailKey("recommendations")
                .defaultDetail("基于表结构推荐视图组合")
                .appendChatOnDone(true)
                .autoCollapseDelayMs(0L)
                .build();

        Map<String, Object> map = original.toMap();
        EventDisplayConfig restored = EventDisplayConfig.fromMap(map);

        assertEquals(original.getEventType(), restored.getEventType());
        assertEquals(original.getIcon(), restored.getIcon());
        assertEquals(original.getLabel(), restored.getLabel());
        assertEquals(original.getStatus(), restored.getStatus());
        assertEquals(original.getTemplate(), restored.getTemplate());
        assertEquals(original.getDetailKey(), restored.getDetailKey());
        assertEquals(original.getDefaultDetail(), restored.getDefaultDetail());
        assertEquals(original.isAppendChatOnDone(), restored.isAppendChatOnDone());
        assertEquals(original.getAutoCollapseDelayMs(), restored.getAutoCollapseDelayMs());
    }

    @Test
    @DisplayName("fromList应正确解析数组并过滤无效条目")
    void fromList_shouldParseArrayAndFilterInvalid() {
        List<Object> list = new ArrayList<>();
        Map<String, Object> valid1 = new HashMap<>();
        valid1.put("eventType", "flow_dbfirst_connect_start");
        valid1.put("icon", "ri-plug-line");
        valid1.put("label", "连接数据库");
        list.add(valid1);

        Map<String, Object> valid2 = new HashMap<>();
        valid2.put("eventType", "flow_dbfirst_connect_done");
        valid2.put("icon", "ri-plug-2-line");
        list.add(valid2);

        // 无效条目(无eventType)
        Map<String, Object> invalid = new HashMap<>();
        invalid.put("icon", "ri-invalid");
        list.add(invalid);

        List<EventDisplayConfig> result = EventDisplayConfig.fromList(list);

        assertEquals(2, result.size());
        assertEquals("flow_dbfirst_connect_start", result.get(0).getEventType());
        assertEquals("flow_dbfirst_connect_done", result.get(1).getEventType());
    }

    @Test
    @DisplayName("DisplayTemplate.fromCode对未知code应降级为PLAIN_TEXT")
    void displayTemplate_fromCode_unknownShouldFallback() {
        assertEquals(DisplayTemplate.PLAIN_TEXT, DisplayTemplate.fromCode(null));
        assertEquals(DisplayTemplate.PLAIN_TEXT, DisplayTemplate.fromCode(""));
        assertEquals(DisplayTemplate.PLAIN_TEXT, DisplayTemplate.fromCode("unknown_template"));
        assertEquals(DisplayTemplate.MARKDOWN_TABLE, DisplayTemplate.fromCode("markdown_table"));
    }

    @Test
    @DisplayName("StepStatus.isTerminal和keepPanelExpanded语义正确")
    void stepStatus_terminalAndKeepPanelExpanded() {
        assertTrue(StepStatus.DONE.isTerminal());
        assertTrue(StepStatus.ERROR.isTerminal());
        assertFalse(StepStatus.RUNNING.isTerminal());
        assertFalse(StepStatus.PAUSED.isTerminal());

        assertTrue(StepStatus.PAUSED.keepPanelExpanded());
        assertTrue(StepStatus.RUNNING.keepPanelExpanded());
        assertFalse(StepStatus.DONE.keepPanelExpanded());
    }
}
