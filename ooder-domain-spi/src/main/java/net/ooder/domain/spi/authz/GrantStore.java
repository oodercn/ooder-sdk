package net.ooder.domain.spi.authz;

import java.util.Collections;
import java.util.List;

/**
 * 主体域授权存储（★ 2026-10-18 Grant 管理面）。
 *
 * <p>实现由 {@code ooder-authz-core} 的 {@link FileGrantStore} 提供；PDP 只依赖本契约。
 * 写入后 {@link #version()} 必须递增，PDP 缓存据此失效。</p>
 */
public interface GrantStore {

    /** 全部授权（只读快照）。 */
    List<Grant> all();

    /** 某主体（含别名命中）的全部授权。 */
    List<Grant> bySubject(String subject);

    /**
     * 查某主体对目标专业域的生效授权。
     *
     * <p>优先级：精确域 &gt; 通配域；同优先级取最近更新的一条。</p>
     *
     * @return 命中且启用的授权；未授权返回 {@code null}
     */
    Grant find(String subject, String domain);

    /**
     * 查某主体对目标专业域的**入口可见**授权。
     *
     * <p>与 {@link #find} 的区别：底层取数授权可以设置 {@code entryVisible=false}，
     * PDP 仍可使用，但域条/入口清单不应展示。</p>
     */
    default Grant findEntryVisible(String subject, String domain) {
        Grant g = find(subject, domain);
        return g != null && g.isEntryVisible() ? g : null;
    }

    /** 是否超级管理员（任一启用的 superAdmin 授权命中主体/别名）。 */
    boolean isSuperAdmin(String subject);

    /** 新增或更新一条授权（subject + domain 为幂等键）。 */
    Grant upsert(Grant grant);

    /** 幂等新增：已存在同 subject+domain 时保留原值。 */
    default Grant upsertIfAbsent(Grant grant) {
        Grant prev = find(grant.subject(), grant.domain());
        return prev != null ? prev : upsert(grant);
    }

    /** 删除 subject+domain 授权；返回是否删除。 */
    boolean remove(String subject, String domain);

    /** 存储版本号（写操作递增，供 PDP 缓存失效）。 */
    long version();

    /**
     * ★ 2026-11-06（P0-2 域授权热加载）：**强制从真源重载**，返回重载后的版本号。
     *
     * <p>场景：运维在 org 侧改了授权，希望**立即生效**而不等周期刷新、更不重启实例。
     * 默认实现是什么都不做（只回当前版本），由具体存储覆盖：
     * {@code OrgGrantStore} 强制全量拉取，{@code FileGrantStore} 重读文件并递增版本。</p>
     *
     * <p>实现要求：重载后若内容确有变化，{@link #version()} 必须改变——PDP 决策缓存的键含版本号，
     * 否则旧决策仍会命中。</p>
     */
    default long reload() {
        return version();
    }

    /** 是否没有任何授权。 */
    default boolean isEmpty() {
        return all().isEmpty();
    }

    /** 空存储（无 Grant 管理时的默认实现）。 */
    static GrantStore empty() {
        return new GrantStore() {
            @Override
            public List<Grant> all() {
                return Collections.emptyList();
            }

            @Override
            public List<Grant> bySubject(String subject) {
                return Collections.emptyList();
            }

            @Override
            public Grant find(String subject, String domain) {
                return null;
            }

            @Override
            public boolean isSuperAdmin(String subject) {
                return false;
            }

            @Override
            public Grant upsert(Grant grant) {
                return grant;
            }

            @Override
            public boolean remove(String subject, String domain) {
                return false;
            }

            @Override
            public long version() {
                return 0L;
            }

            @Override
            public boolean isEmpty() {
                return true;
            }
        };
    }
}
