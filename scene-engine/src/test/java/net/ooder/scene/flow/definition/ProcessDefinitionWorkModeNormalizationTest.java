package net.ooder.scene.flow.definition;

import net.ooder.bpm.metadata.enums.WorkMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 流程定义 workMode 加载期归一测试（★ T36-④，2026-09-29）。
 *
 * <p>背景：{@code listByWorkMode} 是**精确比较**，而历史 definition.json / 面板旧默认值会写
 * {@code designer}/{@code work}/{@code build}。不归一就会出现"流程写着 designer、请求带 architect
 * ⇒ 永远匹配不上"，排查时只有"找不到流程"这一条线索。本测试覆盖两个契约：</p>
 * <ol>
 *   <li>{@code JsonProcessDefinitionRepository#normalizeWorkMode} 把<b>非空</b>旧值改写为权威值；</li>
 *   <li>{@code null}/空值<b>保持原样</b> —— 本仓 null 语义是"不限模式"，归一成 chat 会造成行为回归。</li>
 * </ol>
 */
@DisplayName("ProcessDefinition workMode 加载期归一（含 null 不做归一）")
class ProcessDefinitionWorkModeNormalizationTest {

    private static void invokeNormalize(JsonProcessDefinitionRepository repo, ProcessDefinition def) throws Exception {
        Method m = JsonProcessDefinitionRepository.class.getDeclaredMethod("normalizeWorkMode", ProcessDefinition.class);
        m.setAccessible(true);
        m.invoke(repo, def);
    }

    private static ProcessDefinition withMode(String mode) {
        ProcessDefinition def = new ProcessDefinition();
        def.setDefinitionId("unit-test-" + mode);
        def.setWorkMode(mode);
        return def;
    }

    @Test
    @DisplayName("旧值被归一为权威值：designer/build → architect，work → business")
    void legacyValuesAreNormalized() throws Exception {
        JsonProcessDefinitionRepository repo = new JsonProcessDefinitionRepository();
        ProcessDefinition d1 = withMode("designer");
        ProcessDefinition d2 = withMode("build");
        ProcessDefinition d3 = withMode("work");
        invokeNormalize(repo, d1);
        invokeNormalize(repo, d2);
        invokeNormalize(repo, d3);
        assertEquals("architect", d1.getWorkMode());
        assertEquals("architect", d2.getWorkMode());
        assertEquals("business", d3.getWorkMode());
    }

    @Test
    @DisplayName("权威值与未知值：已知值保持不变，未知值只做小写透传（不猜）")
    void authoritativeAndUnknownValues() throws Exception {
        JsonProcessDefinitionRepository repo = new JsonProcessDefinitionRepository();
        ProcessDefinition ok = withMode("business");
        invokeNormalize(repo, ok);
        assertEquals("business", ok.getWorkMode());

        ProcessDefinition upper = withMode("ARCHITECT");
        invokeNormalize(repo, upper);
        assertEquals("architect", upper.getWorkMode());

        ProcessDefinition unknown = withMode("SomeOddMode");
        invokeNormalize(repo, unknown);
        assertEquals("someoddmode", unknown.getWorkMode());
    }

    @Test
    @DisplayName("null 与空值不参与归一（null = 不限模式，改成 chat 是行为回归）")
    void nullAndBlankAreUntouched() throws Exception {
        JsonProcessDefinitionRepository repo = new JsonProcessDefinitionRepository();
        ProcessDefinition nullMode = withMode(null);
        ProcessDefinition blankMode = withMode("   ");
        invokeNormalize(repo, nullMode);
        invokeNormalize(repo, blankMode);
        assertNull(nullMode.getWorkMode());
        assertEquals("   ", blankMode.getWorkMode());
    }

    @Test
    @DisplayName("面板枚举（ooder-workflow）的 code 必须与权威词汇表逐字一致 + 旧值别名兼容")
    void panelEnumMatchesAuthoritativeVocabulary() {
        assertEquals("architect", WorkMode.ARCHITECT.getConfigValue());
        assertEquals("business", WorkMode.BUSINESS.getConfigValue());
        assertEquals("chat", WorkMode.CHAT.getConfigValue());
        assertEquals(3, WorkMode.values().length);

        assertEquals(WorkMode.ARCHITECT, WorkMode.fromConfigValue("architect"));
        assertEquals(WorkMode.ARCHITECT, WorkMode.fromConfigValue("designer"));
        assertEquals(WorkMode.ARCHITECT, WorkMode.fromConfigValue("build"));
        assertEquals(WorkMode.BUSINESS, WorkMode.fromConfigValue("work"));
        assertEquals(WorkMode.CHAT, WorkMode.fromConfigValue("chat"));
        assertNull(WorkMode.fromConfigValue("STANDALONE"));
        assertNull(WorkMode.fromConfigValue(null));
    }
}
