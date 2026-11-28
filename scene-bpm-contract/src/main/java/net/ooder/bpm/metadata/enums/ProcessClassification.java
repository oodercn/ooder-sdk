package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 流程分类枚举。
 *
 * <p>用于标识流程的总体类型与编排风格，code 采用小写蛇形命名，
 * 与前端 processTypePlugins 中的键保持一致。</p>
 *
 * @author AI Assistant
 * @version 1.0
 * @since 2026-07-14
 */
public enum ProcessClassification implements TypedEnum {

    PIPELINE("pipeline", "流水线", "线性步骤驱动的流水线流程"),
    SCENARIO("scenario", "场景编排", "场景驱动的编排流程"),
    BUILD("build", "构建流程", "多阶段构建流水线"),
    BPM("bpm", "标准BPM", "标准业务流程管理(含人工任务/网关/路由)"),
    SKILL_ORCHESTRATION("skill_orchestration", "技能编排", "Agent技能编排流程"),
    HARNESS("harness", "闭环验证", "闭环验证与重试流程"),
    CRUD("crud", "CRUD编排", "附件/表单模板驱动的CRUD生成流程"),
    INTENT_DISPATCH("intent_dispatch", "意图分发", "NLP意图识别与分发流程"),
    UI_DESIGN("ui_design", "UI设计", "RAD界面设计与A2UI生成流程"),
    DEEP_DESIGN("deep_design", "深度设计", "深度设计与四分离合规检测流程"),
    PERSISTENCE_LAYER("persistence_layer", "持久层", "持久层代码生成与SPI构建流程"),
    PATENT_EXAMINATION("patent_examination", "专利审查", "专利申请文件审查流程"),
    PAGE_DEBUG("page_debug", "页面调试", "页面运行时调试与诊断流程"),
    CONFIG_MANAGEMENT("config_management", "配置管理", "系统配置与环境管理流程"),
    BPM_ORCHESTRATION("bpm_orchestration", "BPM编排", "BPM流程编排与设计流程"),
    KNOWLEDGE("knowledge", "知识库", "知识库问答与文档管理流程"),
    // ★ BF系列: 基于业务场景的简化流程分类 (2026-08-01)
    DATA_ANALYSIS("data_analysis", "数据分析", "数据库统计分析与可视化报表流程"),
    HR_MANAGEMENT("hr_management", "人事管理", "Excel考勤工资与简历统一管理流程"),
    PATENT_APPLICATION("patent_application", "专利申请", "专利申请文档审查与报告流程"),
    DOCUMENT_LIBRARY("document_library", "文档库", "部门文档批量分类索引与文档库构建流程"),
    APPROVAL_FLOW("approval_flow", "审批流程", "请假考勤等简化审批流程"),
    FINANCE("finance", "财务流程", "财务类业务报表与资金流程（业务流水转业务报表、业务付款导出、开票回款对账等，含财务总监审计环节）");

    private final String code;
    private final String label;
    private final String description;

    ProcessClassification(String code, String label, String description) {
        this.code = code;
        this.label = label;
        this.description = description;
    }

    @JsonValue
    @Override
    public String getCode() {
        return code;
    }

    @Override
    public String getLabel() {
        return label;
    }

    @Override
    public String getDescription() {
        return description;
    }

    /**
     * 根据 code 反序列化为枚举实例。
     * <p>当 code 无法匹配任何枚举值时，返回默认值 {@link #BPM}。</p>
     *
     * @param code 枚举编码
     * @return 匹配的枚举实例；找不到时返回 BPM
     */

    /**
     * 分类组 — 用于前端按组查询与展示
     */
    public enum Group {
        ORCHESTRATION("编排型", PIPELINE, SCENARIO, BUILD, BPM, SKILL_ORCHESTRATION, HARNESS, CRUD, KNOWLEDGE, DATA_ANALYSIS, HR_MANAGEMENT, DOCUMENT_LIBRARY),
        DOMAIN("领域型", INTENT_DISPATCH, UI_DESIGN, DEEP_DESIGN, PERSISTENCE_LAYER, PATENT_EXAMINATION, PAGE_DEBUG, CONFIG_MANAGEMENT, BPM_ORCHESTRATION, PATENT_APPLICATION, APPROVAL_FLOW, FINANCE);

        private final String label;
        private final ProcessClassification[] members;
        Group(String label, ProcessClassification... members) {
            this.label = label;
            this.members = members;
        }
        public String getLabel() { return label; }
        public ProcessClassification[] getMembers() { return members; }
    }

    /**
     * 用户场景域 — 用于新建流程对话框按用户视角分组展示。
     * 与前端 BPMProcessTree._SCENE_DOMAINS 对齐（architect/business/knowledge/sub）。
     */
    public enum Domain {
        ARCHITECT("架构构建", "快速构建、标准构建、图表SVG、系统级、全量构建、数据分析", PIPELINE, SCENARIO, BUILD, BPM, CRUD, DATA_ANALYSIS),
        BUSINESS("业务流程", "审批流程、协同设计、NLP引导、人事管理、财务流程", BPM_ORCHESTRATION, SKILL_ORCHESTRATION, HARNESS, HR_MANAGEMENT, APPROVAL_FLOW, FINANCE),
        KNOWLEDGE("知识管理", "专利审查、知识库问答、文档上传、文档库、专利申请", PATENT_EXAMINATION, ProcessClassification.KNOWLEDGE, CONFIG_MANAGEMENT, PATENT_APPLICATION, DOCUMENT_LIBRARY),
        SUB("子流程扩展", "意图分发、持久层、页面调试、UI设计、深度设计", INTENT_DISPATCH, PERSISTENCE_LAYER, PAGE_DEBUG, UI_DESIGN, DEEP_DESIGN);

        private final String label;
        private final String description;
        private final ProcessClassification[] members;
        Domain(String label, String description, ProcessClassification... members) {
            this.label = label;
            this.description = description;
            this.members = members;
        }
        public String getLabel() { return label; }
        public String getDescription() { return description; }
        public ProcessClassification[] getMembers() { return members; }
    }

    /**
     * flow-registry 旧版 classification → ProcessClassification 映射。
     * 用于兼容 v3.0 之前的大写分类值（如 UNDERSTAND, ARCHITECT_PIPELINE 等）。
     */
    private static final java.util.Map<String, ProcessClassification> LEGACY_MAPPING = java.util.Map.ofEntries(
        java.util.Map.entry("UNDERSTAND", PIPELINE),
        java.util.Map.entry("COMPONENT_GENERATE", PIPELINE),
        java.util.Map.entry("LLM_FALLBACK", PIPELINE),
        java.util.Map.entry("ARCHITECT_PIPELINE", PIPELINE),
        java.util.Map.entry("BUSINESS_PIPELINE", PIPELINE),
        java.util.Map.entry("QUALITY_VALIDATION", HARNESS),
        java.util.Map.entry("INTEGRATE", BUILD),
        java.util.Map.entry("DB_FIRST", BUILD),
        java.util.Map.entry("VIEW_FIRST", BUILD),
        java.util.Map.entry("DESIGNER_FIRST", BUILD),
        java.util.Map.entry("KNOWLEDGE_INIT", KNOWLEDGE),
        java.util.Map.entry("FORM_CREATION_GUIDE", UI_DESIGN)
    );

    /**
     * 将 flow-registry 中的旧版 classification 映射为标准 ProcessClassification。
     * 如果不在映射表中，则走 fromCode() 标准解析。
     */
    public static ProcessClassification fromRegistryClassification(String registryCls) {
        if (registryCls == null) return BPM;
        ProcessClassification mapped = LEGACY_MAPPING.get(registryCls);
        return mapped != null ? mapped : fromCode(registryCls);
    }

    @JsonCreator
    public static ProcessClassification fromCode(String code) {
        if (code == null) {
            return BPM;
        }
        // 精确匹配
        for (ProcessClassification value : values()) {
            if (value.code.equals(code)) {
                return value;
            }
        }
        // 兼容旧版大写值（如 PATENT_EXAMINATION → patent_examination）
        String lowered = code.toLowerCase();
        for (ProcessClassification value : values()) {
            if (value.code.equals(lowered)) {
                return value;
            }
        }
        return BPM;
    }

    /**
     * 判断当前分类是否属于指定分组
     */
    public boolean belongsTo(Group group) {
        for (ProcessClassification member : group.getMembers()) {
            if (this == member) return true;
        }
        return false;
    }

    /**
     * 判断当前分类是否为编排型（前端工具栏使用）
     */
    public boolean isOrchestrationType() {
        return belongsTo(Group.ORCHESTRATION);
    }
}
