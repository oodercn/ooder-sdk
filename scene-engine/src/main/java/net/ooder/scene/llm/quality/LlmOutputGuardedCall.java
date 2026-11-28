package net.ooder.scene.llm.quality;

import com.alibaba.fastjson2.JSONArray;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * LLM 输出"解析 → 校验 → 修复 → 回退"的守卫式调用 —— QC-3（2026-09-11）。
 *
 * <p><b>背景</b>：全仓仅 2 处实现了"携失败重生成"（{@code ClsValidationStep.LlmRegeneration}
 * 与 {@code FunctionCallingLoopExecutor} 的无动作引导重调），其余调用点解析失败即
 * {@code return null} / 返回默认值 / 提示人工。设计期（智能填充/LLM增强）更是完全没有质量循环。</p>
 *
 * <p><b>本类固化五段式</b>：</p>
 * <pre>
 * LLM 原文 → (1)解析(LlmJson) → (2)校验(OutputContract) →
 *            (3)修复(携错误清单重生成, 最多 N 轮) → (4)评分(调用方按 confidence 分级) →
 *            (5)回退(返回 ok=false + reason，绝不静默采用)
 * </pre>
 *
 * @author ooder
 */
public final class LlmOutputGuardedCall {

    private static final Logger log = LoggerFactory.getLogger(LlmOutputGuardedCall.class);

    private LlmOutputGuardedCall() {
    }

    /**
     * LLM 调用回调（由调用方注入具体的 LLM 客户端，避免本类依赖具体服务）。
     */
    public interface LlmCaller {
        /**
         * @return LLM 原始文本
         */
        String call(String systemPrompt, String userPrompt) throws Exception;
    }

    /**
     * 守卫式调用结果。
     */
    public static final class Result {
        /** 是否通过解析 + 校验 */
        public boolean ok;
        /** 通过校验的数组（ok=false 时为 null） */
        public JSONArray value;
        /** 最后一轮的 LLM 原文（ok=false 时供 QC-7 回退展示） */
        public String raw;
        /** 实际调用轮次（1 = 首次即通过） */
        public int attempts;
        /** 最终失败原因（人类可读，可直接进面板 reason） */
        public String reason;
        /** 最终错误清单（携带给重生成 prompt，也供可见化） */
        public List<String> errors = new ArrayList<>();
    }

    /**
     * 守卫式调用（数组契约）。
     *
     * @param caller       LLM 调用
     * @param systemPrompt 系统提示词
     * @param userPrompt   用户提示词（修复轮会在此追加"错误清单"）
     * @param itemContract 数组元素契约（null = 不做字段校验，只做解析）
     * @param maxRounds    最大修复轮次（&lt;0 时取 {@link LlmQualityDefaults#MAX_REPAIR_ROUNDS}）
     */
    public static Result callArray(LlmCaller caller, String systemPrompt, String userPrompt,
                                   OutputContract itemContract, int maxRounds) {
        Result r = new Result();
        int rounds = maxRounds < 0 ? LlmQualityDefaults.MAX_REPAIR_ROUNDS : maxRounds;
        String currentUserPrompt = userPrompt;
        String lastRaw = null;
        List<String> lastErrors = new ArrayList<>();

        for (int attempt = 1; attempt <= rounds + 1; attempt++) {
            r.attempts = attempt;
            String raw;
            try {
                raw = caller.call(systemPrompt, currentUserPrompt);
            } catch (Exception e) {
                r.ok = false;
                r.reason = "LLM 调用异常: " + e.getMessage();
                r.errors = new ArrayList<>(lastErrors);
                log.warn("[LlmQC] LLM 调用异常 (attempt={}): {}", attempt, e.getMessage());
                return r;
            }
            lastRaw = raw;
            r.raw = raw;

            JSONArray arr = LlmJson.parseArrayLenient(raw);
            if (arr == null) {
                lastErrors = new ArrayList<>();
                lastErrors.add("输出不是可解析的 JSON 数组");
                log.warn("[LlmQC] 解析失败 (attempt={}/{}), content={}", attempt, rounds + 1, LlmJson.brief(raw));
            } else if (itemContract != null) {
                lastErrors = itemContract.validateAll(arr);
                if (lastErrors.isEmpty()) {
                    r.ok = true;
                    r.value = arr;
                    r.reason = null;
                    return r;
                }
                log.warn("[LlmQC] 契约校验失败 (attempt={}/{}): {}", attempt, rounds + 1, lastErrors);
            } else {
                r.ok = true;
                r.value = arr;
                r.reason = null;
                return r;
            }

            if (attempt <= rounds) {
                currentUserPrompt = appendRepairInstruction(userPrompt, lastRaw, lastErrors);
            }
        }

        r.ok = false;
        r.reason = "达到最大修复轮次(" + rounds + ")仍未通过校验：" + String.join("；", lastErrors);
        r.errors = lastErrors;
        log.warn("[LlmQC] 放弃并回退: {}", r.reason);
        return r;
    }

    /**
     * 构造"携错误重生成"的用户提示词：原文 + 错误清单 + 硬性修正要求。
     */
    static String appendRepairInstruction(String baseUserPrompt, String lastRaw, List<String> errors) {
        StringBuilder sb = new StringBuilder();
        sb.append(baseUserPrompt == null ? "" : baseUserPrompt).append("\n\n");
        sb.append("===== 上一次输出未通过校验 =====\n");
        sb.append("上一次输出：\n").append(lastRaw == null ? "(空)" : lastRaw).append("\n\n");
        sb.append("校验发现的错误：\n");
        for (int i = 0; i < errors.size(); i++) {
            sb.append(i + 1).append(". ").append(errors.get(i)).append("\n");
        }
        sb.append("\n请仅修正上述问题后重新输出完整的 JSON 数组，不要输出任何其他文字。\n");
        return sb.toString();
    }
}
