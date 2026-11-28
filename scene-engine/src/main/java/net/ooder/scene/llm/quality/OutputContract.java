package net.ooder.scene.llm.quality;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * LLM 结构化输出的轻量契约 —— QC-2（2026-09-11）。
 *
 * <p><b>定位</b>：不是完整的 JSON Schema，而是"设计期与运行期共用"的最小校验单元：
 * 字段存在性 / 类型 / 枚举值域 / 数值区间。用于在 {@link LlmOutputGuardedCall}
 * 中判定"是否需要携错误重生成"，并让失败可解释。</p>
 *
 * <p><b>与既有 JsonSchema 的关系</b>：仓库中的 {@code JsonSchema} 用于工具参数定义
 * （{@code OpenAiCompatibleDriver}），语义偏"请求侧 schema"；本类语义偏"LLM 文本输出侧契约"，
 * 两者不互相替代。</p>
 *
 * @author ooder
 */
public final class OutputContract {

    /** 字段类型 */
    public enum FieldType { STRING, NUMBER, BOOLEAN, ARRAY, OBJECT, ANY }

    /** 单个字段的契约 */
    public static final class Field {
        final String name;
        final boolean required;
        final FieldType type;
        final List<String> enumValues;
        final Double min;
        final Double max;

        Field(Builder b) {
            this.name = b.name;
            this.required = b.required;
            this.type = b.type;
            this.enumValues = b.enumValues;
            this.min = b.min;
            this.max = b.max;
        }
    }

    private final List<Field> fields = new ArrayList<>();

    private OutputContract(List<Field> fs) {
        fields.addAll(fs);
    }

    public List<Field> fields() {
        return fields;
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * 校验单个对象。
     *
     * @return 错误清单（人类可读，可直接拼进"携错误重生成"的提示词）；空列表表示通过
     */
    public List<String> validate(JSONObject obj) {
        List<String> errors = new ArrayList<>();
        if (obj == null) {
            errors.add("输出为空对象");
            return errors;
        }
        for (Field f : fields) {
            Object v = obj.get(f.name);
            if (v == null) {
                if (f.required) errors.add("缺少必填字段 " + f.name);
                continue;
            }
            String typeErr = checkType(f, v);
            if (typeErr != null) {
                errors.add(typeErr);
                continue;
            }
            if (f.enumValues != null && !f.enumValues.isEmpty() && !f.enumValues.contains(String.valueOf(v))) {
                errors.add("字段 " + f.name + " 取值 '" + v + "' 不在允许集合 " + f.enumValues + " 内");
            }
            if ((f.min != null || f.max != null) && v instanceof Number) {
                double d = ((Number) v).doubleValue();
                if (f.min != null && d < f.min) errors.add("字段 " + f.name + " 小于下界 " + f.min);
                if (f.max != null && d > f.max) errors.add("字段 " + f.name + " 大于上界 " + f.max);
            }
        }
        return errors;
    }

    /**
     * 校验数组中的每个元素，错误信息带下标前缀。
     */
    public List<String> validateAll(JSONArray arr) {
        List<String> errors = new ArrayList<>();
        if (arr == null || arr.isEmpty()) {
            errors.add("输出为空数组");
            return errors;
        }
        for (int i = 0; i < arr.size(); i++) {
            Object o = arr.get(i);
            if (!(o instanceof JSONObject)) {
                errors.add("第 " + (i + 1) + " 项不是 JSON 对象");
                continue;
            }
            List<String> itemErrors = validate((JSONObject) o);
            for (String e : itemErrors) {
                errors.add("第 " + (i + 1) + " 项: " + e);
            }
        }
        return errors;
    }

    private static String checkType(Field f, Object v) {
        switch (f.type) {
            case STRING:
                return (v instanceof String) ? null : ("字段 " + f.name + " 应为字符串，实际为 " + v.getClass().getSimpleName());
            case NUMBER:
                return (v instanceof Number) ? null : ("字段 " + f.name + " 应为数字，实际为 " + v.getClass().getSimpleName());
            case BOOLEAN:
                return (v instanceof Boolean) ? null : ("字段 " + f.name + " 应为布尔，实际为 " + v.getClass().getSimpleName());
            case ARRAY:
                return (v instanceof List) ? null : ("字段 " + f.name + " 应为数组，实际为 " + v.getClass().getSimpleName());
            case OBJECT:
                return (v instanceof JSONObject || v instanceof java.util.Map)
                        ? null : ("字段 " + f.name + " 应为对象，实际为 " + v.getClass().getSimpleName());
            case ANY:
            default:
                return null;
        }
    }

    /** 契约构建器 */
    public static final class Builder {
        private final List<Field> fs = new ArrayList<>();

        public Builder field(String name, FieldType type, boolean required) {
            Builder inner = new Builder();
            inner.name = name;
            inner.type = type;
            inner.required = required;
            fs.add(new Field(inner));
            return this;
        }

        public Builder fieldAny(String name, boolean required) {
            return field(name, FieldType.ANY, required);
        }

        /** 为最近添加的字段追加枚举值域 */
        public Builder enumOf(String name, String... values) {
            for (int i = 0; i < fs.size(); i++) {
                Field f = fs.get(i);
                if (f.name.equals(name)) {
                    Builder inner = new Builder();
                    inner.name = f.name;
                    inner.required = f.required;
                    inner.type = f.type;
                    inner.enumValues = Arrays.asList(values);
                    inner.min = f.min;
                    inner.max = f.max;
                    fs.set(i, new Field(inner));
                    return this;
                }
            }
            return this;
        }

        /** 为最近添加的字段追加数值区间 */
        public Builder rangeOf(String name, Double min, Double max) {
            for (int i = 0; i < fs.size(); i++) {
                Field f = fs.get(i);
                if (f.name.equals(name)) {
                    Builder inner = new Builder();
                    inner.name = f.name;
                    inner.required = f.required;
                    inner.type = f.type;
                    inner.enumValues = f.enumValues;
                    inner.min = min;
                    inner.max = max;
                    fs.set(i, new Field(inner));
                    return this;
                }
            }
            return this;
        }

        public OutputContract build() {
            return new OutputContract(fs);
        }

        // Field 构造用（避免对外暴露 setter）
        private String name;
        private boolean required;
        private FieldType type = FieldType.ANY;
        private List<String> enumValues;
        private Double min;
        private Double max;
    }
}
