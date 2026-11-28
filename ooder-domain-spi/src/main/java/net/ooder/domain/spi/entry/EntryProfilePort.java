package net.ooder.domain.spi.entry;

import java.util.Collections;
import java.util.Set;

/**
 * ★ 2026-10-07（契约迁址）：**入口清单注册端口（SPI）** —— 原 {@code net.ooder.scene.spi.entry.EntryProfilePort}。
 *
 * <h3>为什么需要它</h3>
 * <p>宿主 {@code EntryProfiles}（{@code ooder-pro}）是"入口 profile → 入口页 / 展示名 / 能力域 /
 * 工具段上界 / flow 域白名单"的单一真源，控制台与桌面端都从这里取
 * （{@code GET /api/studio/chat/entries}）。但其中**业务入口**的登记数据原先是宿主硬编码 ——
 * 业务域想新增入口必须改宿主。</p>
 *
 * <p>本端口让**业务模块自注册自己的入口**，宿主只做**合并**；缺席即忽略
 * （该入口不出现在清单里）。</p>
 *
 * <p>本接口零依赖（仅 JDK），由 {@code ooder-domain-spi} 模块承载。</p>
 */
public interface EntryProfilePort {

    /** 入口 profile id（须与前端 profile.id 逐字一致）。 */
    String profileId();

    /** 入口页路径（部署根相对，如 {@code /xxx-agent.html}）。 */
    String page();

    /** 展示名（控制台/桌面端列表用）。 */
    String label();

    /** 是否设计/构建能力域（可起设计管线）。默认 false。 */
    default boolean designEntry() {
        return false;
    }

    /** 是否业务能力域（业务流优先）。默认 false。 */
    default boolean businessEntry() {
        return false;
    }

    /** 工具段上界（空集合 = 不约束）。默认不约束。 */
    default Set<String> toolSegments() {
        return Collections.emptySet();
    }

    /** flow 段内部允许的域（空集合 = 不约束）。默认不约束。 */
    default Set<String> flowDomains() {
        return Collections.emptySet();
    }

    /**
     * 对话宿主「域切换条」的键（即 URL 上的 {@code ?domain=<key>}）。默认空串。
     *
     * <p>域条改为**由清单驱动**：只有登记了 {@code domainKey} 的入口才出现在域条上；
     * 业务模块新增域只需在自身实现里给出键，**前端零改动**。</p>
     *
     * <p>返回约定：空串 = 该入口**不参与**域条（如工作台页、以及仅供控制台列举的入口）。</p>
     */
    default String domainKey() {
        return "";
    }
}
