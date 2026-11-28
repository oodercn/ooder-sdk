package net.ooder.sdk.scenario;

/**
 * 编排模式枚举 - 根据用户意图选择不同的场景组编排策略。
 * <p>
 * 对齐 SystemIntent.systemType + buildLevel 的组合：
 * - CRUD_BASED + SIMPLE  → SIMPLE
 * - CRUD_BASED + STANDARD → STANDARD
 * - CRUD_BASED + FULL/DDD → FULL
 * - NAV_BASED             → NAV_BASED
 * - CHART_BASED           → CHART_BASED
 * - SINGLE_MODULE         → SVG_BASED
 *
 * @since 2.5.0
 */
public enum OrchestrationPattern {

    /** 简单模式: 单组件、字段明确 → 理解→生成→集成 */
    SIMPLE(
        "SIMPLE",
        "简单模式",
        new String[]{"SG-UNDERSTAND", "SG-GENERATE", "SG-INTEGRATE"},
        new String[]{"SG-DESIGN", "SG-QUALITY"}
    ),

    /** 标准模式: 标准CRUD、字段需推断 → 理解→设计→生成→集成 */
    STANDARD(
        "STANDARD",
        "标准模式",
        new String[]{"SG-UNDERSTAND", "SG-DESIGN", "SG-GENERATE", "SG-INTEGRATE"},
        new String[]{"SG-QUALITY"}
    ),

    /** 完整模式: 复杂CRUD、需四分离 → 理解→设计→生成→质量→集成 */
    FULL(
        "FULL",
        "完整模式",
        new String[]{"SG-UNDERSTAND", "SG-DESIGN", "SG-GENERATE", "SG-QUALITY", "SG-INTEGRATE"},
        new String[]{}
    ),

    /** 导航系统模式: 系统级、含导航 → 全场景组 */
    NAV_BASED(
        "NAV_BASED",
        "导航系统模式",
        new String[]{"SG-UNDERSTAND", "SG-DESIGN", "SG-GENERATE", "SG-QUALITY", "SG-INTEGRATE"},
        new String[]{}
    ),

    /** 图表模式: 图表报表 → 理解→生成(chart)→质量→集成 */
    CHART_BASED(
        "CHART_BASED",
        "图表模式",
        new String[]{"SG-UNDERSTAND", "SG-GENERATE", "SG-QUALITY", "SG-INTEGRATE"},
        new String[]{"SG-DESIGN"}
    ),

    /** SVG图形模式: SVG图形 → 理解→生成(svg)→集成 */
    SVG_BASED(
        "SVG_BASED",
        "SVG图形模式",
        new String[]{"SG-UNDERSTAND", "SG-GENERATE", "SG-INTEGRATE"},
        new String[]{"SG-DESIGN", "SG-QUALITY"}
    );

    private final String code;
    private final String displayName;
    private final String[] activeGroups;
    private final String[] skippedGroups;

    OrchestrationPattern(String code, String displayName, String[] activeGroups, String[] skippedGroups) {
        this.code = code;
        this.displayName = displayName;
        this.activeGroups = activeGroups;
        this.skippedGroups = skippedGroups;
    }

    public String getCode() { return code; }
    public String getDisplayName() { return displayName; }
    public String[] getActiveGroups() { return activeGroups; }
    public String[] getSkippedGroups() { return skippedGroups; }

    /** 推导默认意图类型 */
    public String getIntentType() {
        switch (this) {
            case NAV_BASED: return "create_system";
            case CHART_BASED: return "create_chart";
            case SVG_BASED: return "create_svg";
            default: return "create_module";
        }
    }

    /** 推导默认组件类型 */
    public String getDefaultComponentType() {
        switch (this) {
            case NAV_BASED: return "NavTree";
            case CHART_BASED: return "ECharts";
            case SVG_BASED: return "SVGPaper";
            case SIMPLE: return "Form";
            default: return "TreeGrid";
        }
    }

    /**
     * 判断指定场景组是否在本模式下激活
     */
    public boolean isGroupActive(String groupId) {
        for (String active : activeGroups) {
            if (active.equals(groupId)) return true;
        }
        return false;
    }

    /**
     * 根据 SystemIntent 的 systemType 和 buildLevel 推导编排模式
     *
     * @param systemType 系统类型: CRUD_BASED / NAV_BASED / CHART_BASED / SINGLE_MODULE
     * @param buildLevel 构建级别: DDD / FULL / STANDARD / SIMPLE
     * @return 对应的编排模式
     */
    public static OrchestrationPattern fromIntent(String systemType, String buildLevel) {
        if (systemType == null) return STANDARD;

        switch (systemType) {
            case "NAV_BASED":
                return NAV_BASED;
            case "CHART_BASED":
                return CHART_BASED;
            case "SINGLE_MODULE":
                return SVG_BASED;
            case "CRUD_BASED":
            default:
                if ("SIMPLE".equals(buildLevel)) return SIMPLE;
                if ("STANDARD".equals(buildLevel)) return STANDARD;
                return FULL; // FULL or DDD
        }
    }
}
