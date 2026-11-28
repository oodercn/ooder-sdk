package net.ooder.core.spi;

/**
 * ★ P3-1 试点（2026-10-15）：**人员视图端口**（内核侧契约）。
 *
 * <h3>为什么存在</h3>
 * `net.ooder.server`（内核）此前直接 `import net.ooder.org.Person`（领域模型），
 * 使「内核 → 领域模型」成为一条包级依赖边 —— 这条边连同反向边一起把
 * `ooder-common-client` 的 43 个包锁成一个强连通分量，导致该模块**无法拆分**。
 *
 * 本端口把内核**实际用到的 4 个方法**提取为契约（实测取证：`JDSServer`
 * 只用 `getAccount()` / `getMobile()` / `getID()` / `getPassword()`），
 * 于是方向反转为：
 *
 * <pre>
 *   net.ooder.org.Person        ──implements──►  net.ooder.core.spi.PersonView
 *   net.ooder.server.JDSServer  ──uses────────►  net.ooder.core.spi.PersonView
 * </pre>
 *
 * 双方都只依赖 `ooder-core`（共享底层），**内核不再依赖领域模型**，而领域模型依赖端口
 * 是依赖倒置的正确方向。运行时类型不变（仍是 `net.ooder.org.Person` 的实现），
 * 因此**零行为变化**。
 *
 * @see PersonLookupException
 */
public interface PersonView {

    /** 人员标识 */
    String getID();

    /** 帐号 */
    String getAccount();

    /** 姓名 */
    String getName();

    /** 手机号码 */
    String getMobile();

    /** 口令 */
    String getPassword();
}
