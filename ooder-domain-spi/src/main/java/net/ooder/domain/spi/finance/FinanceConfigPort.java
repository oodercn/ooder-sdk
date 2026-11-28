package net.ooder.domain.spi.finance;

import java.util.Map;

/**
 * ★ 2026-10-07（契约迁址）：财务配置**端口（SPI）** —— 原
 * {@code net.ooder.scene.spi.finance.FinanceConfigPort}。
 *
 * <h3>为什么需要它</h3>
 * <p>宿主仍有若干**平台级**类需要读财务配置（本地账号登录、钉钉渠道凭据、启动自检）。
 * 若宿主直接依赖业务配置服务，就会形成"宿主 → 业务模块"的编译期反向依赖。</p>
 *
 * <h3>契约口径</h3>
 * <ul>
 *   <li><b>只暴露宿主真正用到的两个方法</b>：{@link #getKv(String)}、{@link #verifyLogin(String, String)}；</li>
 *   <li><b>可缺失</b>：宿主未装载业务模块时取不到实现 —— 调用方必须按"能力缺席"降级；</li>
 * </ul>
 *
 * <p>实现方：{@code ooder-biz-finance} 的 {@code FinanceConfigService}。
 * 本接口零依赖（仅 JDK），由 {@code ooder-domain-spi} 模块承载。</p>
 */
public interface FinanceConfigPort {

    /**
     * 读取配置键值。
     *
     * @param key 配置键
     * @return 配置值；不存在/能力缺席 → 空串（调用方按空值降级）
     */
    String getKv(String key);

    /**
     * 本地账号登录校验。
     *
     * @param account  账号
     * @param password 口令
     * @return 校验通过 → 用户信息（至少含 personId/account/name）；不通过/能力缺席 → {@code null}
     */
    Map<String, Object> verifyLogin(String account, String password);
}
