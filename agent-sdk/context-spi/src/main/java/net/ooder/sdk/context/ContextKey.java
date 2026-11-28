package net.ooder.sdk.context;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 上下文键注册表（全仓唯一定义 + 归位判定表）。
 *
 * <p>两个职责：</p>
 * <ol>
 *   <li><b>唯一常量</b>：所有上下文键在此登记，禁止散落字符串；</li>
 *   <li><b>归位判定</b>：{@link #layerOf(String)} 给出每个键的层归属。
 *       未登记的键返回 {@code null} —— 调用方**必须拒收**，不得进入任何兜底 Map
 *       （这从根上取消了历史上的 {@code extensions}/{@code metadata}/{@code accumulatedData} 兜底桶）。</li>
 * </ol>
 */
public final class ContextKey {

    private ContextKey() {
    }

    /** L0 身份层。 */
    public static final class Identity {
        public static final String CORRELATION_ID = "correlationId";
        public static final String CONVERSATION_ID = "conversationId";
        public static final String PROCESS_INST_ID = "processInstId";
        public static final String ACTIVITY_INST_ID = "activityInstId";
        public static final String TASK_ID = "taskId";
        public static final String USER_ID = "userId";
        public static final String SCENE_GROUP_ID = "sceneGroupId";
        public static final String SSE_ID = "sseId";
        public static final String OWNER_ID = "ownerId";
        public static final String PARTICIPANTS = "participants";

        private Identity() {
        }
    }

    /** L1 规则层。 */
    public static final class Rule {
        public static final String SYSTEM_PROMPT = "systemPrompt";
        public static final String FLOW_DEFINITION_ID = "flowDefinitionId";
        public static final String FLOW_VERSION = "flowVersion";
        public static final String ROUTING_RULES = "routingRules";
        public static final String REDLINE_WHEN = "redlineWhen";
        public static final String PERMISSION_POLICY = "permissionPolicy";

        private Rule() {
        }
    }

    /** L2 场景层。 */
    public static final class Scene {
        public static final String WORK_MODE = "workMode";
        public static final String BUILD_LEVEL = "buildLevel";
        public static final String BUILD_TIER = "buildTier";
        public static final String PROJECT_NAME = "projectName";
        public static final String AUTO_SAVE = "autoSave";
        public static final String SCENE_TYPE = "sceneType";
        public static final String DESIGNER_ONLY = "designerOnly";
        public static final String OPEN_MODE = "openMode";
        public static final String REFRESH_STRATEGY = "refreshStrategy";

        private Scene() {
        }
    }

    /** L3 工作层。 */
    public static final class Working {
        public static final String QUERY = "query";
        public static final String INTENT = "intent";
        public static final String COMPONENT_TYPE = "componentType";
        public static final String MODULE_NAME = "moduleName";
        public static final String CONFIDENCE = "confidence";
        public static final String FIELDS = "fields";
        public static final String ENTITIES = "entities";
        public static final String GEN_JSON = "genJson";
        public static final String STAGE_DATA = "stageData";
        public static final String HUMAN_DECISION = "humanDecision";
        public static final String HUMAN_OPERATOR = "humanOperator";
        public static final String HUMAN_REASON = "humanReason";
        public static final String PAUSED_BY_HUMAN = "pausedByHuman";
        public static final String CURRENT_ACTIVITY_TYPE = "currentActivityType";
        public static final String ROUTE_TO_ACTIVITY_ID = "routeToActivityId";
        public static final String BRANCH = "branch";
        public static final String FC_LOOP_HISTORY = "fcLoopHistory";

        private Working() {
        }
    }

    /** L4 记忆层。 */
    public static final class Memory {
        public static final String ROUND_ID = "roundId";
        public static final String SEQ = "seq";
        public static final String TURN_COUNT = "turnCount";
        public static final String SUMMARY = "summary";
        public static final String HISTORY_SUMMARY = "historySummary";
        public static final String SNAPSHOT_ID = "snapshotId";
        public static final String ROLLBACK_FROM = "rollbackFrom";
        public static final String LAST_KNOWLEDGE_RESULT = "lastKnowledgeResult";

        private Memory() {
        }
    }

    /** L5 知识与产出物层。 */
    public static final class Knowledge {
        public static final String ARTIFACTS = "artifacts";
        public static final String ATTACHMENT_REFS = "attachmentRefs";
        public static final String KNOWLEDGE_SCOPE = "knowledgeScope";
        public static final String KNOWLEDGE_SCOPE_ID = "knowledgeScopeId";
        public static final String RESOLUTION_REF = "resolutionRef";

        private Knowledge() {
        }
    }

    private static final Map<String, ContextLayer> LAYER_OF = buildLayerOf();

    private static Map<String, ContextLayer> buildLayerOf() {
        Map<String, ContextLayer> map = new LinkedHashMap<>();
        register(map, ContextLayer.IDENTITY,
                Identity.CORRELATION_ID, Identity.CONVERSATION_ID, Identity.PROCESS_INST_ID,
                Identity.ACTIVITY_INST_ID, Identity.TASK_ID, Identity.USER_ID,
                Identity.SCENE_GROUP_ID, Identity.SSE_ID, Identity.OWNER_ID, Identity.PARTICIPANTS);
        register(map, ContextLayer.RULE,
                Rule.SYSTEM_PROMPT, Rule.FLOW_DEFINITION_ID, Rule.FLOW_VERSION,
                Rule.ROUTING_RULES, Rule.REDLINE_WHEN, Rule.PERMISSION_POLICY);
        register(map, ContextLayer.SCENE,
                Scene.WORK_MODE, Scene.BUILD_LEVEL, Scene.BUILD_TIER, Scene.PROJECT_NAME,
                Scene.AUTO_SAVE, Scene.SCENE_TYPE, Scene.DESIGNER_ONLY, Scene.OPEN_MODE,
                Scene.REFRESH_STRATEGY);
        register(map, ContextLayer.WORKING,
                Working.QUERY, Working.INTENT, Working.COMPONENT_TYPE, Working.MODULE_NAME,
                Working.CONFIDENCE, Working.FIELDS, Working.ENTITIES, Working.GEN_JSON,
                Working.STAGE_DATA, Working.HUMAN_DECISION, Working.HUMAN_OPERATOR,
                Working.HUMAN_REASON, Working.PAUSED_BY_HUMAN, Working.CURRENT_ACTIVITY_TYPE,
                Working.ROUTE_TO_ACTIVITY_ID, Working.BRANCH, Working.FC_LOOP_HISTORY);
        register(map, ContextLayer.MEMORY,
                Memory.ROUND_ID, Memory.SEQ, Memory.TURN_COUNT, Memory.SUMMARY,
                Memory.HISTORY_SUMMARY, Memory.SNAPSHOT_ID, Memory.ROLLBACK_FROM,
                Memory.LAST_KNOWLEDGE_RESULT);
        register(map, ContextLayer.KNOWLEDGE,
                Knowledge.ARTIFACTS, Knowledge.ATTACHMENT_REFS, Knowledge.KNOWLEDGE_SCOPE,
                Knowledge.KNOWLEDGE_SCOPE_ID, Knowledge.RESOLUTION_REF);
        return Collections.unmodifiableMap(map);
    }

    private static void register(Map<String, ContextLayer> map, ContextLayer layer, String... keys) {
        for (String key : keys) {
            ContextLayer previous = map.put(key, layer);
            if (previous != null) {
                throw new ContextContractException("key.duplicate",
                        "上下文键重复登记: " + key + " 同时属于 " + previous + " 与 " + layer);
            }
        }
    }

    /**
     * 键的层归属。
     *
     * @return 归属层；未登记返回 {@code null}（调用方必须拒收）
     */
    public static ContextLayer layerOf(String key) {
        return key == null ? null : LAYER_OF.get(key.trim());
    }

    public static boolean isRegistered(String key) {
        return layerOf(key) != null;
    }

    /** 层归属的强制版本：未登记即抛出（用于写入路径的 fail-closed）。 */
    public static ContextLayer requireLayer(String key) {
        ContextLayer layer = layerOf(key);
        if (layer == null) {
            throw new ContextContractException("key.unregistered",
                    "未登记的上下文键（必须先在 ContextKey 归位）: " + key);
        }
        return layer;
    }

    /** 未登记键清单（供归位审计与门禁使用）。 */
    public static List<String> unregistered(Collection<String> keys) {
        List<String> result = new ArrayList<>();
        if (keys != null) {
            for (String key : keys) {
                if (!isRegistered(key)) {
                    result.add(key);
                }
            }
        }
        return result;
    }

    /** 已登记的键总数（供门禁断言）。 */
    public static int registeredCount() {
        return LAYER_OF.size();
    }

    public static Map<String, ContextLayer> registry() {
        return LAYER_OF;
    }
}
