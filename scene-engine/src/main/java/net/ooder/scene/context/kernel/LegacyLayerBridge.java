package net.ooder.scene.context.kernel;

import net.ooder.sdk.context.ContextAddress;
import net.ooder.sdk.context.ContextBlobWriter;
import net.ooder.sdk.context.ContextContractException;
import net.ooder.sdk.context.ContextInvariants;
import net.ooder.sdk.context.ContextKey;
import net.ooder.sdk.context.ContextLayer;
import net.ooder.sdk.context.ContextRef;
import net.ooder.sdk.context.ContextScope;
import net.ooder.sdk.context.ContextSequence;
import net.ooder.sdk.context.ContextTimeline;
import net.ooder.sdk.context.MergeFunctions;
import net.ooder.sdk.context.MergeOp;
import net.ooder.sdk.context.VfsSegment;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * legacy 六层 → 新六层模型的**等价改写桥**（批 2：五层全部可表达）。
 *
 * <p>本类只回答三件事：legacy 层对应哪个新层、用哪个算子、落在哪个地址；并把"等价语义下的
 * 期望结果"一并给出，供影子比对严格校验。</p>
 *
 * <h3>等价改写表</h3>
 * <table>
 *   <caption>legacy 写入的等价改写</caption>
 *   <tr><th>legacy 层</th><th>新层</th><th>算子</th><th>地址</th><th>等价依据</th></tr>
 *   <tr><td>WORKING</td><td>L3 WORKING</td><td>{@code REPLACE}</td>
 *       <td>{@code instctx/{pid}/{aid}/working}</td><td>整层覆盖 ≡ 整体替换</td></tr>
 *   <tr><td>HISTORY</td><td>L4 MEMORY</td><td>{@code APPEND}</td>
 *       <td>{@code instctx/{pid}/{aid}/memory/{seq}}</td>
 *       <td><b>每次覆盖 = 一条新记忆快照</b>（新地址 + APPEND ⇒ 永不改写旧条目，即追加语义）</td></tr>
 *   <tr><td>KNOWLEDGE</td><td>L5 KNOWLEDGE</td><td>{@code APPEND}</td>
 *       <td>{@code instctx/{pid}/{aid}/knowledge/{内容指纹}}</td>
 *       <td><b>内容寻址</b>：同内容同地址（幂等），异内容新地址（不覆盖）；大正文转引用（I7）</td></tr>
 *   <tr><td>SYSTEM</td><td>L1 RULE</td><td>{@code REPLACE}</td>
 *       <td>{@code instctx/{pid}/_/rule/system}</td><td>L1 源分区：源内替换</td></tr>
 *   <tr><td>PROCESS</td><td>L1 RULE</td><td>{@code REPLACE}</td>
 *       <td>{@code instctx/{pid}/_/rule/process}</td><td>L1 源分区：源内替换</td></tr>
 *   <tr><td>EPHEMERAL</td><td>—</td><td>—</td><td>—</td><td><b>仍不可表达</b>（不持久化，无落盘语义）</td></tr>
 * </table>
 *
 * <h3>L1 多源合并</h3>
 * SYSTEM 与 PROCESS 写入**各自的源分区**，互不覆盖；读侧由
 * {@link net.ooder.sdk.context.ContextLayerAssembler} 按 {@link #ruleSourcePriority()}
 * 声明的优先级合成，冲突保留可见。
 */
public final class LegacyLayerBridge {

    /** 影子写入的责任主体标识。 */
    public static final String OWNER = "legacy:ContextLayerManager";

    /** legacy 无 correlationId 时的兜底前缀（批 6 起由真实 correlationId 取代）。 */
    public static final String CORRELATION_PREFIX = "legacy-shadow:";

    /** 流程级层在上下文地址中占位用的活动键。 */
    public static final String PROCESS_SCOPE_KEY = "_";

    /** legacy 层键常量（与 {@code net.ooder.scene.flow.persistence.ContextLayer} 的 key 一致）。 */
    public static final String KEY_SYSTEM = "system";
    public static final String KEY_PROCESS = "process";
    public static final String KEY_KNOWLEDGE = "knowledge";
    public static final String KEY_HISTORY = "history";
    public static final String KEY_WORKING = "working";
    public static final String KEY_EPHEMERAL = "ephemeral";

    /** L1 源名（= legacy 层键，保持可追溯）。 */
    public static final String SOURCE_SYSTEM = KEY_SYSTEM;
    public static final String SOURCE_PROCESS = KEY_PROCESS;

    private LegacyLayerBridge() {
    }

    /**
     * legacy 层键 → 新层归属（总是给出，供缺口报告展示"本该去哪一层"）。
     *
     * @return 未识别的 legacy 键返回 {@code null}
     */
    public static ContextLayer mapLayer(String legacyLayerKey) {
        if (legacyLayerKey == null) {
            return null;
        }
        switch (legacyLayerKey) {
            case KEY_SYSTEM:
            case KEY_PROCESS:
                return ContextLayer.RULE;
            case KEY_KNOWLEDGE:
                return ContextLayer.KNOWLEDGE;
            case KEY_HISTORY:
                return ContextLayer.MEMORY;
            case KEY_WORKING:
            case KEY_EPHEMERAL:
                return ContextLayer.WORKING;
            default:
                return null;
        }
    }

    /** L1 规则层的源优先级（先者优先，用于读侧多源合成）。 */
    public static List<String> ruleSourcePriority() {
        return Collections.unmodifiableList(Arrays.asList(SOURCE_SYSTEM, SOURCE_PROCESS));
    }

    /** 活动级上下文**层目录**地址（3 键，无 name）。 */
    public static ContextAddress layerFolder(String processInstId, String activityId, ContextLayer layer) {
        String scope = (activityId == null || activityId.trim().isEmpty()) ? PROCESS_SCOPE_KEY : activityId;
        return ContextAddress.of(VfsSegment.INST_CTX, processInstId, scope, layer.key());
    }

    /**
     * L1 规则层的**源分区地址**：{@code {ruleFolder}/{source}}。
     *
     * <p>写侧与读侧共用此构造，保证"写的哪一分区"与"读的哪一分区"永远一致。</p>
     */
    public static ContextAddress ruleSourceAddress(String processInstId, String source) {
        return layerFolder(processInstId, null, ContextLayer.RULE).appendKey(source);
    }

    /** 影子作用域：legacy 路径不带 correlationId，这里显式补一个可追溯的前缀标识。 */
    public static ContextScope shadowScope(String processInstId, String activityId) {
        return ContextScope.builder()
                .correlationId(CORRELATION_PREFIX + processInstId)
                .processInstId(processInstId)
                .activityInstId(activityId)
                .build();
    }

    /**
     * 生成等价改写计划。
     *
     * @param sequence    L4 追加序号分配器（HISTORY 必需；为 null 时 HISTORY 记不可表达）
     * @param blobWriter  L5 大正文落盘端口（KNOWLEDGE 含超长正文时必需）
     */
    public static LegacyWritePlan plan(String processInstId,
                                       String activityId,
                                       String legacyLayerKey,
                                       Map<String, Object> data,
                                       ContextSequence sequence,
                                       ContextBlobWriter blobWriter) {
        ContextLayer layer = mapLayer(legacyLayerKey);
        if (layer == null) {
            return LegacyWritePlan.notExpressible(legacyLayerKey, null, "未登记的 legacy 层键: " + legacyLayerKey);
        }
        Map<String, Object> payload = data == null
                ? Collections.<String, Object>emptyMap()
                : new LinkedHashMap<>(data);

        if (KEY_WORKING.equals(legacyLayerKey)) {
            // 整层覆盖 ≡ 整体替换（L3 允许 REPLACE）
            return LegacyWritePlan.of(legacyLayerKey, ContextLayer.WORKING, MergeOp.REPLACE,
                    layerFolder(processInstId, activityId, ContextLayer.WORKING), payload, null, -1L);
        }

        if (KEY_HISTORY.equals(legacyLayerKey)) {
            if (sequence == null) {
                return LegacyWritePlan.notExpressible(legacyLayerKey, ContextLayer.MEMORY,
                        "L4 追加语义需要序号分配器（ContextSequence），当前未装配");
            }
            ContextAddress folder = layerFolder(processInstId, activityId, ContextLayer.MEMORY);
            long seq = sequence.next(folder);
            ContextAddress entry = ContextTimeline.entryAddress(folder, seq);
            // 序号随文档一同写入（读侧与取证需要），期望视图亦含该键 → 比对保持严格
            Map<String, Object> withSeq = new LinkedHashMap<>(payload);
            withSeq.put(ContextKey.Memory.SEQ, seq);
            return LegacyWritePlan.of(legacyLayerKey, ContextLayer.MEMORY, MergeOp.APPEND,
                    entry, withSeq, null, seq);
        }

        if (KEY_KNOWLEDGE.equals(legacyLayerKey)) {
            ContextAddress folder = layerFolder(processInstId, activityId, ContextLayer.KNOWLEDGE);
            SplitResult split = splitInlineBody(payload, blobWriter, folder);
            if (!split.supported) {
                return LegacyWritePlan.notExpressible(legacyLayerKey, ContextLayer.KNOWLEDGE, split.reason);
            }
            // 内容寻址：同内容 → 同地址（幂等），异内容 → 新地址（不覆盖）
            String contentKey = MergeFunctions.fingerprint(split.values, split.refs).substring(0, 12);
            ContextAddress entry = folder.appendKey(contentKey);
            return LegacyWritePlan.of(legacyLayerKey, ContextLayer.KNOWLEDGE, MergeOp.APPEND,
                    entry, split.values, split.refs, -1L);
        }

        if (KEY_SYSTEM.equals(legacyLayerKey) || KEY_PROCESS.equals(legacyLayerKey)) {
            // L1 源分区：源内替换，源间互不覆盖（多源合并的前提）
            return LegacyWritePlan.of(legacyLayerKey, ContextLayer.RULE, MergeOp.REPLACE,
                    ruleSourceAddress(processInstId, legacyLayerKey), payload, null, -1L);
        }

        return LegacyWritePlan.notExpressible(legacyLayerKey, layer,
                "legacy EPHEMERAL 不持久化，无对应落盘语义");
    }

    /** 兼容旧签名：不带序号/落盘端口（HISTORY/KNOWLEDGE 含大正文时记不可表达）。 */
    public static LegacyWritePlan plan(String processInstId,
                                       String activityId,
                                       String legacyLayerKey,
                                       Map<String, Object> data) {
        return plan(processInstId, activityId, legacyLayerKey, data, null, null);
    }

    /**
     * 把超长内联正文抽成引用（不变式 I7）。
     *
     * <p>无落盘端口且存在超长正文时，返回不可支持（附精确原因），而不是让写入被
     * I7 拒绝后表现为无解释的差异。</p>
     */
    private static SplitResult splitInlineBody(Map<String, Object> payload,
                                               ContextBlobWriter blobWriter,
                                               ContextAddress folder) {
        Map<String, Object> values = new LinkedHashMap<>();
        List<ContextRef> refs = new ArrayList<>();
        for (Map.Entry<String, Object> entry : payload.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof CharSequence
                    && ((CharSequence) value).length() > ContextInvariants.MAX_INLINE_CHARS) {
                if (blobWriter == null) {
                    return SplitResult.unsupported("L5 禁止内联正文（键 " + entry.getKey() + " 长度 "
                            + ((CharSequence) value).length() + " > " + ContextInvariants.MAX_INLINE_CHARS
                            + "），需装配 ContextBlobWriter 先落盘为引用");
                }
                try {
                    refs.add(blobWriter.write(folder, value.toString(), null));
                } catch (ContextContractException e) {
                    return SplitResult.unsupported("落盘引用失败: " + e.code() + " " + e.getMessage());
                }
                continue;
            }
            if (value != null) {
                values.put(entry.getKey(), value);
            }
        }
        return SplitResult.supported(values, refs);
    }

    private static final class SplitResult {
        private final boolean supported;
        private final String reason;
        private final Map<String, Object> values;
        private final List<ContextRef> refs;

        private SplitResult(boolean supported, String reason, Map<String, Object> values, List<ContextRef> refs) {
            this.supported = supported;
            this.reason = reason;
            this.values = values;
            this.refs = refs;
        }

        static SplitResult supported(Map<String, Object> values, List<ContextRef> refs) {
            return new SplitResult(true, null, values, refs);
        }

        static SplitResult unsupported(String reason) {
            return new SplitResult(false, reason, null, null);
        }
    }
}
