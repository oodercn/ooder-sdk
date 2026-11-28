package net.ooder.sdk.nlp.context;

/**
 * Pipeline Context KEY 常量定义类
 * 替代所有 Map<String, Object> 中的硬编码字符串 KEY
 *
 * @since v2.0
 */
public final class ContextKey {

    // ===== Environment - 连接级ID =====
    public static final String SSE_ID = "sseId";
    public static final String CONVO_ID = "convoId";
    public static final String DISPATCH_ID = "dispatchId";

    // ===== Environment - 用户级 =====
    public static final String DOMAIN_ID = "domainId";
    public static final String DOMAIN_TYPE = "domainType";
    public static final String USER_SPACE = "userSpace";
    public static final String ROOT_PACKAGE = "rootPackage";
    public static final String USER_ID = "userId";
    public static final String SCENE_ID = "sceneId";
    public static final String LLM_PROVIDER = "llmProvider";
    public static final String FORCE_LLM_ANALYSIS = "forceLlmAnalysis";
    public static final String LLM_INTENSIFY_LEVEL = "llmIntensifyLevel";

    // ===== Environment - 页面级 =====
    public static final String PAGE_ID = "pageId";
    public static final String SNAPSHOT_ID = "snapshotId";

    // ===== Scene =====
    public static final String SCENE_GROUP_ID = "sceneGroupId";
    public static final String ORCHESTRATION_PATTERN = "orchestrationPattern";
    public static final String WORK_MODE = "workMode";
    public static final String BUILD_LEVEL = "buildLevel";
    public static final String BUILD_TIER = "buildTier";
    public static final String SCENE_GROUP = "sceneGroup";
    public static final String DESIGNER_ONLY = "designerOnly";
    public static final String DESIGNER_AVAILABLE = "designerAvailable";
    public static final String VIEW_CLASS_EXISTS = "viewClassExists";
    public static final String PROJECT_NAME = "projectName";
    public static final String AUTO_SAVE = "autoSave";
    public static final String OPEN_MODE = "openMode";
    public static final String REFRESH_STRATEGY = "refreshStrategy";
    public static final String HAS_COMPILE = "hasCompile";

    // ===== Skill - Intent =====
    public static final String INTENT = "intent";
    public static final String CONFIDENCE = "confidence";
    public static final String ORIGINAL_INTENT = "originalIntent";
    public static final String COMPONENT_TYPE = "componentType";
    public static final String INJECTED_COMPONENT_TYPE = "injectedComponentType";
    public static final String IN_CURRENT_PAGE = "inCurrentPage";
    public static final String IS_BPM_INTENT = "isBpmIntent";
    public static final String TARGET_SCENE = "targetScene";
    public static final String SCENE_TYPE = "sceneType";
    public static final String SKIP_MODULE_ROUTING = "skipModuleRouting";
    public static final String SHOULD_DECOMPOSE = "shouldDecompose";
    public static final String AGENT_SUGGESTED_INTENT = "agentSuggestedIntent";
    public static final String AGENT_SUGGESTED_COMPONENT_TYPE = "agentSuggestedComponentType";
    public static final String AGENT_ROUTE_CONFIDENCE = "agentRouteConfidence";

    // ===== Skill - Entity =====
    public static final String MODULE_NAME = "moduleName";
    public static final String CAPTION = "caption";
    public static final String SYSTEM_NAME = "systemName";
    public static final String CHART_ENGINE_TYPE = "chartEngineType";
    public static final String FIELDS = "fields";
    public static final String ENTITIES = "entities";

    // ===== Skill - Design =====
    public static final String GEN_JSON = "genJson";
    public static final String STYLE_JSON = "styleJson";
    public static final String DESIGNER_JSON = "designerJson";
    public static final String DESIGNER_RESULT = "designerResult";
    public static final String LAYOUT_SCENE_ID = "layoutSceneId";
    public static final String LAYOUT_TEMPLATE_ID = "layoutTemplateId";
    public static final String LAYOUT_CONFIDENCE = "layoutConfidence";
    public static final String COMPONENT_KNOWLEDGE_DOC = "componentKnowledgeDoc";

    // ===== Skill - Quality =====
    public static final String CLS_AUDIT_RESULT = "clsAuditResult";
    public static final String CLS_VALIDATION_RESULT = "clsValidationResult";
    public static final String NEED_LLM_FALLBACK = "needLlmFallback";
    public static final String LLM_FALLBACK_SKIPPED = "llmFallbackSkipped";
    public static final String CONFIG_GEN_SKIP_REASON = "configGenSkipReason";
    public static final String COMPENSATION_REASON = "compensationReason";

    // ===== Skill - Integration =====
    public static final String SAVED = "saved";
    public static final String CLASS_NAME = "className";
    public static final String MODULE_PATH = "modulePath";
    public static final String BUILD_DATA = "buildData";
    public static final String INTEGRATION_RESULT = "integrationResult";
    public static final String IS_MULTI_MODULE = "isMultiModule";
    public static final String MODULE_COUNT = "moduleCount";
    public static final String MODULE_SPECS = "moduleSpecs";
    public static final String SUB_MODULES = "subModules";
    public static final String BUILD_VERIFIED = "buildVerified";
    public static final String COMPILE_ERRORS = "compileErrors";

    // ===== Conversation =====
    public static final String QUERY = "query";
    public static final String ORIGINAL_QUERY = "originalQuery";
    public static final String TURN_COUNT = "turnCount";

    private ContextKey() {}
}
