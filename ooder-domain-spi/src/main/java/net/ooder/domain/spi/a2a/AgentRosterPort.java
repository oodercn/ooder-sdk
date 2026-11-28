package net.ooder.domain.spi.a2a;

import java.util.List;
import java.util.Map;

/**
 * A2A 执行体名册端口（SPI）。
 *
 * <p>业务域（如 ooder-biz-finance）需要把虚拟执行体登记进 A2A 名册，但名册实现
 * {@code net.ooder.studio.chat.a2a.AgentRosterStore} 属于 Studio 内核（ooder-pro），
 * 沙箱（ooder-test）不含内核，业务包直接依赖它会导致：
 * ① 编译期被内核绑死；② 沙箱扫描该包时 {@code NoClassDefFoundError}。</p>
 *
 * <p>本端口把「读写名册」抽象为 {@code Map} 契约（不引入 JSON 库依赖），
 * 内核侧提供适配器实现，业务侧只依赖本接口。</p>
 *
 * @author OODER Team
 * @since 2026-10-29（finance 内核解耦 P0）
 */
public interface AgentRosterPort {

    /** 读取全部名册条目（每项键值语义由内核侧定义，业务侧只做属性读写）。 */
    List<Map<String, Object>> load();

    /** 插入或更新一条名册条目（按 agentId 幂等）。 */
    void upsert(Map<String, Object> spec);

    /** 按 agentId 移除名册条目。 */
    void remove(String agentId);
}
