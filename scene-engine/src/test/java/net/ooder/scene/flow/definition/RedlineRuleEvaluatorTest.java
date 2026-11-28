package net.ooder.scene.flow.definition;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ★ C18 红线阈值 DSL（{@code config.redlineWhen}）求值测试 —— 金额 / 对外承诺 → 强制人工。
 *
 * <p>锁定 {@link RedlineRuleEvaluator} 的三条语义：</p>
 * <ol>
 *   <li>未配置 → 不命中（存量定义零回归）；</li>
 *   <li>可求值 → 按结果；变量缺失 / 非数值参与数值比较 → 不命中；</li>
 *   <li>表达式语法非法 → <b>命中</b>（fail-closed：配置写错不能反而把红线关掉）。</li>
 * </ol>
 *
 * <p>金额类断言刻意覆盖千分位、货币符号、负数、精度边界与字符串型金额——财务落库金额常为
 * 字符串（Excel 单元格 / JSON 文本）或带格式（{@code 120,000.00}），解析口径不一致会导致
 * "红线静默失效"，这是本类存在的首要理由。</p>
 */
@DisplayName("C18 红线阈值 DSL：金额/对外承诺 → 强制人工")
class RedlineRuleEvaluatorTest {

    private final RedlineRuleEvaluator evaluator = new RedlineRuleEvaluator();

    // ===== 用例基础设施 =====

    /** 构造 context（偶数个参数：key, value） */
    private Map<String, Object> ctx(Object... kv) {
        Map<String, Object> c = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            c.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return c;
    }

    private boolean hit(String expr, Object... kv) {
        return evaluator.matches(expr, ctx(kv));
    }

    private RedlineRuleEvaluator.Result result(String expr, Object... kv) {
        return evaluator.evaluate(expr, ctx(kv));
    }

    // ===== 语义 ①：未配置 =====

    @Test
    @DisplayName("① 未配置（null/空串/纯空白）→ 不命中且非降级（存量零回归）")
    void blank_expression_not_matched() {
        for (String expr : new String[]{null, "", "   ", "\t"}) {
            RedlineRuleEvaluator.Result r = evaluator.evaluate(expr, ctx("amount", 999999));
            assertFalse(r.isMatched(), "未配置红线不得命中: [" + expr + "]");
            assertFalse(r.isDegraded(), "未配置不是降级");
            assertEquals("未配置红线条件", r.getReason());
        }
    }

    @Test
    @DisplayName("① context 为 null → 不抛异常且不命中")
    void null_context_safe() {
        assertFalse(evaluator.matches("amount > 50000", null));
    }

    // ===== 语义 ②-a：金额阈值（主路径）=====

    @Test
    @DisplayName("② amount > 50000：严格大于，临界值不命中")
    void greater_than_is_strict() {
        assertFalse(hit("amount > 50000", "amount", 49999), "49999 不超阈值");
        assertFalse(hit("amount > 50000", "amount", 50000), "临界值不命中（> 为严格大于）");
        assertTrue(hit("amount > 50000", "amount", 50001), "50001 超阈值");
    }

    @Test
    @DisplayName("② amount >= 50000：临界值命中；amount >= 50000 的 49999.99 不命中")
    void greater_or_equal_boundary() {
        assertTrue(hit("amount >= 50000", "amount", 50000));
        assertFalse(hit("amount >= 50000", "amount", 49999.99));
    }

    @Test
    @DisplayName("② amount < / <= 阈值（小额红线 / 反向阈值）")
    void less_than_variants() {
        assertTrue(hit("amount < 100", "amount", 99));
        assertFalse(hit("amount < 100", "amount", 100), "< 为严格小于");
        assertTrue(hit("amount <= 100", "amount", 100));
        assertFalse(hit("amount <= 100", "amount", 100.01));
    }

    @Test
    @DisplayName("② 字符串型金额：千分位 / 货币符号 / 下划线分隔均可解析")
    void formatted_amount_strings() {
        assertTrue(hit("amount > 50000", "amount", "120,000.00"), "千分位字符串金额");
        assertTrue(hit("amount >= 50000", "amount", "￥50000"), "人民币符号");
        assertTrue(hit("amount >= 50000", "amount", "¥50_000"), "下划线分隔 + ￥ 变体");
        assertTrue(hit("amount >= 50000", "amount", "$50000"), "美元符号");
        assertFalse(hit("amount > 50000", "amount", "12,000.00"), "千分位小额不应命中");
    }

    @Test
    @DisplayName("② 负数与小数精度：BigDecimal 语义，0.10 与 0.1 等值")
    void negative_and_decimal_precision() {
        assertTrue(hit("amount < -100", "amount", -150), "负数阈值");
        assertTrue(hit("amount < -100", "amount", "-150.5"), "负数字符串");
        assertFalse(hit("amount > 0.1", "amount", 0.10), "0.10 与 0.1 数值等值（不得因浮点误差命中）");
        assertTrue(hit("amount > 0.1", "amount", 0.1000001), "略高于阈值的精度边界");
        assertTrue(hit("amount > 50000", "amount", new BigDecimal("50000.000001")), "BigDecimal 直接入参");
    }

    @Test
    @DisplayName("② 等值/不等：数值按数值比较，字符串按文本比较")
    void equality_variants() {
        assertTrue(hit("amount == 50000", "amount", "50000.00"), "数值等值：50000.00 == 50000");
        assertFalse(hit("amount == 50000", "amount", 50001));
        assertTrue(hit("amount != 50000", "amount", 50001));
        assertTrue(hit("currency != 'CNY'", "currency", "USD"), "字符串不等命中");
        assertFalse(hit("currency != 'CNY'", "currency", "CNY"), "币种相符不命中");
        assertTrue(hit("currency == \"CNY\"", "currency", "CNY"), "双引号字面量");
    }

    @Test
    @DisplayName("② 阈值两侧都可是变量（amount > threshold）")
    void variable_on_both_sides() {
        assertTrue(hit("amount > threshold", "amount", 60000, "threshold", "50000"));
        assertFalse(hit("amount > threshold", "amount", 40000, "threshold", 50000));
    }

    @Test
    @DisplayName("② 反向写法（字面量在左）自动翻转：50000 < amount ≡ amount > 50000")
    void literal_on_left_is_flipped() {
        assertTrue(hit("50000 < amount", "amount", 60000));
        assertFalse(hit("50000 < amount", "amount", 40000), "50000 < 40000 为假");
        assertFalse(hit("50000 > amount", "amount", 60000), "50000 > 60000 为假");
        assertTrue(hit("50000 > amount", "amount", 40000));
        assertTrue(hit("'CNY' == currency", "currency", "CNY"), "字符串字面量在左（等值对称）");
    }

    // ===== 语义 ②-b：缺失 / 非数值 → 不命中 =====

    @Test
    @DisplayName("② 变量缺失 → 不命中（不抛异常，不因此升级红线）")
    void missing_variable_not_matched() {
        RedlineRuleEvaluator.Result r = result("missingAmount > 1");
        assertFalse(r.isMatched(), "变量缺失不是红线");
        assertFalse(r.isDegraded(), "缺失属正常求值，不是语法降级");
        assertTrue(r.getReason().contains("缺失"), "依据里应标注取值缺失: " + r.getReason());
    }

    @Test
    @DisplayName("② context 的 _ 前缀变体回退（_amount 可被 amount 读到）")
    void underscore_prefix_fallback() {
        assertTrue(hit("amount > 50", "_amount", 100), "按 HumanBehaviorKeys.CTX_PREFIX 约定回退");
        assertFalse(hit("amount > 50", "_amount", 10));
    }

    @Test
    @DisplayName("② 变量存在但非数值参与数值比较 → 不命中（无法判定不升级）")
    void non_numeric_variable_not_matched() {
        assertFalse(hit("name > 1", "name", "张三"));
        assertFalse(hit("remark >= 0", "remark", "无备注"));
    }

    // ===== 语义 ②-c：逻辑组合 =====

    @Test
    @DisplayName("② && 全部成立才命中（金额超限 + 币种相符）")
    void logical_and() {
        assertTrue(hit("amount > 50000 && currency == 'CNY'", "amount", 120000, "currency", "CNY"));
        assertFalse(hit("amount > 50000 && currency == 'CNY'", "amount", 120000, "currency", "USD"),
            "金额命中但币种不符 → 不命中");
        assertFalse(hit("amount > 50000 && currency == 'CNY'", "amount", 1000, "currency", "CNY"));
    }

    @Test
    @DisplayName("② || 短路，且 && 优先级高于 ||")
    void logical_or_precedence() {
        assertTrue(hit("amount > 50000 || urgent", "amount", 1, "urgent", true), "|| 右侧成立");
        // 若 || 优先于 &&，则 (amount>1) && (currency=='CNY' || urgent) → amount>1=false → 不命中
        // 本断言要求 && 优先：金额不成立 → 第一部分 false；第二部分 urgent=true → 命中
        assertTrue(hit("amount > 1 && currency == 'CNY' || urgent",
            "amount", 0, "currency", "USD", "urgent", true), "&& 必须优先于 ||");
        assertFalse(hit("amount > 1 && currency == 'CNY' || urgent",
            "amount", 0, "currency", "USD", "urgent", false));
    }

    @Test
    @DisplayName("② 外层括号可剥离（(a) && (b)）")
    void parentheses_supported() {
        assertTrue(hit("(amount > 50000) && (currency == 'CNY')",
            "amount", 60000, "currency", "CNY"));
        assertFalse(hit("(amount > 50000) && (currency == 'CNY')",
            "amount", 60000, "currency", "USD"));
        assertTrue(hit("((amount >= 50000))", "amount", 50000), "多层括号");
    }

    @Test
    @DisplayName("② 裸变量真值判定（对外承诺标记）")
    void bare_variable_truthiness() {
        assertTrue(hit("commitment", "commitment", true));
        assertTrue(hit("commitment", "commitment", "true"));
        assertTrue(hit("commitment", "commitment", "Y"), "非空标记视为真");
        assertTrue(hit("commitment", "commitment", "CG-2026-001"), "承诺编号视为真");
        assertTrue(hit("commitment", "commitment", 1));
        assertFalse(hit("commitment", "commitment", false));
        assertFalse(hit("commitment", "commitment", "false"));
        assertFalse(hit("commitment", "commitment", "null"));
        assertFalse(hit("commitment", "commitment", 0), "数字 0 为假");
        assertFalse(hit("commitment", "commitment", ""), "空串为假");
        assertFalse(hit("commitment"), "变量缺失为假");
    }

    @Test
    @DisplayName("② 空白容错：多余空格与全角空格")
    void whitespace_tolerance() {
        assertTrue(hit("  amount   >   50000  ", "amount", 60000));
        assertTrue(hit("amount\u3000>\u300050000", "amount", 60000), "全角空格归一");
        assertTrue(hit("amount>50000", "amount", 60000), "无空格亦可");
    }

    // ===== 语义 ③：非法表达式 fail-closed =====

    @Test
    @DisplayName("③ 语法非法 → 命中（fail-closed）+ degraded=true，绝不静默关闭红线")
    void invalid_expression_fails_closed() {
        String[] invalid = {
            "amount >>> 5",        // 多余运算符
            "amount >",            // 缺阈值
            "amount > 50000 &&",   // 悬空逻辑符
            "currency == ",        // 缺右值
            "amount > abc",        // 阈值不是数字且不是变量
            "amount 50000",        // 缺运算符
            "amount >= > 5"        // 运算符重复（阈值不可解析）
        };
        for (String expr : invalid) {
            RedlineRuleEvaluator.Result r = result(expr, "amount", 100, "currency", "CNY");
            assertTrue(r.isMatched(), "非法表达式必须按红线处理(fail-closed): " + expr);
            assertTrue(r.isDegraded(), "应标记为降级: " + expr);
            assertTrue(r.getReason().contains("无法解析"), "依据应说明原因: " + r.getReason());
        }
    }

    @Test
    @DisplayName("③ 正常求值不是降级（degraded=false）")
    void normal_evaluation_not_degraded() {
        assertFalse(result("amount > 50000", "amount", 60000).isDegraded());
        assertFalse(result("amount > 50000", "amount", 1000).isDegraded());
    }

    @Test
    @DisplayName("③ 语法非法必须与数据无关：左变量缺失时同样 fail-closed（部署产物真机验证暴露）")
    void invalid_expression_fails_closed_even_when_left_variable_missing() {
        // 真机（部署产物 + 8104 JVM）用例：ctx 里没有 query，此前会先短路成"未命中"，把写错的表达式静默放行
        for (String expr : new String[]{"query >>> 5", "missing >>> 5", "@@@ > 5", "amount > >>5"}) {
            RedlineRuleEvaluator.Result r = result(expr, "other", 1);
            assertTrue(r.isMatched(), "左变量缺失时非法表达式仍必须按红线处理: " + expr);
            assertTrue(r.isDegraded(), "应标记为降级: " + expr);
        }
        // 与数据无关：同一非法表达式在"变量存在"时同样 fail-closed
        assertTrue(result("query >>> 5", "query", 1).isMatched());
    }

    @Test
    @DisplayName("③ 左值=数据（缺失不升级）；右值=阈值（不可解析则 fail-closed）—— 二者语义不同")
    void data_missing_vs_threshold_unresolvable() {
        // 反向写法「50000 < amount」：amount 是数据，缺失 → 未命中（不升级）
        RedlineRuleEvaluator.Result reversed = result("50000 < amount");
        assertFalse(reversed.isMatched(), "右值(数据)未定义 → 数据缺失，不升级红线");
        assertFalse(reversed.isDegraded(), "数据缺失不是语法降级");

        // 正向「amount > threshold」：threshold 是阈值，未定义 → 无法判定 → fail-closed
        RedlineRuleEvaluator.Result unresolved = result("amount > threshold", "amount", 60000);
        assertTrue(unresolved.isMatched(), "阈值不可解析 → 保守按红线处理");
        assertTrue(unresolved.isDegraded());
        assertTrue(unresolved.getReason().contains("阈值不是数字"), unresolved.getReason());
    }

    // ===== 依据（reason）可解释性 =====

    @Test
    @DisplayName("reason 携带「表达式 + 结论 + 变量实际值」，供前端解释为什么必须人工")
    void reason_carries_evidence() {
        RedlineRuleEvaluator.Result hit = result("amount > 50000", "amount", 120000);
        assertTrue(hit.getReason().contains("命中红线"), hit.getReason());
        assertTrue(hit.getReason().contains("amount=120000"), "应带实际取值: " + hit.getReason());

        RedlineRuleEvaluator.Result miss = result("amount > 50000", "amount", 1000);
        assertTrue(miss.getReason().contains("未命中"), miss.getReason());
        assertTrue(miss.getReason().contains("amount=1000"), "应带实际取值: " + miss.getReason());
    }

    @Test
    @DisplayName("evaluate 不修改传入 context（纯函数）")
    void does_not_mutate_context() {
        Map<String, Object> c = new HashMap<>();
        c.put("amount", 120000);
        Map<String, Object> before = new LinkedHashMap<>(c);
        evaluator.evaluate("amount > 50000 && currency == 'CNY'", c);
        assertEquals(before, c);
    }
}
