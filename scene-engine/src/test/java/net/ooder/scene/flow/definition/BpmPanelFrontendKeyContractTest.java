package net.ooder.scene.flow.definition;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * ★ 2026-10-16：属性面板「后端 schema → 前端渲染」**键契约**测试。
 *
 * <p>背景：面板字段由 ooder-pro 的 {@code BpmPanelSchemaReflector.FieldSchema#toMap()} 产出 JSON，
 * 由 ooder-pro 的静态资源 {@code static/RAD/BPMPropertyPanel.js} 的 {@code mappedField} 消费。
 * 两侧**各自演进**时会出现两类静默断链：</p>
 * <ul>
 *   <li><b>前端读、后端不产出</b>：该 key 恒为 undefined/兜底值（例：前端读 {@code field.step}，
 *       而后端从不产出 step ⇒ number 控件步长恒 1，且没人会发现）；</li>
 *   <li><b>后端产出、前端不读</b>：注解里配了却看不到效果（例：{@code itemBeanClass}/{@code sortable}
 *       由 toMap 下发，mappedField 未透传 ⇒ grid 的 itemBean 与可拖拽排序配置形同虚设）。</li>
 * </ul>
 *
 * <p>本测试从 JS 源码提取 mappedField 实际读取的 key 集合，与 toMap 产出集合比对，
 * 差异必须落在**已登记的已知断链**内（{@link #KNOWN_FRONTEND_ONLY} / {@link #KNOWN_BACKEND_ONLY}）——
 * 新增断链会立刻失败，修复后从登记表移除即可。</p>
 *
 * <p><b>文件定位</b>：测试运行目录为 scene-engine 模块根，JS 在 {@code ../ooder-pro/src/main/resources/...}；
 * 找不到（如在 CI 里只 checkout 单模块）时跳过而非失败。</p>
 */
@DisplayName("属性面板后端 schema ↔ 前端渲染 键契约")
class BpmPanelFrontendKeyContractTest {

    private static final String JS_REL = "../ooder-pro/src/main/resources/static/RAD/BPMPropertyPanel.js";

    /**
     * toMap() 会写入的 key —— 抄录自 {@code BpmPanelSchemaReflector.FieldSchema#toMap()}
     * （ooder-pro，L580-615）。修改 toMap 必须同步此处。
     */
    private static final Set<String> BACKEND_KEYS = new LinkedHashSet<>(Arrays.asList(
        "name", "label", "type", "defaultValue", "required", "readonly", "visibleWhen",
        "description", "unit", "min", "max", "placeholder", "path", "javaType",
        "pickerType", "dataSource", "renderAs", "consumer", "observeKey", "status",
        "options", "enumClass", "itemLabel", "itemBeanClass", "columns", "addable",
        "removable", "sortable"));

    /** 前端读但后端不产出（恒兜底）—— 已登记，修好一个删一个。 */
    private static final Set<String> KNOWN_FRONTEND_ONLY = new LinkedHashSet<>(Arrays.asList(
        "step"   // mappedField L1112 `field.step || '1'`；@BpmField 无 step 属性 ⇒ number 步长恒 1。
                  // 若要让步长可配，需先给注解加 step 并由 toMap 下发。
    ));

    /** 后端产出但前端不读（配了看不到效果）—— 已登记。 */
    private static final Set<String> KNOWN_BACKEND_ONLY = new LinkedHashSet<>(Arrays.asList(
        "itemBeanClass",  // toMap L610 下发，mappedField 未透传 ⇒ grid 的条目 Bean 类型不可见
        "sortable"        // toMap L614 下发，mappedField 未透传 ⇒ grid 可拖拽排序配置不可见
    ));

    /** 双方必须都认的核心 key（缺一会导致面板基本不可用）。 */
    private static final Set<String> CORE_KEYS = new LinkedHashSet<>(Arrays.asList(
        "name", "label", "type", "defaultValue", "path", "options", "enumClass",
        "description", "required", "readonly", "visibleWhen", "columns", "consumer", "status"));

    private static final Pattern FIELD_READ = Pattern.compile("field\\.(\\w+)");

    private Path locateJs() {
        Path base = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 5 && base != null; i++) {
            Path p = base.resolve(JS_REL);
            if (Files.isRegularFile(p)) return p;
            base = base.getParent();
        }
        return null;
    }

    /** 提取 mappedField 对象字面量 + 键名计算段里读取的 field.<key> 集合。 */
    private Set<String> frontendReadKeys(String js) {
        int start = js.indexOf("var mappedField = {");
        assumeTrue(start >= 0, "未找到 mappedField 定义（JS 结构已变，请更新本测试）");
        int end = js.indexOf("};", start);
        String mapped = js.substring(start, Math.max(end, start));
        int keyStart = js.indexOf("var _rawPath = field.path");
        String keyCalc = keyStart >= 0 ? js.substring(keyStart, Math.min(keyStart + 400, js.length())) : "";
        Set<String> keys = new LinkedHashSet<>();
        for (String seg : new String[]{mapped, keyCalc}) {
            Matcher m = FIELD_READ.matcher(seg);
            while (m.find()) keys.add(m.group(1));
        }
        return keys;
    }

    @Test
    @DisplayName("前端读取的 key 必须都能由后端产出（除已登记的 step）")
    void frontendReadsAreBackendProvided() {
        Path js = locateJs();
        assumeTrue(js != null, "未找到 BPMPropertyPanel.js，跳过（单模块 checkout）");
        String src;
        try {
            src = new String(Files.readAllBytes(js), StandardCharsets.UTF_8);
        } catch (IOException e) {
            assumeTrue(false, "读取 JS 失败: " + e.getMessage());
            return;
        }
        Set<String> frontend = frontendReadKeys(src);
        Set<String> unprovided = new LinkedHashSet<>(frontend);
        unprovided.removeAll(BACKEND_KEYS);
        unprovided.removeAll(KNOWN_FRONTEND_ONLY);
        assertTrue(unprovided.isEmpty(),
            "前端读取但后端 toMap 不产出（该 key 恒为兜底值）: " + unprovided
                + "；若是新断链请修 toMap 或前端，若是既有请登记到 KNOWN_FRONTEND_ONLY");
    }

    @Test
    @DisplayName("后端产出的 key 必须被前端读取（除已登记的 itemBeanClass/sortable）")
    void backendProvidesAreFrontendRead() {
        Path js = locateJs();
        assumeTrue(js != null, "未找到 BPMPropertyPanel.js，跳过（单模块 checkout）");
        String src;
        try {
            src = new String(Files.readAllBytes(js), StandardCharsets.UTF_8);
        } catch (IOException e) {
            assumeTrue(false, "读取 JS 失败: " + e.getMessage());
            return;
        }
        Set<String> frontend = frontendReadKeys(src);
        Set<String> unread = new LinkedHashSet<>(BACKEND_KEYS);
        unread.removeAll(frontend);
        unread.removeAll(KNOWN_BACKEND_ONLY);
        assertTrue(unread.isEmpty(),
            "后端 toMap 产出但前端不读取（注解配了看不到效果）: " + unread
                + "；若是新断链请修前端透传，若是既有请登记到 KNOWN_BACKEND_ONLY");
    }

    @Test
    @DisplayName("核心 key 必须两侧齐全（面板基本可用性底线）")
    void coreKeysAreOnBothSides() {
        Path js = locateJs();
        assumeTrue(js != null, "未找到 BPMPropertyPanel.js，跳过（单模块 checkout）");
        String src;
        try {
            src = new String(Files.readAllBytes(js), StandardCharsets.UTF_8);
        } catch (IOException e) {
            assumeTrue(false, "读取 JS 失败: " + e.getMessage());
            return;
        }
        Set<String> frontend = frontendReadKeys(src);
        for (String k : CORE_KEYS) {
            assertTrue(BACKEND_KEYS.contains(k), "核心 key 后端缺失: " + k);
            assertTrue(frontend.contains(k), "核心 key 前端缺失: " + k);
        }
        // 前端读取中"后端不产出"的部分，必须**恰好**等于登记表
        // （修好一个断链就从 KNOWN_FRONTEND_ONLY 删一个；出现新断链这里立刻失败）
        Set<String> extra = new LinkedHashSet<>(frontend);
        extra.removeAll(BACKEND_KEYS);
        assertEquals(KNOWN_FRONTEND_ONLY, extra,
            "前端读取但后端不产出的 key 集合与登记表不一致（新断链 or 登记表过期）");
    }
}
