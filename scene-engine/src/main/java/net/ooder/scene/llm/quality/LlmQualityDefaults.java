package net.ooder.scene.llm.quality;

/**
 * LLM 输出质量控制的集中阈值与分级 —— QC-4 / QC-5（2026-09-11）。
 *
 * <p><b>背景</b>：置信度阈值此前散落在各调用点（0.3/0.5/0.6/0.7/0.8/0.85…），
 * 且解析出的 {@code confidence} 多数**不被消费**（{@code PropertySmartFillController}
 * 写入后不做任何过滤/排序/分级）。本类作为单一常量源，并允许通过系统属性覆盖。</p>
 *
 * <p><b>分级语义（对齐文章《当 Agent 成为同事》原则三：低置信度不得静默落库）</b>：</p>
 * <ul>
 *   <li>{@link Grade#HIGH} —— 直接应用</li>
 *   <li>{@link Grade#MEDIUM} —— 标记为"建议"，需人工确认可见</li>
 *   <li>{@link Grade#LOW} —— 标记为"需确认"，不得静默落库</li>
 * </ul>
 *
 * @author ooder
 */
public final class LlmQualityDefaults {

    private LlmQualityDefaults() {
    }

    /** 携错误重生成的最大轮次（默认 2：首轮 + 2 次修复） */
    public static final int MAX_REPAIR_ROUNDS = intProp("ooder.llm.qc.maxRepairRounds", 2);

    /** 高置信度下界 */
    public static final double CONFIDENCE_HIGH = doubleProp("ooder.llm.qc.confidenceHigh", 0.8d);

    /** 中置信度下界 */
    public static final double CONFIDENCE_MEDIUM = doubleProp("ooder.llm.qc.confidenceMedium", 0.5d);

    /** 解析失败回退值的置信度（QC-7） */
    public static final double CONFIDENCE_FALLBACK_RAW = 0.3d;

    /** 置信度分级 */
    public enum Grade {
        /** 高：可直接应用 */
        HIGH,
        /** 中：标"建议" */
        MEDIUM,
        /** 低：标"需确认"（含缺失/解析失败） */
        LOW;

        public String code() {
            return name().toLowerCase();
        }

        /** 是否必须人工确认后才可落库 */
        public boolean needsConfirm() {
            return this == LOW;
        }

        /** 是否应作为"建议"呈现（非直接应用） */
        public boolean isSuggestion() {
            return this != HIGH;
        }
    }

    /**
     * 置信度 → 分级。缺失（null）按 LOW 处理（保守：不静默采用）。
     */
    public static Grade gradeOf(Double confidence) {
        if (confidence == null) return Grade.LOW;
        if (confidence >= CONFIDENCE_HIGH) return Grade.HIGH;
        if (confidence >= CONFIDENCE_MEDIUM) return Grade.MEDIUM;
        return Grade.LOW;
    }

    /** 阈值快照（供 /status 等只读端点暴露，满足"可查"） */
    public static String describe() {
        return "{maxRepairRounds=" + MAX_REPAIR_ROUNDS
                + ", confidenceHigh=" + CONFIDENCE_HIGH
                + ", confidenceMedium=" + CONFIDENCE_MEDIUM
                + ", confidenceFallbackRaw=" + CONFIDENCE_FALLBACK_RAW + "}";
    }

    private static int intProp(String key, int def) {
        return intProperty(key, def);
    }

    private static double doubleProp(String key, double def) {
        try {
            String v = System.getProperty(key);
            return (v == null || v.trim().isEmpty()) ? def : Double.parseDouble(v.trim());
        } catch (Exception e) {
            return def;
        }
    }

    /**
     * ★ QC-8(2026-09-11): 供各校验/重试步骤统一读取可配的整型阈值
     * （系统属性优先，非法值回落默认值）。
     */
    public static int intProperty(String key, int def) {
        try {
            String v = System.getProperty(key);
            return (v == null || v.trim().isEmpty()) ? def : Integer.parseInt(v.trim());
        } catch (Exception e) {
            return def;
        }
    }
}
