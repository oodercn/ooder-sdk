package net.ooder.scene.flow.expression;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ★ 2026-11-08（流程权限窗口）：流程表达式校验/预览接口。
 *
 * <p>前端属性面板的 fx 编辑器直接消费本接口。权威实现是 {@link FlowExpressionEvaluator} ——
 * 与运行时路由条件、权限表达式、字段权限表达式<b>同一套语法</b>，避免"编辑器说通过、
 * 运行时不认"的两套解析器漂移。</p>
 *
 * <p><b>错误策略</b>：表达式语法/未知函数错误通过 {@code valid=false + message + position}
 * 返回给编辑器做定位；非表达式错误（如后端缺陷）照常抛出 500，不降级为"校验通过"。</p>
 */
@RestController
@RequestMapping("/api/bpm/flow-expression")
public class FlowExpressionController {

    /** 函数与变量提示（供编辑器展示，不参与求值）。 */
    @GetMapping("/hints")
    public ResponseEntity<Map<String, Object>> hints() {
        List<Map<String, String>> functions = new ArrayList<>();
        for (Map.Entry<String, String> e : FlowExpressionEvaluator.FUNCTIONS.entrySet()) {
            Map<String, String> item = new LinkedHashMap<>();
            item.put("name", e.getKey());
            item.put("description", e.getValue());
            functions.add(item);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("operators", List.of(
                "+ - * / %", "== != > >= < <=", "&& || !", "in", "( )", "${变量}", "中文全角运算符可识别"));
        body.put("functions", functions);
        body.put("variables", List.of(
                "form.<字段>", "form.<字段>.<子字段>", "user.id", "user.roles", "userId", "roles",
                "instance.id", "instance.context.<键>", "activity.id", "activity.performer"));
        return ResponseEntity.ok(body);
    }

    /** 语法校验：只解析结构，不依赖运行数据。 */
    @PostMapping("/validate")
    public ResponseEntity<Map<String, Object>> validate(@RequestBody Map<String, Object> body) {
        Object raw = body == null ? null : body.get("expression");
        String expression = raw == null ? null : String.valueOf(raw);
        FlowExpressionEvaluator.ValidationResult result = FlowExpressionEvaluator.validate(expression);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("valid", result.isValid());
        out.put("message", result.getMessage());
        out.put("position", result.getPosition());
        out.put("variables", new ArrayList<>(result.getVariables()));
        return ResponseEntity.ok(out);
    }

    /** 求值预览：表达式 + 上下文 -> 原始结果（供用户确认权限/路由判定）。 */
    @PostMapping("/preview")
    @SuppressWarnings("unchecked")
    public ResponseEntity<Map<String, Object>> preview(@RequestBody Map<String, Object> body) {
        Object rawExpr = body == null ? null : body.get("expression");
        String expression = rawExpr == null ? null : String.valueOf(rawExpr);
        Object rawContext = body == null ? null : body.get("context");
        Map<String, Object> context;
        if (rawContext == null) {
            context = Map.of();
        } else if (rawContext instanceof Map) {
            context = (Map<String, Object>) rawContext;
        } else {
            throw new IllegalArgumentException("context 必须是 JSON 对象");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        try {
            Object value = FlowExpressionEvaluator.evaluate(expression, context);
            out.put("ok", true);
            out.put("result", value);
            out.put("type", value == null ? "null" : value.getClass().getSimpleName());
            return ResponseEntity.ok(out);
        } catch (FlowExpressionEvaluator.ExpressionException e) {
            out.put("ok", false);
            out.put("message", e.getMessage());
            out.put("position", e.getPosition());
            return ResponseEntity.ok(out);
        }
    }
}
