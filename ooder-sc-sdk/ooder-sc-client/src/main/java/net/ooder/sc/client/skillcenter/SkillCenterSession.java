package net.ooder.sc.client.skillcenter;

/**
 * ★ F-4（2026-10-11）：**节点会话令牌持有器**（进程内单节点）。
 *
 * <h3>背景</h3>
 * <p>nodeClient（{@code /api/sc/node/**}）的鉴权口径是**登录后的 {@code sessionToken}**，但各宿主的**上行器**
 * （Studio {@code SkillCenterHttpClient} / bpm {@code SkillDefCenterReporter}）此前统一携带**静态**
 * {@code skill.center.token} 写入 ⇒ 中心开启分层鉴权后一律 **401**，导致
 * **技能 / 知识 / 场景 / 摘要等全部数据面上行静默失败**（实测：`SC_SKILL` 新字段覆盖 0、`SC_KB_ADDRESS`/`SC_SUMMARY`/`SC_SCENE` 恒 0）。</p>
 *
 * <h3>解法</h3>
 * <p>{@link SkillCenterNodeReporter} 在 **login / renew 成功**时把最新 {@code sessionToken} 写入本持有器；
 * 各上行器对 **nodeClient 路径**改读本令牌；**appClient 读端点**仍用静态 {@code skill.center.token}。</p>
 *
 * <h3>不清理</h3>
 * <p>登录成功后**只覆盖不置空**：同 JVM 可能存在多个 reporter（如 Studio 的 STUDIO_AGENT + END_AGENT 双角色），
 * 任一有效会话都可用于本节点写入，置空会误伤兄弟 reporter（导致上行回到 401）。</p>
 */
public final class SkillCenterSession {

    private SkillCenterSession() {
    }

    private static volatile String sessionToken;

    /** 由 reporter 在 login / renew 成功后写入（空值忽略，保持上次有效值）。 */
    public static void setToken(String token) {
        if (token != null && !token.isEmpty()) {
            sessionToken = token;
        }
    }

    /** 当前节点会话令牌；未登录 ⇒ {@code null}。 */
    public static String token() {
        return sessionToken;
    }
}
