package net.ooder.scene.flow.definition;

import net.ooder.bpm.metadata.annotation.BpmCollectionItem;
import net.ooder.bpm.metadata.annotation.BpmField;
import net.ooder.bpm.metadata.annotation.BpmPanel;
import net.ooder.bpm.metadata.definition.GuardConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-10-16：BpmField 属性面板声明完整性审计（防漂移独立测试）。
 *
 * 为什么必须有这个测试：流程定义/工具节点的可配置属性走「注解声明 ->
 * BpmPanelSchemaReflector 反射生成面板 schema -> BPMPropertyPanel 渲染」三段链路，
 * 任何一段单独看起来都没报错，但组合起来会静默坏掉：
 *  - 枚举默认值不在选项值域 => normalizeEnumDefaultValue 丢弃 + WARN => 面板展示假默认值；
 *  - type=select 忘了写 enumClass => 前端下拉恒空 => 该属性不可配置；
 *  - section 没登记到任何面板的 SECTION_FILTER => 字段声明了但任何面板都不展示；
 *  - 执行侧 config.get("xxx") 读的键在注解里没有 => 面板配不了、只能手改 JSON。
 *
 * 本测试把上述四条固化为断言，并输出布局统计供 UI/UE 复盘。
 *
 * 与 ooder-pro 的关系：BpmPanelSchemaReflector/BpmPanelType 在 ooder-pro，本模块看不到，
 * 故面板出口白名单 PANEL_VISIBLE_SECTIONS 在此显式登记，新增/删除 section 必须同步两处
 * （这正是要防的漂移，测试会立刻失败）。
 */
@DisplayName("BpmField 属性面板声明完整性审计（防漂移）")
class BpmFieldPanelSchemaAuditTest {

    /** 参与审计的类：scene-engine 侧全部声明类 + ooder-common 的 GuardConfig。 */
    private static final List<Class<?>> AUDITED_CLASSES = new ArrayList<>();

    static {
        AUDITED_CLASSES.add(ProcessDefinition.class);
        AUDITED_CLASSES.add(ActivityDefinition.class);
        AUDITED_CLASSES.add(ActivityExtensionConfig.class);
        AUDITED_CLASSES.add(Transition.class);
        AUDITED_CLASSES.add(PhaseDefinition.class);
        AUDITED_CLASSES.add(KnowledgeBinding.class);
        AUDITED_CLASSES.add(KnowledgeCard.class);
        AUDITED_CLASSES.add(LlmEnhancementConfig.class);
        AUDITED_CLASSES.add(HumanOperationConfig.class);
        AUDITED_CLASSES.add(ContextLoadPolicy.class);
        AUDITED_CLASSES.add(ContextLoadLevelPanel.class);
        AUDITED_CLASSES.add(AgentEventPanelConfig.class);
        AUDITED_CLASSES.add(SubProcessConfig.class);
        AUDITED_CLASSES.add(GuardConfig.class);
    }

    /**
     * 有面板出口的 section 白名单 —— 抄录自 ooder-pro BpmPanelSchemaReflector 的
     * SECTION_FILTER 与 BEAN_CLASS_REGISTRY（2026-10-16 逐项核对）。
     *
     * <p><b>两种出口语义都必须登记</b>（漏任一种都会误判"孤儿"）：</p>
     * <ol>
     *   <li><b>过滤型面板</b>：面板在 SECTION_FILTER 里登记了 section 列表，只有列表内的字段下发；</li>
     *   <li><b>全量型面板</b>：面板<b>没有</b> SECTION_FILTER 项（PROCESS_GUARD / PROCESS_CONTEXT /
     *       ACTIVITY_HUMAN_OPERATION / ACTIVITY_SUBPROCESS / ACTIVITY_LLM_ENHANCE），
     *       其注册 Bean 的<b>全部</b> section 都下发 —— 这些 Bean 的 section 也必须登记。</li>
     *   <li><b>经 grid 列间接可配</b>：PhaseDefinition 不作为独立面板 Bean，其字段经
     *       ProcessDefinition.phases(grid) 的 columns 暴露给 grid CRUD 编辑器。</li>
     * </ol>
     */
    private static final Set<String> PANEL_VISIBLE_SECTIONS = new LinkedHashSet<>();

    static {
        // ---- ① 过滤型面板（SECTION_FILTER） ----
        PANEL_VISIBLE_SECTIONS.add("基本信息");
        PANEL_VISIBLE_SECTIONS.add("时序配置");
        PANEL_VISIBLE_SECTIONS.add("基本设置");
        PANEL_VISIBLE_SECTIONS.add("扩展");
        PANEL_VISIBLE_SECTIONS.add("交互");
        PANEL_VISIBLE_SECTIONS.add("流程控制");
        PANEL_VISIBLE_SECTIONS.add("上下文策略");
        PANEL_VISIBLE_SECTIONS.add("子模式");
        PANEL_VISIBLE_SECTIONS.add("LLM配置");
        PANEL_VISIBLE_SECTIONS.add("Agent配置");
        PANEL_VISIBLE_SECTIONS.add("技能配置");
        PANEL_VISIBLE_SECTIONS.add("场景配置");
        PANEL_VISIBLE_SECTIONS.add("事件配置");
        PANEL_VISIBLE_SECTIONS.add("事件钩子");
        PANEL_VISIBLE_SECTIONS.add("匹配与超时");
        PANEL_VISIBLE_SECTIONS.add("定时触发");
        PANEL_VISIBLE_SECTIONS.add("钩子动作");
        PANEL_VISIBLE_SECTIONS.add("监听器");
        PANEL_VISIBLE_SECTIONS.add("条件配置");
        PANEL_VISIBLE_SECTIONS.add("知识绑定");
        PANEL_VISIBLE_SECTIONS.add("流程工具");
        PANEL_VISIBLE_SECTIONS.add("阶段编排");
        PANEL_VISIBLE_SECTIONS.add("知识内容");
        PANEL_VISIBLE_SECTIONS.add("推荐配置");
        // ---- ② 全量型面板（无 SECTION_FILTER ⇒ 注册 Bean 的全部 section） ----
        PANEL_VISIBLE_SECTIONS.add("人工操作");       // ACTIVITY_HUMAN_OPERATION ← HOC + AEC
        PANEL_VISIBLE_SECTIONS.add("操作权限");       // HumanOperationConfig
        PANEL_VISIBLE_SECTIONS.add("权限表达式");     // HumanOperationConfig（2026-11-08 流程权限窗口）
        PANEL_VISIBLE_SECTIONS.add("自动放行");       // HumanOperationConfig
        PANEL_VISIBLE_SECTIONS.add("确认配置");       // HumanOperationConfig
        PANEL_VISIBLE_SECTIONS.add("表单配置");       // HumanOperationConfig
        PANEL_VISIBLE_SECTIONS.add("审批配置");       // HumanOperationConfig
        PANEL_VISIBLE_SECTIONS.add("委托配置");       // HumanOperationConfig
        PANEL_VISIBLE_SECTIONS.add("委托操作目标");   // HumanOperationConfig
        PANEL_VISIBLE_SECTIONS.add("LLM设置");        // ACTIVITY_LLM_ENHANCE ← LlmEnhancementConfig
        PANEL_VISIBLE_SECTIONS.add("高级设置");       // LlmEnhancementConfig
        PANEL_VISIBLE_SECTIONS.add("子流程");         // ACTIVITY_SUBPROCESS ← SubProcessConfig
        PANEL_VISIBLE_SECTIONS.add("上下文装载策略"); // PROCESS_CONTEXT ← ContextLoadPolicy
        PANEL_VISIBLE_SECTIONS.add("标准级别（standard）");   // PROCESS_CONTEXT ← ContextLoadLevelPanel
        PANEL_VISIBLE_SECTIONS.add("深度设计级别（deepDesign）"); // 同上
        PANEL_VISIBLE_SECTIONS.add("流程级守卫");     // PROCESS_GUARD ← GuardConfig$ProcessGuard
        PANEL_VISIBLE_SECTIONS.add("活动级守卫");     // PROCESS_GUARD ← GuardConfig$ActivityGuard
        PANEL_VISIBLE_SECTIONS.add("装载级别");       // ContextLoadPolicy$LoadLevelConfig（形状文档）
        // ---- ③ 经 grid 列间接可配 ----
        PANEL_VISIBLE_SECTIONS.add("阶段控制");       // PhaseDefinition ← ProcessDefinition.phases columns
        PANEL_VISIBLE_SECTIONS.add("展现");           // 同上
    }

    /**
     * 已知「声明了但零运行时消费」且**仍带 @BpmField** 的死配置登记表。
     * 每条都应推动"接线消费"或"摘除面板声明"；本测试只保证表内字段仍然存在（删字段立刻失败）。
     */
    private static final Map<String, String> DEAD_CONFIG_REGISTRY = new LinkedHashMap<>();

    static {
        DEAD_CONFIG_REGISTRY.put("ActivityExtensionConfig.workMode", "活动级 workMode 无人读，生效的是流程级 ProcessDefinition.workMode");
        DEAD_CONFIG_REGISTRY.put("ActivityExtensionConfig.sceneGroupId", "getSceneGroupId() 零外部调用");
        DEAD_CONFIG_REGISTRY.put("ActivityExtensionConfig.domainHint", "getDomainHint() 零外部调用");
        DEAD_CONFIG_REGISTRY.put("ActivityDefinition.mergeJoinNodeId", "getMergeJoinNodeId() 零调用方");
        DEAD_CONFIG_REGISTRY.put("ProcessDefinition.version", "getVersion() 零调用方");
        DEAD_CONFIG_REGISTRY.put("ProcessDefinition.crossModeReferences", "isCrossModeReferenceAllowed() 零调用方");
        DEAD_CONFIG_REGISTRY.put("ProcessDefinition.skillCategory", "getSkillCategory() 零调用");
        DEAD_CONFIG_REGISTRY.put("ProcessDefinition.disclosureLevel", "getDisclosureLevel() 零调用");
        DEAD_CONFIG_REGISTRY.put("ProcessDefinition.designIntensity", "getDesignIntensity() 零调用");
        DEAD_CONFIG_REGISTRY.put("ProcessDefinition.toolMode", "getToolMode() 零调用，且与 workMode 重复建模");
        DEAD_CONFIG_REGISTRY.put("ContextLoadPolicy.dynamicLayers", "类内自标 status=orphan，零调用");
    }

    /**
     * 已**摘除面板声明**的死字段（2026-10-16 审计处置）：字段/getter/toConfig 保留以兼容存量
     * definition.json 反序列化，但不再出现在属性面板上误导用户。断言这些字段**确实已无
     * @BpmField**（防止有人又把声明加回来）。
     */
    private static final List<String> DEREFERENCED_CONFIG = List.of(
        "ActivityExtensionConfig.splitMode",
        "ActivityExtensionConfig.joinMode",
        "ActivityExtensionConfig.attachmentFormat",
        "ActivityExtensionConfig.attachmentFields",
        "ActivityExtensionConfig.attachmentConfigVfsPath");

    /**
     * 已知「被运行消费但注解未声明」的 config 键（黑属性）登记表。
     * 断言它们确实不出现在任何 BpmField 的 name/path 中（否则登记表过期）。
     */
    private static final List<String> UNDECLARED_CONSUMED_KEYS = List.of(
        "buildLevel", "stepScope", "activityToolIds", "harness", "options", "actions",
        "llmPredictableBranch", "domainRole", "tags", "capabilityRefs", "llmPluginRef",
        "assignee", "agentTarget", "eventSchema", "audience", "timer", "triggerData",
        "dataMapping", "hooks", "knowledgeRef", "delegateOptions", "delegationTargetAgentId");

    // ==================== 采集 ====================

    private static final class Decl {
        final Class<?> owner;
        final Field field;
        final BpmField ann;
        Decl(Class<?> owner, Field field, BpmField ann) { this.owner = owner; this.field = field; this.ann = ann; }
        String q() { return owner.getSimpleName() + "." + field.getName(); }
    }

    /** 与 Reflector.collectFields 同序：本类声明 -> 父类 -> 带 BpmPanel 的内部静态类。 */
    private static List<Decl> collect(Class<?> clazz) {
        List<Decl> out = new ArrayList<>();
        if (clazz == null || clazz == Object.class) return out;
        for (Field f : clazz.getDeclaredFields()) {
            BpmField ann = f.getAnnotation(BpmField.class);
            if (ann == null) continue;
            if ("section".equals(ann.type())) continue;   // Reflector 同样跳过分组占位字段
            out.add(new Decl(clazz, f, ann));
        }
        out.addAll(collect(clazz.getSuperclass()));
        for (Class<?> inner : clazz.getDeclaredClasses()) {
            if (inner.isAnnotationPresent(BpmPanel.class)) out.addAll(collect(inner));
        }
        return out;
    }

    private static List<Decl> allDeclarations() {
        List<Decl> all = new ArrayList<>();
        for (Class<?> c : AUDITED_CLASSES) all.addAll(collect(c));
        return all;
    }

    /** 与 Reflector.reflectEnumOptions 同源的选项值/标签提取。 */
    private static String enumValueOf(Object constant) {
        String v = invoke(constant, "getCode");
        return (v == null || v.isEmpty()) ? String.valueOf(constant) : v;
    }

    private static String enumLabelOf(Object constant) {
        String l = invoke(constant, "getLabel");
        if (l == null) l = invoke(constant, "getCode");
        return (l == null || l.isEmpty()) ? String.valueOf(constant) : l;
    }

    private static String invoke(Object target, String method) {
        try {
            Method m = target.getClass().getMethod(method);
            Object v = m.invoke(target);
            return v == null ? null : String.valueOf(v);
        } catch (Exception e) {
            return null;
        }
    }

    // ==================== 断言 ====================

    @Test
    @DisplayName("enumClass 全部可加载且确为枚举（防引用已删枚举的静默失效）")
    void enumClassReferencesAreLoadableEnums() {
        List<String> bad = new ArrayList<>();
        for (Decl d : allDeclarations()) {
            String ec = d.ann.enumClass();
            if (ec == null || ec.isEmpty()) continue;
            try {
                Class<?> c = Class.forName(ec);
                if (!c.isEnum()) bad.add(d.q() + " -> " + ec + " 不是枚举");
            } catch (ClassNotFoundException e) {
                bad.add(d.q() + " -> " + ec + " 不存在");
            }
        }
        assertTrue(bad.isEmpty(), "enumClass 引用失效:\n" + String.join("\n", bad));
    }

    @Test
    @DisplayName("枚举字段默认值必须落在选项值域内（防面板展示假默认值）")
    void enumDefaultValuesFallInsideOptionDomain() {
        List<String> bad = new ArrayList<>();
        for (Decl d : allDeclarations()) {
            String ec = d.ann.enumClass();
            String raw = d.ann.defaultValue();
            if (ec == null || ec.isEmpty() || raw == null || raw.isEmpty()) continue;
            Class<?> c;
            try {
                c = Class.forName(ec);
            } catch (ClassNotFoundException e) {
                continue; // 由上一用例负责报错
            }
            Set<String> domain = new LinkedHashSet<>();
            for (Object k : c.getEnumConstants()) {
                domain.add(enumValueOf(k));
                domain.add(enumLabelOf(k));
            }
            for (String part : raw.split(",")) {
                String p = part.trim();
                if (p.isEmpty()) continue;
                if (!domain.contains(p)) {
                    bad.add(d.q() + " defaultValue=\"" + p + "\" 不在 " + c.getSimpleName()
                        + " 值域 " + domain + "（会被 normalizeEnumDefaultValue 丢弃 => 面板展示假默认值）");
                }
            }
        }
        assertTrue(bad.isEmpty(), "枚举默认值越界:\n" + String.join("\n", bad));
    }

    @Test
    @DisplayName("type=select 必须声明 enumClass 或 dataSource（否则下拉恒空、属性不可配）")
    void selectFieldsMustDeclareEnumClass() {
        List<String> bad = new ArrayList<>();
        for (Decl d : allDeclarations()) {
            if (!"select".equals(d.ann.type())) continue;
            boolean hasEnum = d.ann.enumClass() != null && !d.ann.enumClass().isEmpty();
            boolean hasSource = d.ann.dataSource() != null && !d.ann.dataSource().isEmpty();
            if (!hasEnum && !hasSource) {
                bad.add(d.q() + " type=select 但 enumClass/dataSource 均为空 => 下拉无选项");
            }
        }
        assertTrue(bad.isEmpty(), "select 缺选项来源:\n" + String.join("\n", bad));
    }

    @Test
    @DisplayName("每个声明了 section 的字段都必须有面板出口（防声明了却任何面板都不展示）")
    void declaredSectionsAreAllPanelVisible() {
        Set<String> orphan = new LinkedHashSet<>();
        for (Decl d : allDeclarations()) {
            String s = d.ann.section();
            if (s == null || s.isEmpty()) continue;
            if (!PANEL_VISIBLE_SECTIONS.contains(s)) orphan.add(s);
        }
        assertTrue(orphan.isEmpty(), "以下 section 无任何面板出口（Reflector SECTION_FILTER/注册表未登记）: "
            + orphan + "；新增 section 请同步 BpmPanelSchemaReflector 与本测试 PANEL_VISIBLE_SECTIONS");
    }

    @Test
    @DisplayName("grid 无 columns 的降级面必须与登记集合逐一致（防新增未结构化编辑悄悄退化）")
    void gridFieldsWithoutColumnsAreKnown() {
        List<String> actual = new ArrayList<>();
        for (Decl d : allDeclarations()) {
            if (!"grid".equals(d.ann.type())) continue;
            BpmCollectionItem ci = d.field.getAnnotation(BpmCollectionItem.class);
            boolean hasCols = ci != null && ci.columns() != null && ci.columns().length > 0;
            if (!hasCols) actual.add(d.q());
        }
        // 前端 _gridListField 对无 columns 的 grid 降级为逗号分隔文本（既定兼容行为）。
        // 这里固化为显式集合：新增/删除都必须改登记表，避免"以为在结构化编辑、其实是逗号文本"。
        List<String> expected = List.of(
            "ProcessDefinition.knowledgeBindings", "ProcessDefinition.crossModeReferences",
            "ActivityDefinition.requiredInputs", "ActivityDefinition.producedOutputs",
            "ActivityExtensionConfig.fcTools", "ActivityExtensionConfig.mcpTools",
            "PhaseDefinition.producedOutputs", "KnowledgeBinding.scopeKeys",
            "KnowledgeCard.scopeMatchers", "KnowledgeCard.fillableFieldPaths", "KnowledgeCard.tags",
            "LlmEnhancementConfig.specifiedCardIds", "LlmEnhancementConfig.excludedFields",
            "LlmEnhancementConfig.readonlyFields", "HumanOperationConfig.operations",
            "HumanOperationConfig.approvers", "HumanOperationConfig.approvalActions",
            "HumanOperationConfig.delegateTargets");
        List<String> sortedActual = new ArrayList<>(actual);
        List<String> sortedExpected = new ArrayList<>(expected);
        java.util.Collections.sort(sortedActual);
        java.util.Collections.sort(sortedExpected);
        assertEquals(sortedExpected, sortedActual,
            "grid 无 columns 降级集合发生变化（前端会退化成逗号分隔文本）");
    }

    @Test
    @DisplayName("已摘除面板声明的死字段必须保持无 @BpmField（防止声明被加回来）")
    void dereferencedConfigStaysOffPanel() {
        List<String> relabeled = new ArrayList<>();
        for (String key : DEREFERENCED_CONFIG) {
            int dot = key.lastIndexOf('.');
            Class<?> owner = AUDITED_CLASSES.stream()
                .filter(c -> c.getSimpleName().equals(key.substring(0, dot))).findFirst().orElse(null);
            if (owner == null) { relabeled.add(key + " -> 类不在审计范围"); continue; }
            try {
                Field f = owner.getDeclaredField(key.substring(dot + 1));
                if (f.getAnnotation(BpmField.class) != null) {
                    relabeled.add(key + " -> @BpmField 又被加回来了（死配置不应上面板）");
                }
            } catch (NoSuchFieldException e) {
                relabeled.add(key + " -> 字段不存在，请更新 DEREFERENCED_CONFIG");
            }
        }
        assertTrue(relabeled.isEmpty(), "已摘除声明的死字段状态漂移:\n" + String.join("\n", relabeled));
    }

    @Test
    @DisplayName("死配置登记表与注解现状一致（表内字段必须仍然存在且仍带注解，防止测试空跑）")
    void deadConfigRegistryMatchesAnnotations() {
        List<String> stale = new ArrayList<>();
        for (String key : DEAD_CONFIG_REGISTRY.keySet()) {
            int dot = key.lastIndexOf('.');
            String cls = key.substring(0, dot);
            String fld = key.substring(dot + 1);
            Class<?> owner = AUDITED_CLASSES.stream()
                .filter(c -> c.getSimpleName().equals(cls)).findFirst().orElse(null);
            if (owner == null) { stale.add(key + " -> 类不在审计范围"); continue; }
            try {
                Field f = owner.getDeclaredField(fld);
                if (f.getAnnotation(BpmField.class) == null) {
                    stale.add(key + " -> BpmField 已摘除，请移入 DEREFERENCED_CONFIG");
                }
            } catch (NoSuchFieldException e) {
                stale.add(key + " -> 字段不存在，请更新登记表");
            }
        }
        assertTrue(stale.isEmpty(), "死配置登记表过期:\n" + String.join("\n", stale));
    }

    @Test
    @DisplayName("黑属性（被消费未声明）不得反向出现在注解中（登记表有效性）")
    void undeclaredConsumedKeysNotDeclared() {
        List<String> leaked = new ArrayList<>();
        for (Decl d : allDeclarations()) {
            String path = d.ann.path() == null ? "" : d.ann.path();
            for (String k : UNDECLARED_CONSUMED_KEYS) {
                // 只认 config.<key> 完整路径后缀：黑属性都是**活动级 config Map** 的键。
                // 同名的普通字段（如 KnowledgeCard.tags 是知识卡片标签，与活动 config.tags 不同义）
                // 不算泄漏 —— 但那类同名本身是键名撞车风险，故在注释中显式记录。
                if (path.endsWith("." + k)) leaked.add(d.q() + " path=" + path + " 与黑属性 " + k + " 同路径");
            }
        }
        assertTrue(leaked.isEmpty(), "黑属性已获得声明，请从 UNDECLARED_CONSUMED_KEYS 移除并复核:\n"
            + String.join("\n", leaked));
    }

    @Test
    @DisplayName("布局统计：类 × section × 控件类型（UI/UE 复盘用）")
    void layoutStatistics() {
        Map<String, Map<String, Integer>> byClassSection = new TreeMap<>();
        Map<String, Integer> byType = new TreeMap<>();
        Map<String, Integer> byStatus = new TreeMap<>();
        int total = 0;
        for (Decl d : allDeclarations()) {
            total++;
            byClassSection.computeIfAbsent(d.owner.getSimpleName(), k -> new TreeMap<>())
                .merge(d.ann.section().isEmpty() ? "(无section)" : d.ann.section(), 1, Integer::sum);
            byType.merge(d.ann.type(), 1, Integer::sum);
            String status = d.ann.status();
            if (status == null || status.isEmpty()) {
                status = d.field.isAnnotationPresent(Deprecated.class) ? "deprecated(auto)" : "active";
            }
            byStatus.merge(status, 1, Integer::sum);
        }
        StringBuilder sb = new StringBuilder("\n===== BpmField 属性面板布局统计 =====\n");
        sb.append("字段总数: ").append(total).append('\n');
        sb.append("-- 按控件类型 --\n");
        byType.forEach((k, v) -> sb.append(String.format("  %-12s %d%n", k, v)));
        sb.append("-- 按状态 --\n");
        byStatus.forEach((k, v) -> sb.append(String.format("  %-16s %d%n", k, v)));
        sb.append("-- 按类 × section --\n");
        byClassSection.forEach((cls, secs) -> {
            sb.append("  ").append(cls).append('\n');
            secs.forEach((s, n) -> sb.append(String.format("      %-14s %d%n", s, n)));
        });
        sb.append("死配置登记: ").append(DEAD_CONFIG_REGISTRY.size())
          .append(" 项；已摘除面板声明: ").append(DEREFERENCED_CONFIG.size())
          .append(" 项；黑属性登记: ").append(UNDECLARED_CONSUMED_KEYS.size()).append(" 项\n");
        System.out.println(sb);
        // GuardConfig 自身不持有 @BpmField（字段全在带 @BpmPanel 的内部类 ProcessGuard/ActivityGuard）
        // ⇒ 键数 = 审计类数 - 1（GuardConfig 自身）+ 2（两个内部类）= 审计类数 + 1。
        assertEquals(AUDITED_CLASSES.size() + 1, byClassSection.size(), "有审计类未产出任何字段");
        assertFalse(byType.isEmpty(), "控件类型统计为空");
    }
}
