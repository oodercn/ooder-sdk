package net.ooder.scene.flow.display;

/**
 * ★ 展现模板枚举 — 通用展示模式名称,非业务领域分类。
 *
 * <p>前端根据 template 字段选择对应的渲染组件,与具体业务无关。
 * 业务流程(DBFirst/CRUD/BPM/SPA/NLP)通过流程定义区分,
 * 不在此枚举中体现,符合"业务描述定义到流程中"的设计原则。</p>
 *
 * <h3>模板与渲染组件映射(前端约定):</h3>
 * <ul>
 *   <li>{@link #PLAIN_TEXT} — 纯文本步骤(默认,icon+label+detail)</li>
 *   <li>{@link #CARD} — 卡片展示(带icon+label+detail+可选折叠)</li>
 *   <li>{@link #MARKDOWN_TABLE} — Markdown表格(如库表列表,多行多列)</li>
 *   <li>{@link #MARKDOWN_LIST} — Markdown列表(如类列表,项目符号)</li>
 *   <li>{@link #RECOMMENDATION_CARD} — 推荐方案卡片(多方案对比,如视图推荐)</li>
 *   <li>{@link #CONFIRM_DIALOG} — 确认对话框(paused类事件,等待用户输入)</li>
 *   <li>{@link #PROGRESS_BAR} — 进度条(长耗时任务,带百分比)</li>
 *   <li>{@link #STAGE_SUMMARY} — 阶段汇总(done事件追加到Chat流)</li>
 * </ul>
 *
 * @author Flow Display Abstraction v2
 * @since 2026-07-18
 */
public enum DisplayTemplate {

    /** 纯文本步骤(默认渲染:icon+label+detail一行) */
    PLAIN_TEXT("plain_text"),

    /** 卡片展示(带边框,可折叠,适合重要步骤) */
    CARD("card"),

    /** Markdown表格(多行多列,如库表字段列表) */
    MARKDOWN_TABLE("markdown_table"),

    /** Markdown列表(项目符号,如生成的类列表) */
    MARKDOWN_LIST("markdown_list"),

    /** 推荐方案卡片(多方案对比,如视图推荐方案) */
    RECOMMENDATION_CARD("recommendation_card"),

    /** 确认对话框(等待用户选择,如路径选择/方案确认) */
    CONFIRM_DIALOG("confirm_dialog"),

    /** 进度条(长耗时任务,带百分比和预估时间) */
    PROGRESS_BAR("progress_bar"),

    /** 阶段汇总(done事件追加到Chat流,如✅阶段完成总结) */
    STAGE_SUMMARY("stage_summary");

    private final String code;

    DisplayTemplate(String code) {
        this.code = code;
    }

    public String getCode() {
        return code;
    }

    /**
     * 按code查询枚举(大小写敏感)
     *
     * @param code 模板代码(如 "plain_text")
     * @return 对应枚举值,未匹配返回 {@link #PLAIN_TEXT}
     */
    public static DisplayTemplate fromCode(String code) {
        if (code == null || code.isEmpty()) {
            return PLAIN_TEXT;
        }
        for (DisplayTemplate t : values()) {
            if (t.code.equals(code)) {
                return t;
            }
        }
        return PLAIN_TEXT;
    }
}
