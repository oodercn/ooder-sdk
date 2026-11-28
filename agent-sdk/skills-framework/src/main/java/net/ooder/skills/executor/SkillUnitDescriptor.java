package net.ooder.skills.executor;

import java.io.Serializable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ★ S3-二期 批 4-B-1(2026-10-07)：**技能单元描述（实现级统一元数据）**。
 *
 * <p>它承载"任意载体实现"都能自述的最小公共元数据，使 {@link SkillUnit} 不必把
 * 四种载体的差异塞进一个接口。载体特有元数据（如 LLM 工具声明、流程分支名）走
 * {@link #attributes()} 扩展位，或由载体专属子接口自述。</p>
 */
public final class SkillUnitDescriptor implements Serializable {

    private static final long serialVersionUID = 1L;

    private final String id;
    private final String name;
    private final String description;
    private final String category;
    /** 该实现所属**载体**（对应 {@code SkillCarrierKind.code()}；用于门面按载体派发与索引）。 */
    private final String carrier;
    /** 参数 schema（可为空；形态由载体自定，如 LLM function 参数对象）。 */
    private final Map<String, Object> paramSchema;
    /** 载体特有元数据（可空）。 */
    private final Map<String, Object> attributes;

    private SkillUnitDescriptor(Builder b) {
        this.id = b.id;
        this.name = b.name;
        this.description = b.description;
        this.category = b.category;
        this.carrier = b.carrier;
        this.paramSchema = b.paramSchema == null
                ? Collections.<String, Object>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(b.paramSchema));
        this.attributes = b.attributes == null
                ? Collections.<String, Object>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(b.attributes));
    }

    public static Builder of(String id, String carrier) {
        return new Builder().id(id).carrier(carrier);
    }

    public String id() {
        return id;
    }

    public String name() {
        return name;
    }

    public String description() {
        return description;
    }

    public String category() {
        return category;
    }

    public String carrier() {
        return carrier;
    }

    public Map<String, Object> paramSchema() {
        return paramSchema;
    }

    public Map<String, Object> attributes() {
        return attributes;
    }

    /** 诊断/端点用的一览（字段名稳定）。 */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("carrier", carrier);
        m.put("name", name);
        m.put("description", description);
        m.put("category", category);
        m.put("paramSchema", paramSchema);
        m.put("attributes", attributes);
        return m;
    }

    /** 便捷工厂：仅 id + carrier + name + description。 */
    public static SkillUnitDescriptor simple(String id, String carrier, String name, String description) {
        return of(id, carrier).name(name).description(description).build();
    }

    @Override
    public String toString() {
        return "SkillUnitDescriptor{" + carrier + ", id=" + id + "}";
    }

    /** 流式构造器。 */
    public static final class Builder {
        private String id;
        private String name;
        private String description;
        private String category;
        private String carrier;
        private Map<String, Object> paramSchema;
        private Map<String, Object> attributes;

        public Builder id(String v) {
            this.id = v;
            return this;
        }

        public Builder name(String v) {
            this.name = v;
            return this;
        }

        public Builder description(String v) {
            this.description = v;
            return this;
        }

        public Builder category(String v) {
            this.category = v;
            return this;
        }

        public Builder carrier(String v) {
            this.carrier = v;
            return this;
        }

        public Builder paramSchema(Map<String, Object> v) {
            this.paramSchema = v;
            return this;
        }

        public Builder attributes(Map<String, Object> v) {
            this.attributes = v;
            return this;
        }

        public Builder attribute(String k, Object v) {
            if (this.attributes == null) {
                this.attributes = new LinkedHashMap<>();
            }
            this.attributes.put(k, v);
            return this;
        }

        /** 从载体原生参数列表（{@code name/type/required/description}）构造最小 schema（辅助）。 */
        public Builder paramSchemaFromList(List<Map<String, Object>> params) {
            if (params == null) {
                return this;
            }
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> props = new LinkedHashMap<>();
            for (Map<String, Object> p : params) {
                if (p == null || p.get("name") == null) {
                    continue;
                }
                Map<String, Object> one = new LinkedHashMap<>(p);
                props.put(String.valueOf(p.get("name")), one);
            }
            schema.put("properties", props);
            this.paramSchema = schema;
            return this;
        }

        public SkillUnitDescriptor build() {
            return new SkillUnitDescriptor(this);
        }
    }
}
