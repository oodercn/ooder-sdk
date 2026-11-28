package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.JSON;

import java.util.Map;

/**
 * ★ 2026-10-10（标准北向协议 v1.0 §1 序列化契约 · 实现规范）：**跨端序列化的唯一入口**。
 *
 * <h3>为什么需要它</h3>
 * <p>双端（服务端 skill-center / 各节点客户端）此前各自 {@code JSON.toJSONString(Map)}
 * 与 {@code JSON.parseObject(...)} 手写 —— 序列化配置、null 语义、字段名归属**无单一真源**，
 * 一旦两端对同一对象用不同写法，就会出现"看起来同名、实际类型/空值不一致"（审计 P-1/A7）。</p>
 *
 * <h3>统一约定（后续所有任务遵循）</h3>
 * <ul>
 *   <li><b>唯一入口</b>：双端一律经本类做 JSON 编解码，不再散落 {@code JSON.*} 调用；</li>
 *   <li><b>不写 null</b>：默认省略 null 字段 ⇒ 天然满足 §1.4「字段缺失 ≡ null ≡ 不修改」，
 *       且与响应侧 {@code NON_NULL} 一致；{@code []} 表达"清空"（§1.5）；</li>
 *   <li><b>字段名即协议</b>：字段名由 DTO 的 {@code @JSONField(name=…)} 钉死（D2）；
 *       历史/别名（如 {@code agentId} ↔ {@code ownerAgentId}）由 {@code alternateNames} 在 DTO 内声明，
 *       这是**名称偏差的统一解法**（读入兼容别名、写出恒用协议名）；</li>
 *   <li><b>边界类型化、内部不重写</b>：DTO ↔ {@code Map} 下沉由 {@link #toMap(Object)} 完成（D4）。</li>
 * </ul>
 */
public final class ProtocolJson {

    private ProtocolJson() {
    }

    /** 统一写出：对象 → JSON（默认不写 null 字段，见类注释）。 */
    public static String toJson(Object dto) {
        return JSON.toJSONString(dto);
    }

    /**
     * 统一读入：JSON → DTO（含 {@code alternateNames} 别名容错）。
     *
     * @param type 目标 DTO 类型
     */
    public static <T> T parse(String json, Class<T> type) {
        if (json == null || json.trim().isEmpty()) {
            return null;
        }
        return JSON.parseObject(json, type);
    }

    /**
     * D4：DTO → {@code Map} 下沉（内部服务签名不重写）。
     *
     * <p>与 {@link #toJson(Object)} 同源 ⇒ 落地的 Map 键名必为协议名（{@code @JSONField} 钉名后），
     * 内部消费方按协议名读取即可，不再各写字符串、不再静默 null。</p>
     */
    public static Map<String, Object> toMap(Object dto) {
        return JSON.parseObject(JSON.toJSONString(dto), Map.class);
    }

    /**
     * 边界类型化：把 service 的 {@code Map} 结果**收敛**为协议响应 DTO（形状由协议裁定，
     * 未在 DTO 声明的字段不外泄）。用于服务端读端点返回强类型响应。
     */
    public static <T> T convert(Object from, Class<T> type) {
        return from == null ? null : JSON.parseObject(JSON.toJSONString(from), type);
    }
}
