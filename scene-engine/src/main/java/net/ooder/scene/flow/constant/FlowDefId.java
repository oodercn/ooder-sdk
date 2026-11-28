package net.ooder.scene.flow.constant;

import net.ooder.scene.WorkMode;

/**
 * 流程定义ID枚举 — 替代所有硬编码的流程ID字符串。
 * 编译器校验确保KEY一致性。
 *
 * <p>分类体系（classification）— v2双模式：</p>
 * <ul>
 *   <li>architect — 设计师类（数据库建模/实体设计/组件设计/流程设计/代码生成）</li>
 *   <li>business — 业务类（流程表单/知识库/协作管理）</li>
 *   <li>all — 跨域类（通用助手/意图分发）</li>
 * </ul>
 *
 * <p>流程类别（flowCategory）— v4严格区分：</p>
 * <ul>
 *   <li>SCENARIO_FLOW — 场景流程：完整用户价值交付，独立生命周期，可含GATEWAY/HUMAN/验证循环</li>
 *   <li>SUB_PROCESS — 子流程：原子化可复用步骤序列，无GATEWAY/HUMAN，随父流程创建/销毁</li>
 * </ul>
 * <p>严格定义差异：</p>
 * <ul>
 *   <li>生命周期：场景流程=独立持久化/跨会话恢复；子流程=随父流程创建/销毁</li>
 *   <li>上下文：场景流程=独立6层上下文；子流程=继承父流程上下文</li>
 *   <li>路由能力：场景流程=支持XOR/AND/LOOP/BACKWARD；子流程=仅顺序执行</li>
 *   <li>人工节点：场景流程=可含HUMAN确认(FC Loop一等公民)；子流程=禁止HUMAN节点</li>
 *   <li>验证循环：场景流程=支持validationLoop(最多3次)；子流程=无内部验证循环</li>
 *   <li>可中断性：场景流程=可独立暂停/恢复；子流程=不可独立中断</li>
 * </ul>
 *
 * <p>轮次类型（roundType）：</p>
 * <ul>
 *   <li>first — 首轮可达场景（用户第一条消息可能路由到的场景）</li>
 *   <li>multi — 多轮场景（需要上下文或首轮分类后才能进入）</li>
 * </ul>
 */
public enum FlowDefId {

    // ===== 场景流程(ScenarioFlow) — 完整用户价值交付，独立生命周期 =====

    /** 意图分发流程 — 系统入口场景，所有新对话首条消息必经 */
    INTENT_DISPATCH("intent-dispatch", "意图分发流程", "all", "all", "first", FlowCategory.SCENARIO_FLOW),
    /** BPM流程编排 — 业务模式下流程表单+审批场景 */
    BPM_SCENE("bpm-scene", "BPM流程编排", "architect,business", "business", "first", FlowCategory.SCENARIO_FLOW),
    /** 深度设计 — 复杂UI布局(门户/仪表盘/masonry) */
    DEEP_DESIGN_SCENE("deep-design-scene", "深度设计", "architect", "architect", "multi", FlowCategory.SCENARIO_FLOW),
    /** Page调试 — 运行时页面调试场景 */
    PAGE_DEBUG_SCENE("page-debug-scene", "Page调试", "architect,business", "business", "multi", FlowCategory.SCENARIO_FLOW),
    // ===== ★ P1-6(2026-10-02)：业务域流程 id 已迁出引擎枚举 =====
    //
    // 原在此处的 9 个财务流程 + 1 个专利流程常量
    // （BANK_STATEMENT_CONVERT_SCENE / REIMBURSE_PAY_EXPORT_SCENE / INVOICE_RECEIPT_RECONCILE_SCENE /
    //   LEDGER_AGING_SCENE / TAX_BURDEN_SCENE / VOUCHER_FILL_SCENE / EXPENSE_APPROVAL_FLOW /
    //   EXPENSE_REIMBURSE_FLOW / MONTH_END_CLOSE_FLOW / PATENT_REVIEW_SCENE）
    // **已整体删除** —— 引擎基线（本模块）不再持有任何业务域流程身份。
    //
    // 业务域自持真源：
    //   · 财务：`ooder-biz-finance` 的 `net.ooder.studio.chat.finance.FinanceFlowIds`（9 个 id/展示名）
    //   · 专利：`ooder-biz-patent`  的 `net.ooder.studio.chat.patent.PatentFlowIds`（1 个 id/展示名）
    //
    // 内核侧需要业务集合/词表/路由时，一律经端口（SPI，能力缺席即降级）。
    // ★ 2026-10-07（契约迁址）：端口已整体迁出本模块 → `ooder-domain-spi` 的 `net.ooder.domain.spi.flow.*`
    //   · `net.ooder.domain.spi.flow.BusinessFlowCatalog`       业务流程 id 集合
    //   · `net.ooder.domain.spi.flow.SceneKeywordSource`        业务词表 + 过泛裸词
    //   · `net.ooder.domain.spi.flow.FastRouteContributor`      快速关键词路由表
    //   · `net.ooder.domain.spi.flow.SceneStartIntentClassifier` 启动意图分类
    //   · `net.ooder.domain.spi.flow.HumanDecisionCardContributor` HUMAN 决策卡
    //
    // 已核验的 `fromId()` 语义等价：财务/专利流程在枚举缺席后
    //   · `FlowMetadataResolver.classification` 优先读 `ProcessDefinition`（registry 驱动），不受影响；
    //   · `FlowMetadataResolver.isFirstRound` 枚举缺席 → 返回 true，与原先 `roundType=first` **结果相同**。
    // 依据：docs/agent-runtime-baseline-and-sandbox-selfdev-plan-v2-20260916.md §2.2（C1–C9）。
    /** ★ 知识库初始化场景 — 引导用户按分类批量上传文档建立基础知识库体系；展示名定稿为「知识中枢」 */
    KNOWLEDGE_INIT_SCENE("knowledge-init-pipeline", "知识中枢", "chat", "chat", "first", FlowCategory.SCENARIO_FLOW),
    /** ★ T3-1(2026-09-14): 知识库增量维护 — 来源材料解析→LLM提炼→候选提交(语义去重)→人工审核→发布入库与回读校验；与 knowledge-init-pipeline 共用候选池与索引出口 */
    KB_MAINTAIN_PIPELINE("kb-maintain-pipeline", "知识库维护", "chat", "chat", "first", FlowCategory.SCENARIO_FLOW),

    // ===== 场景流程 — 建模策略(用户故事入口) =====

    /** DBFirst数据库建模 — 从DB Schema反向生成 */
    DBFIRST_BUILD("dbfirst-build", "数据库建模(DBFirst)", "architect", "architect", "first", FlowCategory.SCENARIO_FLOW),
    /** ★ DesignerFirst中心化建模 — 从零开始的完整建模 */
    DESIGNERFIRST_BUILD("designerfirst-build", "设计师建模(DesignerFirst)", "architect", "architect", "first", FlowCategory.SCENARIO_FLOW),

    // ===== 场景流程 — 主管线 =====

    /** ★ 设计师完整管线 — 合并原 designer-pipeline + build-pipeline */
    ARCHITECT_PIPELINE("architect-pipeline", "设计师完整管线", "architect", "architect", "first", FlowCategory.SCENARIO_FLOW),
    /** ★ 业务工作管线 — 替代原 work-pipeline */
    BUSINESS_PIPELINE("business-pipeline", "业务工作管线", "business", "business", "first", FlowCategory.SCENARIO_FLOW),

    /** ★ v3新增: 对话管线 — 仅挂接知识库工具和文件读写，作为降级默认管线 */
    CHAT_PIPELINE("chat-pipeline", "对话管线", "chat", "chat", "first", FlowCategory.SCENARIO_FLOW),

    // ===== 子流程(SubProcess) — 原子化可复用步骤序列，无GATEWAY/HUMAN =====

    /** 持久层生成子流程 — 纯自动执行，无HUMAN节点 */
    PERSISTENCE_LAYER_SUBFLOW("persistence-layer-subflow", "持久层生成子流程", "architect", "architect", "multi", FlowCategory.SUB_PROCESS),
    /** 理解阶段子流程 — 认知步骤顺序执行 */
    UNDERSTAND_SUBFLOW("understand-subflow", "理解阶段子流程", "architect,business", "all", "multi", FlowCategory.SUB_PROCESS),
    /** 组件生成子流程 — NLP→genJson→clsSave顺序执行 */
    COMPONENT_GENERATE_SUBFLOW("component-generate-subflow", "组件生成子流程", "architect,business", "architect", "multi", FlowCategory.SUB_PROCESS),
    /** LLM兜底子流程 — 上游失败时LLM补充生成 */
    LLM_FALLBACK_SUBFLOW("llm-fallback-subflow", "LLM兜底子流程", "architect,business", "architect", "multi", FlowCategory.SUB_PROCESS),
    /** 集成子流程 — 项目集成+模块集成顺序执行 */
    INTEGRATE_SUBFLOW("integrate-subflow", "集成子流程", "architect", "architect", "multi", FlowCategory.SUB_PROCESS),
    /** 业务集成子流程 — 业务模式下的集成步骤 */
    BUSINESS_INTEGRATE_SUBFLOW("business-integrate-subflow", "业务集成子流程", "business", "business", "multi", FlowCategory.SUB_PROCESS),
    /** ★ 数据库洞察子流程 — DBFirst下的数据源连接+Schema加载+健康诊断 */
    DB_INSIGHT_SUBFLOW("db-insight-subflow", "数据库洞察子流程", "architect", "architect", "multi", FlowCategory.SUB_PROCESS);

    private final String id;
    private final String displayName;
    private final String workMode;
    private final String classification;
    private final String roundType;
    private final FlowCategory flowCategory;

    FlowDefId(String id, String displayName, String workMode, String classification, String roundType, FlowCategory flowCategory) {
        this.id = id;
        this.displayName = displayName;
        this.workMode = workMode;
        this.classification = classification;
        this.roundType = roundType;
        this.flowCategory = flowCategory;
    }

    public String id() { return id; }
    public String displayName() { return displayName; }
    public String workMode() { return workMode; }
    public String classification() { return classification; }
    public String roundType() { return roundType; }
    public FlowCategory flowCategory() { return flowCategory; }

    /** 是否为场景流程 */
    public boolean isScenarioFlow() { return flowCategory == FlowCategory.SCENARIO_FLOW; }
    /** 是否为子流程 */
    public boolean isSubProcess() { return flowCategory == FlowCategory.SUB_PROCESS; }

    public static FlowDefId fromId(String id) {
        if (id == null) return null;
        for (FlowDefId f : values()) {
            if (f.id.equals(id)) return f;
        }
        return null;
    }

    // ★ T15(2026-09-16)：`matchesWorkMode(String mode)` 与 `matchesClassification(String cls)` 已删除 ——
    //   全仓**无任何调用方**（前者唯一调用点 `FlowMetadataResolver.supportsWorkModeForScene` 同批删除；
    //   后者自始无调用）。二者都是"枚举侧的模式/分类门禁"，与"可见性不再由模式决定"的口径一致。
    //   注：`workMode` 字段与其 getter 保留（枚举声明数据，无读取方；删除需改 30 条枚举常量，零行为收益）。

    /**
     * 是否为首轮可达场景
     */
    public boolean isFirstRound() {
        return "first".equals(roundType) || "all".equals(roundType);
    }

    /**
     * ★ v3: 根据workMode解析对应的管线流程定义ID
     * <p>兼容映射：designer/build → architect-pipeline, work → business-pipeline, null/chat → chat-pipeline(降级默认)</p>
     *
     * @param workMode 工作模式 (architect/business/chat 或旧值 designer/build/work)
     * @return 管线流程定义ID字符串，v3默认 chat-pipeline(降级默认)
     */
    public static String resolvePipelineId(String workMode) {
        if (workMode == null) return CHAT_PIPELINE.id();  // v3: 降级默认从 ARCHITECT 改为 CHAT
        String effective = WorkMode.normalize(workMode);
        switch (effective) {
            case "architect": return ARCHITECT_PIPELINE.id();
            case "business":  return BUSINESS_PIPELINE.id();
            case "chat":      return CHAT_PIPELINE.id();      // v3新增: 对话管线
            default:          return CHAT_PIPELINE.id();      // v3: 未知模式降级到 CHAT
        }
    }
}
