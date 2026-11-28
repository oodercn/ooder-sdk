package net.ooder.skills.executor;

import java.io.Serializable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * ★ S3-二期 三-1(2026-10-07)：**一轮编排请求**（编排族契约的入参载体）。
 *
 * <p>为什么用 JDK 类型自造 DTO 而不复用宿主类型：本契约位于 **L0 技能契约模块**
 * （{@code skills-framework}），引擎层与宿主层都要依赖它 —— 若签名引用任一层的私有类型，
 * 依赖方向即被反转（契约反向依赖实现）。故入参一律以 {@code String}/{@code Map} 表达，
 * 由各层适配器自行装箱/拆箱。</p>
 */
public final class OrchestrationRequest implements Serializable {

    private static final long serialVersionUID = 1L;

    private final String conversationId;
    private final String userId;
    private final String input;
    private final Map<String, Object> attributes;

    public OrchestrationRequest(String conversationId, String userId, String input,
                                Map<String, Object> attributes) {
        this.conversationId = conversationId;
        this.userId = userId;
        this.input = input;
        this.attributes = attributes == null
                ? Collections.<String, Object>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
    }

    public static OrchestrationRequest of(String conversationId, String userId, String input) {
        return new OrchestrationRequest(conversationId, userId, input, null);
    }

    /** 会话号（编排体的多轮归属）。 */
    public String conversationId() {
        return conversationId;
    }

    /** 发起用户（可为空；由调用方决定如何鉴权）。 */
    public String userId() {
        return userId;
    }

    /** 本轮用户输入。 */
    public String input() {
        return input;
    }

    /** 其余上下文（各层自行解释；契约不解读）。 */
    public Map<String, Object> attributes() {
        return attributes;
    }

    public Object attribute(String key) {
        return attributes.get(key);
    }
}
