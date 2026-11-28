package net.ooder.scene.skill.knowledge.governance;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import net.ooder.scene.skill.knowledge.KnowledgeCandidate;
import net.ooder.sdk.llm.service.UnifiedLlmService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ★ T5(2026-09-15)：飞轮回流知识提炼器 —— 流程归档出口分流到候选池。
 *
 * <p>设计依据 {@code docs/agent-workflow-kb-unified-design-20260914.md} §2.7：</p>
 * <pre>
 * 活动级知识聚合 ──▶ 流程级 VFS（既有，不动）
 *         │
 *         └──▶ FlowKnowledgeRefiner（本类，LLM）
 *               输入：flowKnowledge（outputStructures / routingDecisions / originalQuery）
 *               输出：1~N 条候选知识（title/content/tags/qaPairs）
 *               ──▶ KnowledgeCandidate(sourceType=flow_archive) ──▶ 审核队列
 * </pre>
 *
 * <p><b>约束</b>（设计稿 §2.7）：</p>
 * <ol>
 *   <li>归档时**只产候选不直接入库** —— 审核闸门防污染；</li>
 *   <li>同一 {@code flowDefId} 的候选按 {@code originalQuery} **聚合去重**（不重复产，累加 occurrence）；</li>
 *   <li>同一流程实例重复归档**不重复产**（{@code sourceRef = processInstId} 幂等）。</li>
 * </ol>
 *
 * <p>不产候选的每种情形都写入 {@link RefineOutcome#getNotes()}：输入无实质内容、
 * LLM 不可用、LLM 返回非法 JSON、逐条校验不通过等 —— 不允许"静默什么也没发生"。</p>
 *
 * @author ooder
 * @since 2.4 (T5)
 */
public class FlowKnowledgeRefiner {

    private static final Logger log = LoggerFactory.getLogger(FlowKnowledgeRefiner.class);

    /** LLM 提炼条数上限（-Dkb.flywheel.max-candidates） */
    private static final int MAX_CANDIDATES = cfgInt("kb.flywheel.max-candidates", 3);

    /** 送入 LLM 的输入 JSON 上限字符数（-Dkb.flywheel.max-input-chars） */
    private static final int MAX_INPUT_CHARS = cfgInt("kb.flywheel.max-input-chars", 4000);

    /** 聚合去重时保留的实例引用上限（防止 metadata 无界增长） */
    private static final int MAX_MERGED_INSTANCES = 20;

    /** 候选 metadata 中的聚合实例列表键 */
    private static final String META_SOURCE_INSTANCES = "sourceProcessInstIds";

    private static final String SYSTEM_PROMPT =
        "你是知识库治理助手。把「一次流程执行」的结构化痕迹提炼为可复用的知识条目。\n" +
        "硬性要求：\n" +
        "1. 只依据用户提供的输入提炼，禁止臆造输入中不存在的事实；\n" +
        "2. 若输入信息不足以形成可复用知识，返回 {\"candidates\":[]}；\n" +
        "3. 只输出 JSON，不要任何解释性文字或 Markdown 代码围栏。\n" +
        "输出格式：{\"candidates\":[{\"title\":\"\",\"content\":\"\",\"tags\":[]," +
        "\"summary\":\"\",\"qaPairs\":[{\"q\":\"\",\"a\":\"\"}]}]}";

    private final KbGovernanceStore store;
    private final KnowledgeCandidateService candidateService;
    private final UnifiedLlmService llmService;

    public FlowKnowledgeRefiner(KbGovernanceStore store) {
        this(store, null, null);
    }

    public FlowKnowledgeRefiner(KbGovernanceStore store, KnowledgeCandidateService candidateService,
                                UnifiedLlmService llmService) {
        if (store == null) {
            throw new IllegalArgumentException("KbGovernanceStore 不能为空");
        }
        this.store = store;
        this.candidateService = candidateService;
        this.llmService = llmService;
    }

    // ==================== 对外入口 ====================

    /**
     * 提炼一次流程归档的知识痕迹 → 候选池。
     *
     * <p>不抛异常：归档是流程终态动作，提炼失败不能连带归档失败；
     * 所有跳过原因写入 notes。</p>
     *
     * @param command 提炼命令（processInstId 必填）
     * @return 提炼结果
     */
    public RefineOutcome refine(RefineCommand command) {
        long start = System.currentTimeMillis();
        RefineOutcome outcome = new RefineOutcome();
        try {
            refineInternal(command, outcome);
        } catch (Exception e) {
            outcome.addNote("提炼异常：" + e.getMessage());
            log.error("[FlowKnowledgeRefiner] 提炼异常: processInstId={}, err={}",
                    command != null ? command.getProcessInstId() : null, e.getMessage(), e);
        } finally {
            outcome.setElapsedMs(System.currentTimeMillis() - start);
        }
        return outcome;
    }

    private void refineInternal(RefineCommand command, RefineOutcome outcome) {
        if (command == null || isBlank(command.getProcessInstId())) {
            outcome.addNote("流程实例 ID 为空，无法提炼（processInstId 是幂等锚点）");
            return;
        }
        if (candidateService == null) {
            outcome.addNote("候选池服务不可用（未装配 KnowledgeCandidateService），未产出候选");
            return;
        }
        Map<String, Object> flowKnowledge = command.getFlowKnowledge();
        if (flowKnowledge == null || flowKnowledge.isEmpty()) {
            outcome.addNote("流程级知识为空，未产出候选");
            return;
        }

        String sourceRef = command.getProcessInstId();
        // 幂等①：同一流程实例重复归档不重复产候选
        List<KnowledgeCandidate> existingByInstance =
                store.findCandidatesBySource(KnowledgeCandidate.SOURCE_FLOW_ARCHIVE, sourceRef);
        if (existingByInstance != null && !existingByInstance.isEmpty()) {
            outcome.setDedupedCandidateIds(idsOf(existingByInstance));
            outcome.addNote("该流程实例已产出过候选（" + existingByInstance.size()
                    + " 条），按幂等跳过：processInstId=" + sourceRef);
            return;
        }

        String originalQuery = str(flowKnowledge.get("originalQuery"));
        // 实质内容闸门：只有归档元数据时不应请求 LLM（否则必然得到臆造知识，违背"防污染"）
        String substantive = substantiveInput(flowKnowledge);
        if (substantive == null) {
            outcome.addNote("流程级知识无实质内容（缺少 originalQuery / outputStructures / routingDecisions），未请求 LLM");
            return;
        }

        // 聚合去重②：同一 flowDefId + originalQuery 已有候选 → 累加 occurrence，不重复产
        KnowledgeCandidate aggregated = findAggregatable(command.getFlowDefId(), originalQuery);
        if (aggregated != null) {
            bumpOccurrence(aggregated, sourceRef);
            outcome.setDedupedCandidateIds(idsOf(List.of(aggregated)));
            outcome.addNote("同流程定义 + 同原始需求已有候选，按聚合去重（occurrence="
                    + aggregated.getMetadata().get("occurrence") + "），不重复产出：" + aggregated.getCandidateId());
            return;
        }

        if (llmService == null || !llmService.isAvailable()) {
            outcome.addNote("LLM 服务不可用（UnifiedLlmService 未装配或不可用），未产出候选");
            log.warn("[FlowKnowledgeRefiner] LLM 不可用，跳过提炼: processInstId={}, flowDefId={}",
                    sourceRef, command.getFlowDefId());
            return;
        }

        String userPrompt = buildPrompt(command, substantive);
        String raw;
        try {
            UnifiedLlmService.LlmResponse response = llmService.chat(SYSTEM_PROMPT, userPrompt);
            if (response == null || isBlank(response.getContent())) {
                outcome.addNote("LLM 返回空内容，未产出候选");
                return;
            }
            outcome.setLlmUsed(true);
            raw = response.getContent();
        } catch (Exception e) {
            outcome.addNote("LLM 调用失败：" + e.getMessage());
            log.warn("[FlowKnowledgeRefiner] LLM 调用失败: processInstId={}, err={}", sourceRef, e.getMessage());
            return;
        }

        List<KnowledgeCandidate> refined = parseCandidates(raw, outcome);
        if (refined.isEmpty()) {
            outcome.addNote("LLM 输出未通过校验（标题/正文必填），未产出候选");
            return;
        }
        int limit = Math.min(refined.size(), MAX_CANDIDATES);
        for (int i = 0; i < limit; i++) {
            KnowledgeCandidate candidate = refined.get(i);
            candidate.setKbId(command.getTargetKbId());
            candidate.setSourceType(KnowledgeCandidate.SOURCE_FLOW_ARCHIVE);
            candidate.setSourceRef(sourceRef);
            candidate.setState(KnowledgeCandidate.STATE_PENDING);
            candidate.setMetadata(buildMetadata(command, originalQuery));
            try {
                KnowledgeCandidate saved = candidateService.submit(candidate, null);
                outcome.addCandidateId(saved.getCandidateId());
            } catch (Exception e) {
                outcome.addNote("候选提交失败（" + candidate.getTitle() + "）：" + e.getMessage());
                log.warn("[FlowKnowledgeRefiner] 候选提交失败: title={}, err={}", candidate.getTitle(), e.getMessage());
            }
        }
        if (refined.size() > limit) {
            outcome.addNote("LLM 产出 " + refined.size() + " 条，超过上限 " + MAX_CANDIDATES + "，已截断");
        }
        log.info("[FlowKnowledgeRefiner] 提炼完成: processInstId={}, flowDefId={}, candidates={}",
                sourceRef, command.getFlowDefId(), outcome.getCandidateIds().size());
    }

    // ==================== 内部实现 ====================

    /** 返回可送入 LLM 的实质内容片段；无实质内容返回 null。 */
    private String substantiveInput(Map<String, Object> flowKnowledge) {
        Map<String, Object> substantive = new LinkedHashMap<>();
        for (String key : List.of("originalQuery", "projectId", "sceneGroupId", "mode",
                "outputStructures", "routingDecisions")) {
            Object v = flowKnowledge.get(key);
            if (v != null && !(v instanceof String && isBlank((String) v))) {
                substantive.put(key, v);
            }
        }
        if (substantive.isEmpty()) {
            return null;
        }
        String json = JSON.toJSONString(substantive);
        if (json.length() > MAX_INPUT_CHARS) {
            json = json.substring(0, MAX_INPUT_CHARS) + "…（已截断）";
        }
        return json;
    }

    /** 查找可聚合的已有候选：同 sourceType + 同 flowDefId + 同 originalQuery。 */
    private KnowledgeCandidate findAggregatable(String flowDefId, String originalQuery) {
        if (isBlank(flowDefId)) {
            return null;
        }
        List<KnowledgeCandidate> all = store.findAllCandidates();
        if (all == null) {
            return null;
        }
        for (KnowledgeCandidate c : all) {
            if (c == null || !KnowledgeCandidate.SOURCE_FLOW_ARCHIVE.equals(c.getSourceType())) {
                continue;
            }
            Map<String, Object> meta = c.getMetadata();
            if (meta == null) {
                continue;
            }
            if (!flowDefId.equals(str(meta.get("flowDefId")))) {
                continue;
            }
            if (!equalsNullable(originalQuery, str(meta.get("originalQuery")))) {
                continue;
            }
            return c;
        }
        return null;
    }

    /** 聚合去重：累加 occurrence + 记录最近实例（同一知识被多次归档即价值上升）。 */
    private void bumpOccurrence(KnowledgeCandidate candidate, String processInstId) {
        Map<String, Object> meta = candidate.getMetadata() != null
                ? candidate.getMetadata() : new HashMap<>();
        int occurrence = 1;
        Object old = meta.get("occurrence");
        if (old instanceof Number) {
            occurrence = ((Number) old).intValue();
        }
        occurrence = occurrence + 1;
        meta.put("occurrence", occurrence);
        meta.put("lastProcessInstId", processInstId);
        meta.put("lastArchivedAt", System.currentTimeMillis());
        @SuppressWarnings("unchecked")
        List<String> instances = meta.get(META_SOURCE_INSTANCES) instanceof List
                ? (List<String>) meta.get(META_SOURCE_INSTANCES) : new ArrayList<>();
        if (!instances.contains(processInstId) && instances.size() < MAX_MERGED_INSTANCES) {
            instances.add(processInstId);
        }
        meta.put(META_SOURCE_INSTANCES, instances);
        candidate.setMetadata(meta);
        candidate.setUpdatedAt(System.currentTimeMillis());
        store.saveCandidate(candidate);
        log.info("[FlowKnowledgeRefiner] 聚合去重命中: candidateId={}, occurrence={}",
                candidate.getCandidateId(), occurrence);
    }

    private Map<String, Object> buildMetadata(RefineCommand command, String originalQuery) {
        Map<String, Object> meta = new HashMap<>();
        meta.put("flowDefId", command.getFlowDefId());
        meta.put("processInstId", command.getProcessInstId());
        meta.put("originalQuery", originalQuery);
        meta.put("occurrence", 1);
        meta.put(META_SOURCE_INSTANCES, new ArrayList<>(List.of(command.getProcessInstId())));
        meta.put("refinedAt", System.currentTimeMillis());
        return meta;
    }

    private String buildPrompt(RefineCommand command, String substantiveJson) {
        StringBuilder sb = new StringBuilder();
        sb.append("## 流程定义\n").append(isBlank(command.getFlowDefId()) ? "-" : command.getFlowDefId()).append("\n\n");
        sb.append("## 流程实例\n").append(command.getProcessInstId()).append("\n\n");
        sb.append("## 归档结构化痕迹（flowKnowledge）\n```json\n").append(substantiveJson).append("\n```\n\n");
        sb.append("## 要求\n");
        sb.append("1. 提炼 1~").append(MAX_CANDIDATES).append(" 条可复用知识（信息不足则返回空数组）；\n");
        sb.append("2. title ≤ 40 字；content 用 Markdown，写清「什么场景下怎么做、依据是什么」；\n");
        sb.append("3. tags 为 2~5 个短标签；summary 一句话；qaPairs 用于后续评测，可为空数组；\n");
        sb.append("4. 只输出 JSON，格式：\n")
          .append("{\"candidates\":[{\"title\":\"\",\"content\":\"\",\"tags\":[],\"summary\":\"\",")
          .append("\"qaPairs\":[{\"q\":\"\",\"a\":\"\"}]}]}");
        return sb.toString();
    }

    /** 解析 LLM 输出：容忍代码围栏、裸数组、字段缺失；逐条校验 title/content 必填。 */
    private List<KnowledgeCandidate> parseCandidates(String raw, RefineOutcome outcome) {
        List<KnowledgeCandidate> result = new ArrayList<>();
        String json = stripCodeFence(raw);
        JSONArray array = null;
        try {
            if (json.startsWith("[")) {
                array = JSON.parseArray(json);
            } else {
                JSONObject object = JSON.parseObject(json);
                array = object != null ? object.getJSONArray("candidates") : null;
            }
        } catch (Exception e) {
            outcome.addNote("LLM 输出不是合法 JSON：" + e.getMessage());
            log.warn("[FlowKnowledgeRefiner] LLM 输出解析失败: {}", e.getMessage());
            return result;
        }
        if (array == null || array.isEmpty()) {
            outcome.addNote("LLM 判定输入不足以形成可复用知识（candidates 为空）");
            return result;
        }
        for (int i = 0; i < array.size(); i++) {
            JSONObject item = array.getJSONObject(i);
            if (item == null) {
                continue;
            }
            String title = str(item.get("title"));
            String content = str(item.get("content"));
            if (isBlank(title) || isBlank(content)) {
                outcome.addNote("第 " + (i + 1) + " 条候选缺少标题或正文，已丢弃");
                continue;
            }
            KnowledgeCandidate candidate = new KnowledgeCandidate();
            candidate.setTitle(title);
            candidate.setContent(content);
            candidate.setSummary(str(item.get("summary")));
            candidate.setTags(strList(item.getJSONArray("tags")));
            candidate.setQaPairs(qaPairs(item.getJSONArray("qaPairs")));
            result.add(candidate);
        }
        return result;
    }

    private static List<Map<String, Object>> qaPairs(JSONArray array) {
        List<Map<String, Object>> pairs = new ArrayList<>();
        if (array == null) {
            return pairs;
        }
        for (int i = 0; i < array.size(); i++) {
            JSONObject item = array.getJSONObject(i);
            if (item == null) {
                continue;
            }
            String q = str(item.get("q"));
            String a = str(item.get("a"));
            if (isBlank(q) || isBlank(a)) {
                continue;
            }
            Map<String, Object> pair = new LinkedHashMap<>();
            pair.put("q", q);
            pair.put("a", a);
            pairs.add(pair);
        }
        return pairs;
    }

    private static List<String> strList(JSONArray array) {
        List<String> list = new ArrayList<>();
        if (array == null) {
            return list;
        }
        for (int i = 0; i < array.size(); i++) {
            String v = str(array.get(i));
            if (!isBlank(v)) {
                list.add(v);
            }
        }
        return list;
    }

    private static String stripCodeFence(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.startsWith("```")) {
            int firstBreak = s.indexOf('\n');
            if (firstBreak > 0) {
                s = s.substring(firstBreak + 1);
            }
            if (s.endsWith("```")) {
                s = s.substring(0, s.length() - 3);
            }
            s = s.trim();
        }
        return s;
    }

    private static List<String> idsOf(List<KnowledgeCandidate> candidates) {
        List<String> ids = new ArrayList<>();
        for (KnowledgeCandidate c : candidates) {
            if (c != null && !isBlank(c.getCandidateId())) {
                ids.add(c.getCandidateId());
            }
        }
        return ids;
    }

    private static boolean equalsNullable(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    private static int cfgInt(String key, int def) {
        try {
            String v = System.getProperty(key);
            if (v != null && !v.trim().isEmpty()) {
                return Integer.parseInt(v.trim());
            }
        } catch (Exception ignored) {
            // 配置非法回落默认值
        }
        return def;
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    // ==================== 命令 / 结果 ====================

    /** 提炼命令 */
    public static class RefineCommand {
        private String processInstId;
        private String flowDefId;
        private Map<String, Object> flowKnowledge;
        private String targetKbId;

        public String getProcessInstId() { return processInstId; }
        public void setProcessInstId(String processInstId) { this.processInstId = processInstId; }

        public String getFlowDefId() { return flowDefId; }
        public void setFlowDefId(String flowDefId) { this.flowDefId = flowDefId; }

        public Map<String, Object> getFlowKnowledge() { return flowKnowledge; }
        public void setFlowKnowledge(Map<String, Object> flowKnowledge) { this.flowKnowledge = flowKnowledge; }

        public String getTargetKbId() { return targetKbId; }
        public void setTargetKbId(String targetKbId) { this.targetKbId = targetKbId; }
    }

    /** 提炼结果 */
    public static class RefineOutcome {
        private List<String> candidateIds = new ArrayList<>();
        private List<String> dedupedCandidateIds = new ArrayList<>();
        private List<String> notes = new ArrayList<>();
        private boolean llmUsed;
        private long elapsedMs;

        public List<String> getCandidateIds() { return candidateIds; }
        public void addCandidateId(String candidateId) {
            if (candidateId != null) {
                this.candidateIds.add(candidateId);
            }
        }

        public List<String> getDedupedCandidateIds() { return dedupedCandidateIds; }
        public void setDedupedCandidateIds(List<String> dedupedCandidateIds) {
            this.dedupedCandidateIds = dedupedCandidateIds;
        }

        public List<String> getNotes() { return notes; }
        public void addNote(String note) {
            if (note != null) {
                this.notes.add(note);
            }
        }

        public boolean isLlmUsed() { return llmUsed; }
        public void setLlmUsed(boolean llmUsed) { this.llmUsed = llmUsed; }

        public long getElapsedMs() { return elapsedMs; }
        public void setElapsedMs(long elapsedMs) { this.elapsedMs = elapsedMs; }
    }
}
