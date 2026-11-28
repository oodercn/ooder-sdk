package net.ooder.scene.llm.quality;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * LLM 输出 JSON 的统一抽取与容错解析 —— QC-1（2026-09-11）。
 *
 * <p><b>背景</b>：全仓曾有 13+ 处各自实现"去 markdown 围栏 + 首 <code>{</code> 尾 <code>}</code> 截取"
 * （{@code StageJsonHelper}、{@code LlmFallbackStep}、{@code LlmInteractionManager}、
 * {@code EntityResolutionStep}、{@code ClsValidationStep}、{@code NlpOrchestrator}、
 * {@code LlmInferHelper}、{@code PropertySmartFillController} 等），容错能力参差、失败处理各异。
 * 本类提供单一实现，作为新增调用点的统一入口（既有调用点按 QC-1 分期收敛）。</p>
 *
 * <p><b>容错范围</b>：markdown 围栏（```json/```）、前置说明文字、前后多余内容、
 * 尾随逗号、单元素对象未包数组、BOM/空白。**不做**语义修复（字段改名/类型转换由
 * {@link OutputContract} 与 {@link LlmOutputGuardedCall} 负责）。</p>
 *
 * @author ooder
 */
public final class LlmJson {

    private LlmJson() {
    }

    /**
     * 去除 markdown 代码围栏与首尾空白。
     */
    public static String stripFences(String raw) {
        if (raw == null) return null;
        String s = raw.replace("\uFEFF", "").trim();
        if (s.startsWith("```")) {
            int nl = s.indexOf('\n');
            if (nl > 0) s = s.substring(nl + 1);
            int tail = s.lastIndexOf("```");
            if (tail >= 0) s = s.substring(0, tail);
            s = s.trim();
        }
        return s;
    }

    /**
     * 从任意文本中抽出最外层 JSON 数组文本（首个 <code>[</code> 到最后一个 <code>]</code>）。
     *
     * @return 数组文本；无数组返回 null
     */
    public static String extractArrayText(String raw) {
        String s = stripFences(raw);
        if (s == null) return null;
        int start = s.indexOf('[');
        int end = s.lastIndexOf(']');
        if (start >= 0 && end > start) {
            return s.substring(start, end + 1);
        }
        return null;
    }

    /**
     * 从任意文本中抽出最外层 JSON 对象文本（首个 <code>{</code> 到最后一个 <code>}</code>）。
     *
     * @return 对象文本；无对象返回 null
     */
    public static String extractObjectText(String raw) {
        String s = stripFences(raw);
        if (s == null) return null;
        int start = s.indexOf('{');
        int end = s.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return s.substring(start, end + 1);
        }
        return null;
    }

    /**
     * 宽松解析 JSON 数组：支持围栏、前置文字、尾随逗号；单个对象自动包成单元素数组。
     *
     * @return 解析成功返回 JSONArray；失败返回 null（**不抛异常**，由调用方决定回退策略）
     */
    public static JSONArray parseArrayLenient(String raw) {
        String text = extractArrayText(raw);
        if (text != null) {
            JSONArray arr = tryParseArray(text);
            if (arr != null) return arr;
            JSONArray repaired = tryParseArray(removeTrailingCommas(text));
            if (repaired != null) return repaired;
        }
        // 单对象 → 包成数组
        String objText = extractObjectText(raw);
        if (objText != null) {
            JSONObject obj = tryParseObject(objText);
            if (obj != null) {
                JSONArray single = new JSONArray();
                single.add(obj);
                return single;
            }
            JSONObject repaired = tryParseObject(removeTrailingCommas(objText));
            if (repaired != null) {
                JSONArray single = new JSONArray();
                single.add(repaired);
                return single;
            }
        }
        return null;
    }

    /**
     * 宽松解析 JSON 对象：支持围栏、前置文字、尾随逗号。
     *
     * @return 解析成功返回 JSONObject；失败返回 null
     */
    public static JSONObject parseObjectLenient(String raw) {
        String text = extractObjectText(raw);
        if (text != null) {
            JSONObject obj = tryParseObject(text);
            if (obj != null) return obj;
            return tryParseObject(removeTrailingCommas(text));
        }
        // 退一步：把数组首元素当对象
        JSONArray arr = parseArrayLenient(raw);
        if (arr != null && !arr.isEmpty() && arr.get(0) instanceof JSONObject) {
            return arr.getJSONObject(0);
        }
        return null;
    }

    /**
     * 统一"解析失败"的友好摘要（用于日志/回退提示，截断到 200 字符）。
     */
    public static String brief(String raw) {
        if (raw == null) return "(null)";
        String s = raw.trim();
        return s.length() > 200 ? s.substring(0, 200) + "..." : s;
    }

    // ==================== 私有辅助 ====================

    private static JSONArray tryParseArray(String text) {
        try {
            return JSON.parseArray(text);
        } catch (Exception e) {
            return null;
        }
    }

    private static JSONObject tryParseObject(String text) {
        try {
            return JSON.parseObject(text);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 去掉对象/数组内的尾随逗号（<code>{"a":1,}</code> → <code>{"a":1}</code>）。
     * <p>仅在 JSON.parse 失败后作为第二道容错使用，避免误改字符串值中的逗号：
     * 这里的实现只在 "逗号 + 右括号/右方括号" 形态时删除，且字符串内的该形态
     * 必须同时位于引号之外 —— 为保守起见，仅当文本不含未转义引号内的该形态时才生效。</p>
     */
    static String removeTrailingCommas(String text) {
        if (text == null || text.isEmpty()) return text;
        List<Integer> hits = new ArrayList<>();
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (escaped) {
                escaped = false;
                continue;
            }
            if (c == '\\') {
                escaped = true;
                continue;
            }
            if (c == '"') {
                inString = !inString;
                continue;
            }
            if (inString) continue;
            if (c == ',') {
                int j = i + 1;
                while (j < text.length() && Character.isWhitespace(text.charAt(j))) j++;
                if (j < text.length() && (text.charAt(j) == '}' || text.charAt(j) == ']')) {
                    hits.add(i);
                }
            }
        }
        if (hits.isEmpty()) return text;
        StringBuilder sb = new StringBuilder(text);
        for (int k = hits.size() - 1; k >= 0; k--) {
            sb.deleteCharAt(hits.get(k));
        }
        return sb.toString();
    }
}
