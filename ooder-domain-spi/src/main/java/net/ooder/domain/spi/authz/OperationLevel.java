package net.ooder.domain.spi.authz;

/**
 * 操作级别（★ 2026-10-17 P0）—— 用于域基线的粗粒度门阀。
 *
 * <p>具体操作 id（query/write/deploy/restart/code.modify…）由各域自行声明；
 * 级别只用于"基线授权"的表达与审计聚合，<b>不替代</b>操作白名单。</p>
 */
public enum OperationLevel {

    /** 只读（查询/查看）。 */
    READ,

    /** 写业务数据（建单/改单/提交）。 */
    WRITE,

    /** 控制类（部署/重启/改配置/改代码）。 */
    CONTROL
}
