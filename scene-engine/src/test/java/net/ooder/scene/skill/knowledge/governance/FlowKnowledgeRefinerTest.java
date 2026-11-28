package net.ooder.scene.skill.knowledge.governance;

import net.ooder.scene.skill.knowledge.KnowledgeCandidate;
import net.ooder.sdk.llm.service.LlmService;
import net.ooder.sdk.llm.service.UnifiedLlmService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ T5 飞轮回流提炼器测试（设计稿 §2.7）。
 *
 * <p>覆盖三条硬约束与全部"不产候选"的可见性：</p>
 * <ol>
 *   <li>只产候选不直接入库（候选状态 PENDING、kbId 可为空、不落 Document）；</li>
 *   <li>同 flowDefId + 同 originalQuery 聚合去重（occurrence 累加、不重复请求 LLM）；</li>
 *   <li>同 processInstId 幂等（重复归档不重复产）；</li>
 *   <li>输入无实质内容 / LLM 不可用 / LLM 非法输出 → 明确写入 notes，不静默。</li>
 * </ol>
 */
class FlowKnowledgeRefinerTest {

    private static final String FLOW_DEF = "kb-maintain-pipeline";
    private static final String QUERY = "帮我沉淀这份材料";

    @TempDir
    Path tempDir;

    private JsonKbGovernanceStore store;
    private KnowledgeCandidateServiceImpl candidateService;
    private TestLlm llm;

    @BeforeEach
    void setUp() {
        store = new JsonKbGovernanceStore(tempDir.toString(), false, 0);
        store.initialize();
        candidateService = new KnowledgeCandidateServiceImpl(store, null);
        llm = new TestLlm();
    }

    @AfterEach
    void tearDown() {
        store.close();
    }

    // ==================== 正向：产出候选 ====================

    @Test
    @DisplayName("归档提炼：产出 flow_archive 候选（PENDING、带血缘、qaPairs/tags 解析）")
    void refineProducesCandidates() {
        llm.content = "{\"candidates\":[" +
            "{\"title\":\"知识沉淀三步法\",\"content\":\"## 步骤\\n1. 解析\\n2. 提炼\\n3. 审核\"," +
            "\"tags\":[\"知识库\",\"流程\"],\"summary\":\"沉淀材料的标准动作\"," +
            "\"qaPairs\":[{\"q\":\"如何沉淀材料？\",\"a\":\"解析→提炼→审核\"}]}," +
            "{\"title\":\"审核闸门\",\"content\":\"候选必须人工审核后才入库\",\"tags\":[\"治理\"]," +
            "\"summary\":\"防污染\",\"qaPairs\":[]}," +
            "{\"title\":\"缺正文\",\"content\":\"\",\"tags\":[]}" +
            "]}";
        FlowKnowledgeRefiner refiner = new FlowKnowledgeRefiner(store, candidateService, llm.asService());
        FlowKnowledgeRefiner.RefineOutcome outcome = refiner.refine(command("pi-1", FLOW_DEF, fullKnowledge()));

        assertEquals(2, outcome.getCandidateIds().size(), "缺正文的第 3 条应被丢弃");
        assertTrue(outcome.isLlmUsed());
        assertTrue(outcome.getNotes().stream().anyMatch(n -> n.contains("缺少标题或正文")));

        List<KnowledgeCandidate> all = store.findAllCandidates();
        assertEquals(2, all.size());
        KnowledgeCandidate first = byTitle(all, "知识沉淀三步法");
        assertEquals(KnowledgeCandidate.SOURCE_FLOW_ARCHIVE, first.getSourceType());
        assertEquals("pi-1", first.getSourceRef(), "sourceRef 必须是流程实例（幂等锚点）");
        assertEquals(KnowledgeCandidate.STATE_PENDING, first.getState(), "只产候选，状态必须停在 PENDING");
        assertEquals(FLOW_DEF, first.getMetadata().get("flowDefId"));
        assertEquals(QUERY, first.getMetadata().get("originalQuery"));
        assertEquals(1, first.getMetadata().get("occurrence"));
        assertEquals(List.of("知识库", "流程"), first.getTags());
        assertEquals(1, first.getQaPairs().size());
        assertEquals("如何沉淀材料？", first.getQaPairs().get(0).get("q"));
    }

    @Test
    @DisplayName("归档提炼：容忍 Markdown 代码围栏与裸数组输出")
    void refineToleratesLlmFormatNoise() {
        llm.content = "```json\n[{\"title\":\"裸数组\",\"content\":\"正文\",\"tags\":[]}]\n```";
        FlowKnowledgeRefiner refiner = new FlowKnowledgeRefiner(store, candidateService, llm.asService());

        FlowKnowledgeRefiner.RefineOutcome outcome = refiner.refine(command("pi-fence", FLOW_DEF, fullKnowledge()));

        assertEquals(1, outcome.getCandidateIds().size());
        assertEquals("裸数组", store.findAllCandidates().get(0).getTitle());
    }

    // ==================== 幂等与聚合去重 ====================

    @Test
    @DisplayName("幂等：同一流程实例重复归档不重复产候选，且不再次请求 LLM")
    void refineIsIdempotentByProcessInstance() {
        llm.content = oneCandidate("知识A");
        FlowKnowledgeRefiner refiner = new FlowKnowledgeRefiner(store, candidateService, llm.asService());

        FlowKnowledgeRefiner.RefineOutcome first = refiner.refine(command("pi-2", FLOW_DEF, fullKnowledge()));
        int callsAfterFirst = llm.calls;
        FlowKnowledgeRefiner.RefineOutcome second = refiner.refine(command("pi-2", FLOW_DEF, fullKnowledge()));

        assertEquals(1, first.getCandidateIds().size());
        assertTrue(second.getCandidateIds().isEmpty());
        assertEquals(1, second.getDedupedCandidateIds().size());
        assertTrue(second.getNotes().stream().anyMatch(n -> n.contains("已产出过候选")));
        assertEquals(callsAfterFirst, llm.calls, "幂等命中时不应再请求 LLM");
        assertEquals(1, store.findAllCandidates().size());
    }

    @Test
    @DisplayName("聚合去重：同 flowDefId + 同 originalQuery 累加 occurrence，不重复产候选")
    void refineAggregatesByFlowDefAndQuery() {
        llm.content = oneCandidate("知识B");
        FlowKnowledgeRefiner refiner = new FlowKnowledgeRefiner(store, candidateService, llm.asService());

        refiner.refine(command("pi-3a", FLOW_DEF, fullKnowledge()));
        int callsAfterFirst = llm.calls;
        FlowKnowledgeRefiner.RefineOutcome second = refiner.refine(command("pi-3b", FLOW_DEF, fullKnowledge()));

        assertTrue(second.getCandidateIds().isEmpty());
        assertEquals(1, second.getDedupedCandidateIds().size());
        assertEquals(callsAfterFirst, llm.calls, "聚合去重命中时不应再请求 LLM");
        List<KnowledgeCandidate> all = store.findAllCandidates();
        assertEquals(1, all.size(), "只应有一条候选");
        assertEquals(2, all.get(0).getMetadata().get("occurrence"));
        assertEquals("pi-3b", all.get(0).getMetadata().get("lastProcessInstId"));
        @SuppressWarnings("unchecked")
        List<String> instances = (List<String>) all.get(0).getMetadata().get("sourceProcessInstIds");
        assertEquals(List.of("pi-3a", "pi-3b"), instances);
    }

    @Test
    @DisplayName("聚合去重：同 flowDefId 但不同 originalQuery → 各产候选")
    void refineDoesNotAggregateDifferentQueries() {
        llm.content = oneCandidate("知识C");
        FlowKnowledgeRefiner refiner = new FlowKnowledgeRefiner(store, candidateService, llm.asService());

        refiner.refine(command("pi-4a", FLOW_DEF, fullKnowledge()));
        refiner.refine(command("pi-4b", FLOW_DEF, knowledge("另一个需求", Map.of("layoutType", "grid"))));

        assertEquals(2, store.findAllCandidates().size());
    }

    // ==================== 不产候选的可见性 ====================

    @Test
    @DisplayName("输入无实质内容：不请求 LLM，notes 说明原因")
    void skipsWhenNoSubstantiveInput() {
        FlowKnowledgeRefiner refiner = new FlowKnowledgeRefiner(store, candidateService, llm.asService());
        Map<String, Object> thin = new LinkedHashMap<>();
        thin.put("_archivedAt", System.currentTimeMillis());
        thin.put("_activityCount", 5);
        thin.put("_processInstId", "pi-5");

        FlowKnowledgeRefiner.RefineOutcome outcome = refiner.refine(command("pi-5", FLOW_DEF, thin));

        assertTrue(outcome.getCandidateIds().isEmpty());
        assertFalse(outcome.isLlmUsed());
        assertEquals(0, llm.calls, "无实质内容时不应请求 LLM（否则必然臆造）");
        assertTrue(outcome.getNotes().stream().anyMatch(n -> n.contains("无实质内容")));
        assertEquals(0, store.findAllCandidates().size());
    }

    @Test
    @DisplayName("LLM 不可用：留痕跳过，不产候选")
    void notesWhenLlmUnavailable() {
        FlowKnowledgeRefiner refiner = new FlowKnowledgeRefiner(store, candidateService, null);

        FlowKnowledgeRefiner.RefineOutcome outcome = refiner.refine(command("pi-6", FLOW_DEF, fullKnowledge()));

        assertTrue(outcome.getCandidateIds().isEmpty());
        assertTrue(outcome.getNotes().stream().anyMatch(n -> n.contains("LLM 服务不可用")));
        assertEquals(0, store.findAllCandidates().size());
    }

    @Test
    @DisplayName("LLM 输出非法 JSON / 空候选：留痕，不产候选")
    void notesWhenLlmOutputInvalid() {
        llm.content = "这不是 JSON";
        FlowKnowledgeRefiner refiner = new FlowKnowledgeRefiner(store, candidateService, llm.asService());
        FlowKnowledgeRefiner.RefineOutcome invalid = refiner.refine(command("pi-7", FLOW_DEF, fullKnowledge()));
        assertTrue(invalid.getCandidateIds().isEmpty());
        assertTrue(invalid.getNotes().stream().anyMatch(n -> n.contains("不是合法 JSON")));

        llm.content = "{\"candidates\":[]}";
        FlowKnowledgeRefiner.RefineOutcome empty = refiner.refine(command("pi-8", FLOW_DEF, fullKnowledge()));
        assertTrue(empty.getCandidateIds().isEmpty());
        assertTrue(empty.getNotes().stream().anyMatch(n -> n.contains("candidates 为空")));
        assertEquals(0, store.findAllCandidates().size());
    }

    @Test
    @DisplayName("候选数超上限：截断并留痕")
    void truncatesToMaxCandidates() {
        StringBuilder sb = new StringBuilder("{\"candidates\":[");
        for (int i = 0; i < 5; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"title\":\"候选").append(i).append("\",\"content\":\"正文").append(i).append("\"}");
        }
        sb.append("]}");
        llm.content = sb.toString();
        FlowKnowledgeRefiner refiner = new FlowKnowledgeRefiner(store, candidateService, llm.asService());

        FlowKnowledgeRefiner.RefineOutcome outcome = refiner.refine(command("pi-9", FLOW_DEF, fullKnowledge()));

        assertEquals(3, outcome.getCandidateIds().size(), "默认上限 3 条");
        assertTrue(outcome.getNotes().stream().anyMatch(n -> n.contains("超过上限")));
    }

    // ==================== 辅助 ====================

    private FlowKnowledgeRefiner.RefineCommand command(String processInstId, String flowDefId,
                                                       Map<String, Object> knowledge) {
        FlowKnowledgeRefiner.RefineCommand command = new FlowKnowledgeRefiner.RefineCommand();
        command.setProcessInstId(processInstId);
        command.setFlowDefId(flowDefId);
        command.setFlowKnowledge(knowledge);
        return command;
    }

    /** 贴近真实归档产物的 flowKnowledge（含 originalQuery + outputStructures + routingDecisions）。 */
    private Map<String, Object> fullKnowledge() {
        return knowledge(QUERY, Map.of("componentType", "form", "fieldCount", 6, "layoutType", "grid"));
    }

    private Map<String, Object> knowledge(String query, Map<String, Object> outputStructure) {
        Map<String, Object> knowledge = new LinkedHashMap<>();
        knowledge.put("originalQuery", query);
        knowledge.put("outputStructures", new ArrayList<>(List.of(outputStructure)));
        knowledge.put("routingDecisions", new ArrayList<>(List.of(
            Map.of("branch", "kbm_llm_refine", "activityId", "kbm_llm_refine"))));
        knowledge.put("_archivedAt", System.currentTimeMillis());
        knowledge.put("_processInstId", "pi-x");
        return knowledge;
    }

    private static String oneCandidate(String title) {
        return "{\"candidates\":[{\"title\":\"" + title + "\",\"content\":\"正文\",\"tags\":[\"t\"]," +
            "\"summary\":\"s\",\"qaPairs\":[{\"q\":\"q1\",\"a\":\"a1\"}]}]}";
    }

    private static KnowledgeCandidate byTitle(List<KnowledgeCandidate> candidates, String title) {
        for (KnowledgeCandidate c : candidates) {
            if (title.equals(c.getTitle())) {
                return c;
            }
        }
        throw new AssertionError("候选不存在: " + title);
    }

    /** UnifiedLlmService 测试替身：仅关心 isAvailable 与 chat 两个入口，避免实现 15 个空方法。 */
    private static class TestLlm {
        String content = "{\"candidates\":[]}";
        int calls = 0;

        UnifiedLlmService asService() {
            return (UnifiedLlmService) Proxy.newProxyInstance(
                UnifiedLlmService.class.getClassLoader(),
                new Class<?>[]{UnifiedLlmService.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "isAvailable":
                            return true;
                        case "chat":
                            calls++;
                            LlmService.LlmResponse response = new LlmService.LlmResponse();
                            response.setContent(content);
                            return response;
                        case "toString":
                            return "TestLlm";
                        default:
                            return defaultValue(method.getReturnType());
                    }
                });
        }
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive() || type == void.class) {
            return null;
        }
        if (type == boolean.class) {
            return false;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == double.class) {
            return 0d;
        }
        if (type == float.class) {
            return 0f;
        }
        return (byte) 0;
    }
}
