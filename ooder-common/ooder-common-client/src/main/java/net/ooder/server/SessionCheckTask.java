/**
 * $RCSfile: SessionCheckTask.java,v $
 * $Revision: 1.0 $
 * $Date: 2025/08/25 $
 * <p>
 * Copyright (c) 2025 ooder.net
 * </p>
 * <p>
 * Company: ooder.net
 * </p>
 * <p>
 * License: MIT License
 * </p>
 */
package net.ooder.server;

import net.ooder.common.JDSConstants;
import net.ooder.common.JDSException;
import net.ooder.common.cache.Cache;
import net.ooder.common.logging.Log;
import net.ooder.common.logging.LogFactory;
import net.ooder.engine.ConnectInfo;
import net.ooder.engine.JDSSessionHandle;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public class SessionCheckTask implements Runnable {

    private static final Log logger = LogFactory.getLog(
            JDSConstants.CONFIG_KEY, SessionCheckTask.class);

    private long expireTime;

    private String systemCode;

    /**
     * ★ P2-a(2026-09-13): 集群租约有效期（毫秒）。&gt;0 时每轮巡检先抢集群租约，
     * 抢不到则跳过（由持有者节点执行）；0/负数表示不启用（单机/非 Redis 场景）。
     */
    private long leaseTtlMillis = 0L;

    public SessionCheckTask(long expireTime) {
        this.expireTime = expireTime;
    }

    public SessionCheckTask(long expireTime, String systemCode) {
        this.expireTime = expireTime;
        this.systemCode = systemCode;

    }

    /**
     * ★ P2-a(2026-09-13): 带集群租约的巡检任务构造。
     *
     * @param expireTime     会话有效期（毫秒）
     * @param leaseTtlMillis 集群租约 TTL（毫秒，通常取巡检间隔）；&lt;=0 表示不启用租约
     */
    public SessionCheckTask(long expireTime, long leaseTtlMillis) {
        this.expireTime = expireTime;
        this.leaseTtlMillis = leaseTtlMillis;
    }

    public void run() {
        try {
            if (JDSServer.getInstance().started()) {
                // ★ P2-a(2026-09-13): 集群内单轮仅一个节点执行巡检（避免 N 倍重复失效与
                //   N 倍 keyspace 扫描）；租约获取异常时 fail-open 退回本地执行（幂等，宁可重复）。
                if (leaseTtlMillis > 0 && !JDSServer.getInstance().tryAcquireSessionCheckLease(leaseTtlMillis)) {
                    logger.debug("SessionCheckTask: lease held by another node, skip this round");
                    return;
                }
                synchronized (JDSServer.THREAD_LOCK) {

                    List<JDSSessionHandle> invalidSessionList = new ArrayList<JDSSessionHandle>();
                    long currentTime = System.currentTimeMillis();
                    // 验证Session是否有需要进行过期
                    Cache<String, JDSSessionHandle> cache = JDSServer.getInstance().getSessionHandleCache();
                    Set<String> ites = cache.keySet();
                    Integer size = ites.size();
                    Thread.currentThread().setName("ClearSessionCheckTask size" + ites.size());
                    for (String sessionId : ites) {
                        JDSSessionHandle handle = cache.get(sessionId);
                        if (handle != null) {
                            ConnectInfo connectInfo = JDSServer.getInstance().getConnectInfo(handle);
                            if (connectInfo != null && connectInfo.getLoginName() != null) {
                                // ★ B′1(2026-09-13): 键形态双重对齐 ——
                                //   ① connectTimeCache 全部以 String sessionID 读写
                                //     （activeSession/putSession/disconnect 均如此），原实现
                                //     get(handle) 用 JDSSessionHandle 对象当键永远 miss；
                                //   ② cache.keySet() 返回的是 RedisCache 带 "name[sid]" 前缀的
                                //     全键，直接当 ConnectTimeCache 的键会拼出
                                //     "ConnectTimeCache[SessionHandle[sid]]" 双前缀 → 仍永远 miss。
                                //   故必须取 handle.getSessionID()（裸 sessionID）。
                                Long loginTime = JDSServer.getInstance().getConnectTimeCache().get(handle.getSessionID());
                                // ★ B′1(2026-09-13): NPE 守卫 —— connectTimeCache 缺行（Redis TTL 漂移/未续期）
                                //   原实现 loginTime.longValue() 直接 NPE，致整轮巡检中断（外层 catch 吞掉），
                                //   全部会话永不清理。此处跳过该条并告警，不中断本轮。
                                if (loginTime == null) {
                                    logger.warn("SessionCheckTask: connectTime missing for session " + sessionId + ", skip (will expire via cache TTL)");
                                    continue;
                                }
                                if ((currentTime - loginTime.longValue()) > expireTime) {
                                    invalidSessionList.add(handle);
                                }
                            }
                        }
                        Thread.currentThread().setName("ClearSessionCheckTask size" + size--);
                    }
                    JDSServer.getInstance().invalidateSession(invalidSessionList);
                    // ★ B′1(2026-09-13): 移除重复提交 —— 原实现连续两次 invalidateSession，
                    //   disconnect 被执行两遍（幂等但浪费 + 日志噪音）。

                }
                ;

            }
        } catch (JDSException workflowe) {
            logger.error("Get JDSServer instance failed.", workflowe);
        } catch (Throwable t) {
            // ★ B′1(2026-09-13): 周期任务存活兜底 —— scheduleWithFixedDelay 的任务一旦抛出
            //   Unchecked 异常（如 clearSensorservice 已关闭时的 RejectedExecutionException），
            //   后续调度将永久静默终止（既有失效全靠 Redis TTL 兜底）。此处捕获并告警，
            //   保证下一轮巡检照常执行。
            logger.error("SessionCheckTask unexpected error (task kept alive).", t);
        }

    }

}
