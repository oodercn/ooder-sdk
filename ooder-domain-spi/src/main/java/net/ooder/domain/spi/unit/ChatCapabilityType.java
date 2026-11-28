package net.ooder.domain.spi.unit;

/**
 * 能力类型枚举（SPI）—— 原 {@code net.ooder.studio.chat.capability.ChatCapabilityType}。
 *
 * <p><b>为什么搬到 SPI（P2-b）</b>：{@link CapabilityDeclaration#type()} 是注解属性，
 * 注解要被业务包（ooder-biz-*）直接书写，若属性类型还留在内核，业务包就仍然编译依赖 Studio 内核。
 * 本枚举只有常量，零行为依赖，上移后注解可整体脱离内核。</p>
 *
 * <p>内核侧读取方可直接使用（同一个枚举），无需做名字-&gt;枚举的字符串转换。</p>
 *
 * @author OODER Team
 * @since 2026-10-29（finance 内核解耦 P2-b）
 */
public enum ChatCapabilityType {

    SKILL_MANAGEMENT,
    WORK_MANAGEMENT,       //WORK
    // RAD 能力
    COMPONENT_READ,           // 组件读取
    COMPONENT_GENERATE,       // 组件生成
    PAGE_OPERATION,           // 页面操作
    CHART_QUICK_VIEW,         // 图表快速预览

    // BPM 能力
    ORGANIZATION_MANAGEMENT,  // 组织机构管理
    WORKFLOW_MANAGEMENT,      // 工作流管理
    FORM_MANAGEMENT,          // 表单管理
    SCENE_MANAGEMENT,         // 场景管理

    // CONFIG 能力
    CONFIG_MANAGEMENT,        // 配置管理
    LLM_CONFIG,               // LLM 配置
    KNOWLEDGE_BASE_MANAGEMENT,// 知识库管理
    SCENE_TEMPLATE_MANAGEMENT,// 场景模板管理
    CAPABILITY_DISCOVERY,     // 能力发现
    SECURITY_CONFIG,          // 安全配置
    AGENT_CONFIG,             // Agent 配置

    // 通用能力
    KNOWLEDGE_RETRIEVAL,      // 知识检索
    CODE_COMPILATION,         // 代码编译
    SVG_GENERATION,           // SVG 生成
    PERSISTENCE_LAYER,        // 持久层

    // 专利审查能力
    PATENT_REVIEW,            // 专利审查

    // 标准 CLI 能力
    STANDARD_CLI_ORG,         // 标准 CLI - 组织机构
    STANDARD_CLI_WORKFLOW,    // 标准 CLI - 工作流
    STANDARD_CLI_FORM,        // 标准 CLI - 表单
    STANDARD_CLI_SCENE,       // 标准 CLI - 场景

    // ★ T6-4(2026-09-15): 工具装载协议（索引/检索/按需加载），取代"按场景裁剪"
    TOOL_CATALOG,

    // ★ 2026-09-20（LLM 工程上下文 P0b）：工程上下文只读能力（清单/页面登记/场景流程/源码精读）。
    PROJECT_CONTEXT,

    // ★ 2026-09-29（CODE 模板维护独立工具）：D2C 代码模板管理。
    CODE_TEMPLATE_MANAGEMENT,

    // ★ 2026-10-17（数据决策 Agent）：财务只读数据能力（业务流水落库查询）。
    FINANCE_DATA,

    // ★ 2026-10-18（P3 技能目录同步）：跨域只读数据查询。
    DATA_DOMAIN_QUERY,

    // ★ 2026-10-22（财务「结果推送」闭环）：外部通知外发。
    NOTIFICATION
}
