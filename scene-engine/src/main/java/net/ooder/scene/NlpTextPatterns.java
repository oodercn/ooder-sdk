package net.ooder.scene;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

public final class NlpTextPatterns {

    private NlpTextPatterns() {}

    public static final String[] VERB_PREFIXES = {
        "帮我", "帮忙", "给我", "撰写", "创建", "生成", "制作",
        "设计", "构建", "添加", "写", "做", "画", "弄", "搞"
    };

    public static final String[] QUANTIFIER_PREFIXES = {
        "一个", "一份", "一套", "一张", "一些"
    };

    public static final String[] POLITE_PREFIXES = {
        "请"
    };

    private static final String[] POLITE_FOLLOWING_VERBS = {
        "帮", "给", "让", "为", "来", "做", "写", "画", "创", "生",
        "设", "构", "添", "制", "打", "开", "查", "看", "找", "说",
        "告", "解", "修", "调", "安", "配", "启", "停", "发", "送",
        "深", "严", "详", "精", "仔", "认", "专", "重", "再"
    };

    public static final String[] SYSTEM_SUFFIXES = {
        "系统", "平台", "模块", "应用", "方案"
    };

    public static final String[] CONJUNCTIONS = {
        "包含", "包括", "以及", "加上", "配套", "还有", "有"
    };

    public static final String[] SHORT_CONJUNCTIONS = {
        "和", "与", "及"
    };

    public static final String[] FUNCTION_WORDS = {
        "包含", "包括", "一个", "一份", "一套", "和", "与", "及", "有"
    };

    public static final String[] LLM_TRIGGER_KEYWORDS = {
        "深入", "严格", "详细", "精确", "仔细", "认真", "专业",
        "重新分析", "重新理解", "重新识别", "再分析", "再理解",
        "不对", "错了", "不是", "不对的", "不正确",
        "更详细", "更精确", "更严格", "更深入",
        "语义", "理解", "分析", "推理", "判断",
        // ★ 疑问/投诉/否定模式 — 复杂上下文输入必须走LLM而非本地关键词匹配
        "为什么", "为什么没", "为什么没有", "怎么没", "怎么没有", "为啥", "为啥没",
        "检查", "排查", "看看", "查看一下", "是不是", "难道",
        "而不是", "却", "反而", "怎会", "怎么会",
        "没有在", "没有加", "没有添加", "没加上", "不见了", "消失了"
    };

    public static final String[] LLM_INTENSIFY_KEYWORDS = {
        "深入", "严格", "详细", "精确", "仔细", "专业",
        "更详细", "更精确", "更严格", "更深入"
    };

    public static final String LIST_PUNCTUATION = "，,、；;";

    public static final Pattern VERB_PREFIX_PATTERN = buildVerbPrefixPattern();

    public static final Pattern QUANTIFIER_PREFIX_PATTERN = buildQuantifierPrefixPattern();

    public static final Pattern SYSTEM_SUFFIX_PATTERN = Pattern.compile(
        "(" + String.join("|", SYSTEM_SUFFIXES) + ")$");

    public static final Pattern PUNCTUATION_SUFFIX_PATTERN = Pattern.compile("[，。！？,!?]+$");

    public static final Pattern BOUNDARY_DE_PATTERN = Pattern.compile("(.{2,})的(.{2,})");

    private static final String[] SHORT_CONJ_COMPOUND_PREFIXES = {
        "温", "饱", "平", "谐", "睦", "善", "缓", "柔", "总", "附",
        "违", "調", "應", "共", "相", "不", "微", "强", "综", "契"
    };

    private static final String[] SHORT_CONJ_COMPOUND_SUFFIXES = {
        "平", "谐", "睦", "善", "缓", "柔", "解", "声", "约", "局",
        "面", "风", "气", "谈", "议", "约", "唱", "好", "合", "亲"
    };

    public static String stripVerbPrefix(String text) {
        if (text == null || text.isEmpty()) return text;
        String result = text;
        for (int i = 0; i < 3; i++) {
            String prev = result;
            result = VERB_PREFIX_PATTERN.matcher(result).replaceFirst("");
            result = QUANTIFIER_PREFIX_PATTERN.matcher(result).replaceFirst("");
            result = stripPolitePrefix(result);
            if (result.equals(prev)) break;
        }
        return result.trim();
    }

    private static String stripPolitePrefix(String text) {
        for (String polite : POLITE_PREFIXES) {
            if (text.startsWith(polite)) {
                String after = text.substring(polite.length()).trim();
                if (!after.isEmpty()) {
                    char firstChar = after.charAt(0);
                    for (String verb : POLITE_FOLLOWING_VERBS) {
                        if (verb.charAt(0) == firstChar) {
                            return after;
                        }
                    }
                }
            }
        }
        return text;
    }

    public static String stripSystemSuffix(String text) {
        if (text == null || text.isEmpty()) return text;
        String result = SYSTEM_SUFFIX_PATTERN.matcher(text).replaceAll("").trim();
        if (result.equals(text)) {
            for (String suffix : SYSTEM_SUFFIXES) {
                int idx = result.indexOf(suffix);
                while (idx >= 0) {
                    String after = result.substring(idx + suffix.length());
                    if (after.isEmpty() || LIST_PUNCTUATION.indexOf(after.charAt(0)) >= 0
                        || after.startsWith("包含") || after.startsWith("包括")
                        || after.startsWith("，") || after.startsWith(",")) {
                        result = result.substring(0, idx) + after;
                        break;
                    }
                    idx = result.indexOf(suffix, idx + suffix.length());
                }
            }
        }
        return result.trim();
    }

    public static String cleanCaption(String caption) {
        if (caption == null || caption.trim().isEmpty()) return caption;
        String cleaned = caption;

        // ★ 关键修复：截取到首个标点/换行/括号，避免整段描述文本被当作caption
        // 例如："员工信息录入表单页面（FormLayout），表单标题为..." → "员工信息录入表单页面"
        int cutIndex = cleaned.length();
        for (int i = 0; i < cleaned.length(); i++) {
            char c = cleaned.charAt(i);
            if (c == '\n' || c == '\r' || c == '，' || c == ',' || c == '。' || c == '.'
                || c == '（' || c == '(' || c == '：' || c == ':' || c == '；' || c == ';'
                || c == '—' || c == '-' || c == '！' || c == '!') {
                cutIndex = i;
                break;
            }
        }
        if (cutIndex < cleaned.length()) {
            cleaned = cleaned.substring(0, cutIndex).trim();
        }
        // caption最多保留20个字符
        if (cleaned.length() > 20) {
            cleaned = cleaned.substring(0, 20);
        }

        for (String word : CONJUNCTIONS) {
            cleaned = cleaned.replace(word, "");
        }

        cleaned = removeShortConjunctions(cleaned);

        cleaned = BOUNDARY_DE_PATTERN.matcher(cleaned).replaceAll("$1$2");

        cleaned = PUNCTUATION_SUFFIX_PATTERN.matcher(cleaned).replaceAll("");
        cleaned = cleaned.trim();
        return cleaned.isEmpty() ? caption : cleaned;
    }

    public static String cleanModuleName(String name) {
        return cleanCaption(name);
    }

    public static boolean isConjunctionContext(String text, String conjunction, int position) {
        return isConjunctionContext(text, conjunction, position, 1);
    }

    public static boolean isConjunctionContext(String text, String conjunction, int position, int minContextLen) {
        if (position < 0 || position >= text.length()) return false;

        String before = text.substring(0, position);
        String after = text.substring(position + conjunction.length());

        if (before.isEmpty() || after.isEmpty()) return false;

        int meaningfulBefore = 0;
        for (char c : before.toCharArray()) {
            if (Character.isLetterOrDigit(c)) meaningfulBefore++;
        }
        int meaningfulAfter = 0;
        for (char c : after.toCharArray()) {
            if (Character.isLetterOrDigit(c)) meaningfulAfter++;
        }

        if (meaningfulBefore < minContextLen || meaningfulAfter < minContextLen) return false;

        if (conjunction.length() == 1 && isCompoundWord(text, conjunction, position)) {
            return false;
        }

        return true;
    }

    private static boolean isCompoundWord(String text, String conjunction, int position) {
        if (position > 0) {
            char prevChar = text.charAt(position - 1);
            for (String suffix : SHORT_CONJ_COMPOUND_SUFFIXES) {
                if (conjunction.equals(suffix) && position + 1 < text.length()) {
                    return true;
                }
            }
            for (String prefix : SHORT_CONJ_COMPOUND_PREFIXES) {
                if (String.valueOf(prevChar).equals(prefix)) {
                    return true;
                }
            }
        }
        if (position + conjunction.length() < text.length()) {
            char nextChar = text.charAt(position + conjunction.length());
            for (String suffix : SHORT_CONJ_COMPOUND_SUFFIXES) {
                if (String.valueOf(nextChar).equals(suffix)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static List<String> splitByConjunctions(String text) {
        return splitByConjunctions(text, true);
    }

    public static List<String> splitByConjunctions(String text, boolean includePunctuation) {
        if (text == null || text.isEmpty()) return Arrays.asList(text);

        List<SplitPoint> splitPoints = new java.util.ArrayList<>();

        for (String conj : CONJUNCTIONS) {
            int idx = 0;
            while ((idx = text.indexOf(conj, idx)) != -1) {
                if (isConjunctionContext(text, conj, idx, 1)) {
                    addSplitPoint(splitPoints, idx, conj.length());
                }
                idx += conj.length();
            }
        }

        for (String conj : SHORT_CONJUNCTIONS) {
            int idx = 0;
            while ((idx = text.indexOf(conj, idx)) != -1) {
                if (isConjunctionContext(text, conj, idx, 2)) {
                    addSplitPoint(splitPoints, idx, conj.length());
                }
                idx += conj.length();
            }
        }

        if (includePunctuation) {
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (LIST_PUNCTUATION.indexOf(c) >= 0) {
                    addSplitPoint(splitPoints, i, 1);
                }
            }
        }

        splitPoints.sort((a, b) -> Integer.compare(a.position, b.position));

        List<String> parts = new java.util.ArrayList<>();
        int lastEnd = 0;
        for (SplitPoint sp : splitPoints) {
            if (sp.position > lastEnd) {
                String part = text.substring(lastEnd, sp.position).trim();
                if (!part.isEmpty()) parts.add(part);
            }
            lastEnd = sp.position + sp.length;
        }
        if (lastEnd < text.length()) {
            String part = text.substring(lastEnd).trim();
            if (!part.isEmpty()) parts.add(part);
        }

        return parts.size() > 1 ? parts : Arrays.asList(text);
    }

    private static void addSplitPoint(List<SplitPoint> splitPoints, int position, int length) {
        for (SplitPoint sp : splitPoints) {
            if (position >= sp.position && position < sp.position + sp.length) {
                return;
            }
            if (sp.position >= position && sp.position < position + length) {
                return;
            }
        }
        splitPoints.add(new SplitPoint(position, length));
    }

    private static String removeShortConjunctions(String text) {
        String result = text;
        for (String conj : SHORT_CONJUNCTIONS) {
            int idx;
            while ((idx = result.indexOf(conj)) != -1) {
                if (isConjunctionContext(result, conj, idx, 2)) {
                    result = result.substring(0, idx) + result.substring(idx + conj.length());
                } else {
                    break;
                }
            }
        }
        return result;
    }

    private static Pattern buildVerbPrefixPattern() {
        Arrays.sort(VERB_PREFIXES, (a, b) -> Integer.compare(b.length(), a.length()));
        return Pattern.compile("^(" + String.join("|", VERB_PREFIXES) + ")\\s*");
    }

    private static Pattern buildQuantifierPrefixPattern() {
        Arrays.sort(QUANTIFIER_PREFIXES, (a, b) -> Integer.compare(b.length(), a.length()));
        return Pattern.compile("^(" + String.join("|", QUANTIFIER_PREFIXES) + ")\\s*");
    }

    public static boolean containsLlmTrigger(String query) {
        if (query == null || query.isEmpty()) return false;
        for (String keyword : LLM_TRIGGER_KEYWORDS) {
            if (query.contains(keyword)) return true;
        }
        return false;
    }

    public static boolean containsIntensifySignal(String query) {
        if (query == null || query.isEmpty()) return false;
        for (String keyword : LLM_INTENSIFY_KEYWORDS) {
            if (query.contains(keyword)) return true;
        }
        return false;
    }

    public static String extractSemanticCore(String query) {
        if (query == null || query.isEmpty()) return "";  // ★ P11 fix: return "" instead of null to prevent NPE in callers
        String core = stripVerbPrefix(query);
        core = stripSystemSuffix(core);
        core = cleanCaption(core);
        return core.isEmpty() ? query : core;
    }

    static class SplitPoint {
        final int position;
        final int length;
        SplitPoint(int position, int length) {
            this.position = position;
            this.length = length;
        }
    }
}
