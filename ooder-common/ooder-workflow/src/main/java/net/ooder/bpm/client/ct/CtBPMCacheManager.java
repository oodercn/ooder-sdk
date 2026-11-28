package net.ooder.bpm.client.ct;

import net.ooder.annotation.Operator;
import net.ooder.bpm.bpd.service.BPDWebService;
import net.ooder.bpm.client.*;
import net.ooder.bpm.client.data.FormClassBean;
import net.ooder.bpm.client.data.FormClassFactory;
import net.ooder.bpm.client.service.*;
import net.ooder.bpm.engine.BPMConstants;
import net.ooder.bpm.engine.BPMException;
import net.ooder.bpm.engine.query.BPMCondition;
import net.ooder.bpm.engine.query.BPMConditionKey;
import net.ooder.bpm.engine.query.TransferActivityRequest;
import net.ooder.bpm.engine.query.WebRightCondition;
import net.ooder.bpm.enums.ActivityStatus;
import net.ooder.bpm.metadata.enums.activitydef.ActivityDefPerformSequence;
import net.ooder.bpm.metadata.enums.activityinst.ActivityInstRightAtt;
import net.ooder.bpm.metadata.enums.activityinst.ActivityInstRunStatus;
import net.ooder.bpm.metadata.enums.activityinsthistory.ActivityInstHistoryAtt;
import net.ooder.bpm.metadata.enums.right.RightConditionEnums;
import net.ooder.bpm.metadata.enums.right.RightCtx;
import net.ooder.common.Filter;
import net.ooder.common.JDSException;
import net.ooder.common.Page;
import net.ooder.common.ReturnType;
import net.ooder.common.cache.Cache;
import net.ooder.common.cache.CacheManagerFactory;
import net.ooder.common.logging.Log;
import net.ooder.common.logging.LogFactory;
import net.ooder.config.ListResultModel;
import net.ooder.config.ResultModel;
import net.ooder.context.JDSActionContext;
import net.ooder.esb.config.manager.EsbBeanFactory;
import net.ooder.jds.core.esb.EsbUtil;
import net.ooder.org.conf.OrgConstants;
import net.ooder.vfs.FileInfo;
import net.ooder.vfs.Folder;
import net.ooder.vfs.ct.CtVfsFactory;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class CtBPMCacheManager implements Serializable {

    /**
     * ★ 2026-11-09（「创建业务流程」卡顿治本）：ESB `newProcess` 的 Future 必须有等待边界。
     *
     * <p>实证据：remote ESB 抖动时 `Future.get()` 无超时会整段阻塞 116~131s，
     * 对话主线程在此期间全 JVM 静默（仅路由心跳），前端表现为「正在创建业务流程…」长时间卡死。
     * 现口径：默认 15s 超时，超时直接抛出可诊断的 JDSException（不再二次盲等/无界回退）。
     * 可用 `-Dooder.bpm.newProcessTimeoutMs=...` 调整。</p>
     */
    private static final long NEW_PROCESS_TIMEOUT_MS =
            Long.parseLong(System.getProperty("ooder.bpm.newProcessTimeoutMs", "15000"));

    /**
     * ★ 2026-11-15（newProcess 能力探测）：远端引擎是否支持「带发起人版」{@code newProcessWithUser}。
     *
     * <p><b>背景（实测）</b>：远端引擎为旧 jar 时，带发起人版每次必回 HTTP 500
     * （{@code 服务器异常: HttpResponseException status code: 500}），本地再回退旧方法 ——
     * 每建一个流程实例白等 ~2s（20:30:29.150→31.141 实证），且这段全部落在
     * {@code im_shell_update → flow_start} 的主链上。</p>
     *
     * <p><b>口径</b>：配置 {@code -Dooder.bpm.newProcessWithUser=auto|true|false}：</p>
     * <ul>
     *   <li>{@code true}  —— 强制走带发起人版（远端已升级时显式开启）；</li>
     *   <li>{@code false} —— 强制走旧方法（不发失败请求）；</li>
     *   <li>{@code auto}（默认）—— 首次探测，连续 2 次「不支持」信号后落定抑制窗口
     *       {@code -Dooder.bpm.newProcessWithUserRetryMs}（默认 30 分钟），到期重探一次，
     *       便于远端升级后自愈。不取单次失败即永久关闭，避免把瞬时 500 误判成能力缺失。</li>
     * </ul>
     */
    private static final String NEW_PROCESS_WITH_USER_PROP = "ooder.bpm.newProcessWithUser";

    /** 三态：null=未探测；TRUE=支持；FALSE=窗口内不支持。 */
    private static volatile Boolean newProcessWithUserSupported = null;

    /** 连续「不支持」信号次数（达到阈值才落定）。 */
    private static volatile int newProcessWithUserFailures = 0;

    /** 不支持态抑制窗口（毫秒），到期后允许重探一次。 */
    private static final long NEW_PROCESS_WITH_USER_RETRY_MS =
            Long.parseLong(System.getProperty("ooder.bpm.newProcessWithUserRetryMs", "1800000"));

    /** 不支持态抑制截止时间戳（毫秒）。 */
    private static volatile long newProcessWithUserUnsupportedUntil = 0L;

    /** 当前是否应尝试「带发起人版」。 */
    private static boolean shouldTryNewProcessWithUser() {
        String mode = System.getProperty(NEW_PROCESS_WITH_USER_PROP, "auto").trim().toLowerCase();
        if ("true".equals(mode) || "on".equals(mode)) {
            return true;
        }
        if ("false".equals(mode) || "off".equals(mode)) {
            return false;
        }
        if (Boolean.FALSE.equals(newProcessWithUserSupported)
                && System.currentTimeMillis() < newProcessWithUserUnsupportedUntil) {
            return false;
        }
        return true;
    }

    /** 探测成功：落定支持态。 */
    private static void markNewProcessWithUserSupported() {
        if (!Boolean.TRUE.equals(newProcessWithUserSupported)) {
            newProcessWithUserSupported = Boolean.TRUE;
            newProcessWithUserFailures = 0;
            log.info("[CtBPMCacheManager.newProcess] 能力探测: 远端支持「带发起人版」newProcessWithUser，后续直连该通道");
        }
    }

    /** 是否为「远端不支持该方法」类错误（旧 jar：HTTP 500/404/405、NoSuchMethod 等）。 */
    private static boolean isUnsupportedNewProcessWithUser(Throwable t) {
        Throwable cur = t;
        while (cur != null) {
            if (cur instanceof NoSuchMethodError || cur instanceof NoClassDefFoundError
                    || cur instanceof AbstractMethodError || cur instanceof UnsupportedOperationException) {
                return true;
            }
            String m = cur.getMessage();
            if (m != null) {
                String s = m.toLowerCase();
                if (s.contains("status code: 500") || s.contains("status code: 404")
                        || s.contains("status code: 405") || s.contains("no such method")
                        || s.contains("newprocesswithuser")) {
                    return true;
                }
            }
            cur = cur.getCause();
        }
        return false;
    }

    /** 探测失败：连续 2 次「不支持」才落定抑制窗口（单次瞬时失败只回退、不落定）。 */
    private static void markNewProcessWithUserUnsupported(Throwable cause) {
        if (!isUnsupportedNewProcessWithUser(cause)) {
            return;
        }
        int n = ++newProcessWithUserFailures;
        long now = System.currentTimeMillis();
        // 本窗口内已落定 → 不再重复计数/刷日志
        if (Boolean.FALSE.equals(newProcessWithUserSupported) && now < newProcessWithUserUnsupportedUntil) {
            return;
        }
        if (n < 2) {
            return;
        }
        // 窗口已过期（重探失败）时也要重新落定并顺延，否则会退化成"每次 newProcess 都重试"
        boolean firstTime = !Boolean.FALSE.equals(newProcessWithUserSupported);
        newProcessWithUserSupported = Boolean.FALSE;
        newProcessWithUserUnsupportedUntil = now + NEW_PROCESS_WITH_USER_RETRY_MS;
        newProcessWithUserFailures = 0;
        if (firstTime) {
            log.warn("[CtBPMCacheManager.newProcess] 能力探测: 远端不支持「带发起人版」(连续 " + n
                    + " 次 500/NoSuchMethod)，" + (NEW_PROCESS_WITH_USER_RETRY_MS / 60000)
                    + " 分钟内直接走旧方法，省去每次 ~2s 的失败等待；可用 -D" + NEW_PROCESS_WITH_USER_PROP
                    + "=true|false 覆盖。cause=" + cause.getMessage());
        } else {
            log.info("[CtBPMCacheManager.newProcess] 能力探测: 远端仍不支持「带发起人版」，抑制窗口顺延 "
                    + (NEW_PROCESS_WITH_USER_RETRY_MS / 60000) + " 分钟");
        }
    }

    private static CtBPMCacheManager cacheManager;


    public static final String THREAD_LOCK = "Thread Lock";


    private static final Log log = LogFactory.getLog(OrgConstants.CONFIG_KEY.getType(), CtBPMCacheManager.class);

    // ID caches
    public static final String activityDefCacheName = "CtActivityDefCache";
    public static final String activityInstCacheName = "CtActivityInstCache";
    public static final String activityHistoryCacheName = "CtActivityHistoryCache";
    public static final String activityListenerCacheName = "CtActivityListenerCache";
    public static final String routeDefCacheName = "CtRouteDefCache";
    public static final String routeInstCacheName = "CtRouteInstCache";
    public static final String processInstCacheName = "CtProcessInstCache";
    public static final String processDefCacheName = "CtProcessDefCache";
    public static final String processDefFormCacheName = "CtProcessDefFormCache";
    public static final String processDefVersionCacheName = "CtProcessDefVersionCache";
    public static final String attributeInstCacheName = "CtAttributeInstCache";
    public static final String attributeInstIdsCacheName = "CtAttributeInstIdsCache";
    public static final String attributeInstHistoryIdsCacheName = "CtAttributeInstHistoryIdsCache";
    public static final String attributeInstHistoryCacheName = "CtAttributeInstHistoryCache";
    public static final String attributeDefCacheName = "CtAttributeDefCache";
    public static final String attributeCacheName = "CtaAttributeCacheName";
    public static final String attributeDefListName = "CtAttributeDefListName";

    public static final String participantSelectName = "CtParticipantSelectCache";

    public static final String activityDefRightName = "CtActivityDefRightCacheCache";

    private volatile RightService rightService;
    private volatile IDSClientService idsClientService;
    private volatile ProcessDefService processDefService;
    private volatile ProcessHistoryService processHistoryService;
    private volatile ProcessInstService processInstService;
    private volatile FDTService fdtService;

    public static CtBPMCacheManager getInstance() {
        if (cacheManager == null) {
            synchronized (THREAD_LOCK) {
                if (cacheManager == null) {
                    cacheManager = new CtBPMCacheManager();
                }
            }
        }
        return cacheManager;
    }

    /* TODO here */
    private boolean cacheEnabled = true;

    public Cache<String, ActivityDef> activityDefCache;
    public Cache<String, ActivityDefRight> activityDefRightCache;
    private Cache<String, RouteDef> routeDefCache;
    private Cache<String, ProcessDef> processDefCache;
    private Cache<String, ProcessDefForm> processDefFormCache;
    public Cache<String, ProcessDefVersion> processDefVersionCache;
    public Cache<String, AttributeDef> attributeDefCache;
    public Cache<String, List<AttributeDef>> attributeDefListCache;


    public Cache<String, ActivityInst> activityInstCache;
    public Cache<String, ActivityInstHistory> activityHistoryCache;
    public Cache<String, RouteInst> routeInstCache;
    public Cache<String, ProcessInst> processInstCache;
    public Cache<String, AttributeInst> attributeInstCache;
    public Cache<String, AttributeInst> attributeInstHistoryCache;
    public Cache<String, List<AttributeInst>> attributeListCache;
    public Cache<String, Map<String, List<String>>> attributeIdListCache;
    public Cache<String, List<String>> attributeInstHistoryIdsCache;
    public Cache<String, Attribute> attributeCache;


    /**
     * Creates a new cache manager.
     *
     * <p>★ 2026-10-21（根治）：<b>构造期不再解析 ESB 服务</b>。</p>
     *
     * <p><b>原缺陷（线上已实证）</b>：构造期用 {@code EsbUtil.parExpression(clazz)} 一次性解析
     * 5 个 ESB 服务，而 {@code @EsbBeanAnnotation} 的实现类位于本模块（ooder-workflow），
     * 打包后处于 fat-jar 的 {@code BOOT-INF/lib/ooder-workflow-*.jar} 内；ESB 注解扫描只枚举
     * {@code Studio.jar} 顶层与外部 {@code lib/**}（启动日志 originPath 列表可证），
     * <b>不展开嵌套依赖</b> ⇒ 这些服务从未注册 ⇒ {@code parExpression} 静默返回 {@code null}，
     * 且 {@code processInstService} 等字段被单例永久缓存为 null：
     * 表现为健康检查 "this.processInstService is null"、所有场景
     * "远程newProcess返回null"、实例永不启动（HUMAN 门随之消失）。</p>
     *
     * <p><b>为什么改惰性</b>：① 解析依赖登录态（ESB 远程上下文），启动期 main 线程可能尚未就绪；
     * ② 单例构造失败会让 {@link #getInstance()} 每次重入并重复失败。
     * 现在构造只做缓存初始化，解析推迟到首次真实使用，并配合
     * {@link #esbService(Class)} 的"动态注册 + 重试 + 失败显式抛错"（<b>不可降级</b>：
     * 核心链路解析不到服务必须立刻失败，绝不返回 null 让上层误判为"远端返回空"）。</p>
     */
    CtBPMCacheManager() {
        initCache();
    }

    /**
     * ESB 服务解析（不可降级）。
     *
     * <p>顺序：常规解析 → 注解级动态注册（{@link EsbBeanFactory#registerService(Class)}，
     * 覆盖"服务类所在 jar 不在 ESB 扫描路径"的场景）→ 再解析。
     * 三步仍拿不到代理 ⇒ <b>抛出 {@link IllegalStateException}</b>，调用方立即失败并暴露真实原因。</p>
     */
    private <T> T esbService(Class<T> clazz) {
        T svc = EsbUtil.parExpression(clazz);
        if (svc != null) {
            return svc;
        }
        synchronized (THREAD_LOCK) {
            svc = EsbUtil.parExpression(clazz);
            if (svc != null) {
                return svc;
            }
            try {
                EsbBeanFactory.getInstance().registerService(clazz);
            } catch (Throwable t) {
                throw new IllegalStateException("ESB 服务动态注册失败(不可降级): " + clazz.getName()
                        + " — " + t.getMessage(), t);
            }
            svc = EsbUtil.parExpression(clazz);
        }
        if (svc == null) {
            throw new IllegalStateException("ESB 服务解析失败(不可降级): " + clazz.getName()
                    + " —— 该类未被 ESB 注解扫描到（检查扫描路径是否覆盖 ooder-workflow），"
                    + "且动态注册后仍无法解析（检查登录态/远程服务地址）。"
                    + " 该服务是流程引擎核心链路，不做降级：请先修复 ESB 注册再执行业务。");
        }
        return svc;
    }

    /** 惰性取 FDTService（首次使用时解析；失败显式抛错）。 */
    private FDTService fdtService() {
        FDTService svc = fdtService;
        if (svc == null) {
            synchronized (THREAD_LOCK) {
                svc = fdtService;
                if (svc == null) {
                    svc = esbService(FDTService.class);
                    fdtService = svc;
                }
            }
        }
        return svc;
    }

    /** 惰性取 RightService（首次使用时解析；失败显式抛错）。 */
    private RightService rightService() {
        RightService svc = rightService;
        if (svc == null) {
            synchronized (THREAD_LOCK) {
                svc = rightService;
                if (svc == null) {
                    svc = esbService(RightService.class);
                    rightService = svc;
                }
            }
        }
        return svc;
    }

    /** 惰性取 ProcessDefService（首次使用时解析；失败显式抛错）。 */
    private ProcessDefService processDefService() {
        ProcessDefService svc = processDefService;
        if (svc == null) {
            synchronized (THREAD_LOCK) {
                svc = processDefService;
                if (svc == null) {
                    svc = esbService(ProcessDefService.class);
                    processDefService = svc;
                }
            }
        }
        return svc;
    }

    /** 惰性取 ProcessHistoryService（首次使用时解析；失败显式抛错）。 */
    private ProcessHistoryService processHistoryService() {
        ProcessHistoryService svc = processHistoryService;
        if (svc == null) {
            synchronized (THREAD_LOCK) {
                svc = processHistoryService;
                if (svc == null) {
                    svc = esbService(ProcessHistoryService.class);
                    processHistoryService = svc;
                }
            }
        }
        return svc;
    }

    /** 惰性取 ProcessInstService（首次使用时解析；失败显式抛错）。 */
    private ProcessInstService processInstService() {
        ProcessInstService svc = processInstService;
        if (svc == null) {
            synchronized (THREAD_LOCK) {
                svc = processInstService;
                if (svc == null) {
                    svc = esbService(ProcessInstService.class);
                    processInstService = svc;
                }
            }
        }
        return svc;
    }


    public void clearActivityInstCache(String activityInstId) {


        if (activityInstId != null) {


            ActivityInst activityInst = null;
            try {
                activityInst = this.getActivityInst(activityInstId);
                //移除活动实例
                this.activityInstCache.remove(activityInstId);
                //移除活动扩展
                this.attributeListCache.remove(activityInstId);
                //移除活动扩展
                this.attributeIdListCache.remove(activityInstId);


                //移除流程实例
                // ★ 2026-11-09：远端正推进/已入历史时 getActivityInst 可能返回 null，
                //   原实现直接 getProcessInstId() → NPE，且 NPE 不被 catch(BPMException) 捕获，
                //   会让整条 routeTo 变成 mainCode=EXCEPTION。
                if (activityInst != null) {
                    this.processInstCache.remove(activityInst.getProcessInstId());

                    this.attributeListCache.remove(activityInst.getProcessInstId());

                    this.attributeIdListCache.remove(activityInst.getProcessInstId());
                }
            } catch (BPMException e) {
                log.warn("[CtBPMCacheManager] clearActivityInstCache 读取活动实例失败(跳过流程级缓存清理): actInstId="
                        + activityInstId + ", err=" + e.getMessage(), e);
            }


        }
    }


    public void clearProcessDefCache(String processDefVersionId) throws JDSException {

        ProcessDefVersion version = this.getProcessDefVersion(processDefVersionId);
        if (version != null) {
            List<ActivityDef> activityDefs = version.getAllActivityDefs();
            for (ActivityDef activityDef : activityDefs) {
                if (activityDef != null) {
                    this.activityDefCache.remove(activityDef.getActivityDefId());
                    activityDefRightCache.remove(activityDef.getActivityDefId());
                    attributeDefListCache.remove(activityDef.getActivityDefId());

                }


            }

            List<RouteDef> routeDefs = version.getAllRouteDefs();
            for (RouteDef routeDef : routeDefs) {
                if (routeDef != null && routeDef.getRouteDefId() != null) {
                    this.routeDefCache.remove(routeDef.getRouteDefId());
                }
            }

            this.processDefVersionCache.remove(processDefVersionId);
            this.processDefCache.remove(version.getProcessDefId());
            processDefFormCache.remove(processDefVersionId);
            attributeDefListCache.remove(processDefVersionId);


        }
    }


    /**
     * Initializes all caches with the correct size and expiration time.
     */
    private void initCache() {
        cacheEnabled = true;

        activityDefCache = CacheManagerFactory.createCache(BPMConstants.CONFIG_KEY, activityDefCacheName, 10 * 1024 * 1024, 1000 * 60 * 60 * 24);

        activityInstCache = CacheManagerFactory.createCache(BPMConstants.CONFIG_KEY, activityInstCacheName, 10 * 1024 * 1024, 1000 * 60 * 60 * 24);

        activityHistoryCache = CacheManagerFactory.createCache(BPMConstants.CONFIG_KEY, activityHistoryCacheName, 10 * 1024 * 1024, 1000 * 60 * 60 * 24);

        routeDefCache = CacheManagerFactory.createCache(BPMConstants.CONFIG_KEY, routeDefCacheName, 10 * 1024 * 1024, 1000 * 60 * 60 * 24);

        routeInstCache = CacheManagerFactory.createCache(BPMConstants.CONFIG_KEY, routeInstCacheName, 10 * 1024 * 1024, 1000 * 60 * 60 * 24);

        processInstCache = CacheManagerFactory.createCache(BPMConstants.CONFIG_KEY, processInstCacheName, 10 * 1024 * 1024, 1000 * 60 * 60 * 24);

        processDefCache = CacheManagerFactory.createCache(BPMConstants.CONFIG_KEY, processDefCacheName, 10 * 1024 * 1024, 1000 * 60 * 60 * 24);

        processDefVersionCache = CacheManagerFactory.createCache(BPMConstants.CONFIG_KEY, processDefVersionCacheName, 10 * 1024 * 1024, 1000 * 60 * 60 * 24);

        processDefFormCache = CacheManagerFactory.createCache(BPMConstants.CONFIG_KEY, processDefFormCacheName, 10 * 1024 * 1024, 1000 * 60 * 60 * 24);

        attributeInstCache = CacheManagerFactory.createCache(BPMConstants.CONFIG_KEY, attributeInstCacheName, 10 * 1024 * 1024, 1000 * 60 * 60 * 24);

        attributeDefCache = CacheManagerFactory.createCache(BPMConstants.CONFIG_KEY, attributeDefCacheName, 10 * 1024 * 1024, 1000 * 60 * 60 * 24);

        attributeDefListCache = CacheManagerFactory.createCache(BPMConstants.CONFIG_KEY, attributeDefListName, 10 * 1024 * 1024, 1000 * 60 * 60 * 24);

        attributeListCache = CacheManagerFactory.createCache(BPMConstants.CONFIG_KEY, attributeInstIdsCacheName, 10 * 1024 * 1024, 1000 * 60 * 60 * 24);


        attributeIdListCache = CacheManagerFactory.createCache(BPMConstants.CONFIG_KEY, "attributeIdListCache", 10 * 1024 * 1024, 1000 * 60 * 60 * 24);


        attributeInstHistoryIdsCache = CacheManagerFactory.createCache(BPMConstants.CONFIG_KEY, attributeInstHistoryIdsCacheName, 10 * 1024 * 1024, 1000 * 60 * 60 * 24);

        attributeInstHistoryCache = CacheManagerFactory.createCache(BPMConstants.CONFIG_KEY, attributeInstHistoryCacheName, 10 * 1024 * 1024, 1000 * 60 * 60 * 24);

        attributeCache = CacheManagerFactory.createCache(BPMConstants.CONFIG_KEY, attributeCacheName, 10 * 1024 * 1024, 1000 * 60 * 60 * 24);


        activityDefRightCache = CacheManagerFactory.createCache(BPMConstants.CONFIG_KEY, activityDefRightName, 10 * 1024 * 1024, 1000 * 60 * 60 * 24);

    }


    public ActivityDefRight getActivityDefRight(String activityDefId) throws JDSException {
        ActivityDefRight activityDefRight = null;
        if (!cacheEnabled) {
            activityDefRight = rightService().getActivityDefRight(activityDefId).get();
        } else { // cache enabled
            activityDefRight = (ActivityDefRight) activityDefRightCache.get(activityDefId);
            if (activityDefRight == null) {
                activityDefRight = rightService().getActivityDefRight(activityDefId).get();
                activityDefRight = new CtActivityDefRight(activityDefRight);
                activityDefRightCache.put(activityDefId, activityDefRight);
            }
        }
        return activityDefRight;

    }


    /**
     * @param activityInstId
     * @return
     * @throws JDSException
     */
    public ActivityInst getActivityInst(String activityInstId) throws BPMException {
        ActivityInst activityInst = null;
        try {
            if (activityInstId != null) {
                if (!cacheEnabled) {
                    activityInst = getIdsClientService().getActivityInst(activityInstId).get();
                } else { // cache enabled
                    activityInst = activityInstCache.get(activityInstId);
                    if (activityInst == null) {
                        synchronized (activityInstId) {
                            activityInst = getIdsClientService().getActivityInst(activityInstId).get();
                            if (activityInst != null) {
                                activityInst = new CtActivityInst(activityInst);
                                activityInstCache.put(activityInstId, activityInst);
                            }

                        }

                    }
                }
            }
        } catch (JDSException e) {
            new BPMException(e);
        }
        return activityInst;
    }

    private IDSClientService getIdsClientService() {
        IDSClientService svc = idsClientService;
        if (svc == null) {
            synchronized (THREAD_LOCK) {
                svc = idsClientService;
                if (svc == null) {
                    // ★ 2026-10-21：与其余核心 ESB 服务同口径 —— 惰性解析 + 动态注册兜底 + 失败显式抛错，
                    //   不再用字符串表达式静默拿到 null。
                    svc = esbService(IDSClientService.class);
                    idsClientService = svc;
                }
            }
        }
        return svc;
    }

//    public ParticipantSelect getParticipantSelect(String selectedId) throws JDSException {
//        ParticipantSelect articipantSelect = null;
//        if (!cacheEnabled) {
//            articipantSelect = formulaService.getParticipantSelect(selectedId).get();
//        } else { // cache enabled
//            articipantSelect = (ParticipantSelect) participantSelectCache.get(selectedId);
//            if (articipantSelect == null) {
//                articipantSelect = formulaService.getParticipantSelect(selectedId).get();
//                articipantSelect = new CtParticipantSelect(articipantSelect);
//                participantSelectCache.put(selectedId, articipantSelect);
//            }
//        }
//        return articipantSelect;
//    }


    /**
     * @param activityDefId
     * @return
     * @throws JDSException
     */
    public ActivityDef getActivityDef(String activityDefId) throws JDSException {
        ActivityDef activityDef = null;
        if (!cacheEnabled) {
            activityDef = this.getIdsClientService().getActivityDef(activityDefId).get();
        } else { // cache enabled
            activityDef = (ActivityDef) activityDefCache.get(activityDefId);
            if (activityDef == null) {
                activityDef = getIdsClientService().getActivityDef(activityDefId).get();
                if (activityDef != null) {
                    activityDef = new CtActivityDef(activityDef);
                    activityDefCache.put(activityDefId, activityDef);
                }

            }
        }
        return activityDef;
    }

    /**
     * @param activityInstHistoryId
     * @return
     * @throws JDSException
     */
    public ActivityInstHistory getActivityInstHistory(String activityInstHistoryId) throws JDSException {
        ActivityInstHistory history = null;
        if (!cacheEnabled) {
            history = getIdsClientService().getActivityInstHistory(activityInstHistoryId).get();
        } else { // cache enabled
            history = (ActivityInstHistory) activityHistoryCache.get(activityInstHistoryId);
            if (history == null) {
                synchronized (activityInstHistoryId) {
                    history = getIdsClientService().getActivityInstHistory(activityInstHistoryId).get();
                    history = new CtActivityInstHistory(history);
                    activityHistoryCache.put(activityInstHistoryId, history);
                }
            }
        }
        return history;
    }

    /**
     * @param processDefId
     * @return
     * @throws JDSException
     */
    public ProcessDef getProcessDef(String processDefId) throws JDSException {
        ProcessDef processDef = null;
        if (!cacheEnabled) {
            processDef = getIdsClientService().getProcessDef(processDefId).get();
        } else { // cache enabled
            processDef = processDefCache.get(processDefId);
            if (processDef == null) {
                processDef = getIdsClientService().getProcessDef(processDefId).get();
                if (processDef != null) {
                    processDef = new CtProcessDef(processDef);
                    processDefCache.put(processDefId, processDef);
                }

            }
        }
        return processDef;
    }

    /**
     * @param processDefVersionId
     * @return
     * @throws JDSException
     */
    public ProcessDefVersion getProcessDefVersion(String processDefVersionId) throws JDSException {
        ProcessDefVersion processDefVersion = null;
        if (!cacheEnabled) {
            processDefVersion = getIdsClientService().getProcessDefVersion(processDefVersionId).get();
        } else { // cache enabled
            processDefVersion = (ProcessDefVersion) processDefVersionCache.get(processDefVersionId);
            if (processDefVersion == null) {
                processDefVersion = getIdsClientService().getProcessDefVersion(processDefVersionId).get();
                processDefVersion = new CtProcessDefVersion(processDefVersion);
                processDefVersionCache.put(processDefVersionId, processDefVersion);

            }
        }
        return processDefVersion;
    }


    /**
     * @param processInstId
     * @return
     * @throws JDSException
     */
    public ProcessInst getProcessInst(String processInstId) throws JDSException {
        ProcessInst processInst = null;
        if (!cacheEnabled) {
            processInst = getIdsClientService().getProcessInst(processInstId).get();
        } else { // cache enabled
            processInst = (ProcessInst) processInstCache.get(processInstId);
            if (processInst == null) {
                synchronized (processInstId) {
                    processInst = getIdsClientService().getProcessInst(processInstId).get();
                    processInst = new CtProcessInst(processInst);
                    processInstCache.put(processInstId, processInst);
                }
            }
        }
        return processInst;
    }

    /**
     * ★ D-W21 C 批（2026-11-06）：只失效、不回源。
     *
     * <p>用于"必须看后端真值"的读路径（如 {@code processinst/get?refresh=true} 与
     * 完成后的重读窗口）。调用方清完后自行 {@link #getProcessInst(String)} 即回源，
     * 避免把"清缓存"和"读一次"绑在一起、被后续缓存写入掩盖。</p>
     */
    public void evictProcessInstCache(String processInstId) {
        if (processInstId != null && processInstCache != null) {
            processInstCache.remove(processInstId);
        }
    }

    /**
     * @param routeInstId
     * @return
     * @throws JDSException
     */
    public RouteInst getRouteInst(String routeInstId) throws JDSException {
        RouteInst routeInst = null;
        if (!cacheEnabled) {
            routeInst = getIdsClientService().getRouteInst(routeInstId).get();
        } else { // cache enabled
            routeInst = (RouteInst) routeInstCache.get(routeInstId);
            if (routeInst == null) {
                routeInst = getIdsClientService().getRouteInst(routeInstId).get();
                routeInst = new CtRouteInst(routeInst);
                routeInstCache.put(routeInstId, routeInst);
            }
        }
        return routeInst;
    }

    /**
     * @param routeDefId
     * @return
     * @throws JDSException
     */
    public RouteDef getRouteDef(String routeDefId) throws JDSException {
        RouteDef routeDef = null;
        if (routeDefId != null) {
            if (!cacheEnabled) {
                routeDef = getIdsClientService().getRouteDef(routeDefId).get();
            } else { // cache enabled
                routeDef = routeDefCache.get(routeDefId);
                if (routeDef == null) {
                    routeDef = getIdsClientService().getRouteDef(routeDefId).get();
                    routeDef = new CtRouteDef(routeDef);
                    routeDefCache.put(routeDefId, routeDef);
                }
            }
        }

        return routeDef;
    }


    /**
     * @return Returns the cacheEnabled.
     */
    public boolean isCacheEnabled() {
        return cacheEnabled;
    }


    public List<ActivityInst> getActivityInstList(String processInstId) throws JDSException {
        List<ActivityInst> activityInsts = new ArrayList<ActivityInst>();
        BPMCondition condition = new BPMCondition(BPMConditionKey.ACTIVITYINST_PROCESSINST_ID, Operator.EQUALS, processInstId);

        /**
         * ★ 2026-11-18（D2）：**必须带 rightCondition**。
         *
         * <p>原实现只设 {@code condition + page}，新版 bpm-server 对缺失 rightCondition 的请求
         * 直接回 {@code Error Code: 1005 right condition is required/unsupported}，
         * 导致「活动实例列表恒空 → 当前环节退化为『开始/未命名环节』→ 待办不生成」。</p>
         *
         * <p>这里取 {@code CONDITION_ALLWORK}：查询已按 processInstId 精确过滤，
         * 不按人裁剪；调用方（如 currentActivityName）需要看到该实例的全部活动。</p>
         */
        ListResultModel<List<ActivityInst>> model = getActivityInstList(
                condition, RightConditionEnums.CONDITION_ALLWORK, null, null);
        if (model != null && model.getData() != null) {
            activityInsts = model.getData();
        }
        return activityInsts;
    }

    public ReturnType routeTo(RouteBean routeBean) {
        try {
            // ★ 2026-11-05（D-W09）：路由会改流程状态（含推进到 END 触发 completing），
            //   旧实现只清活动缓存不清流程缓存 → 完成后 processinst/get 仍返回 RUNNING（实测）。
            String processInstId = null;
            try {
                ActivityInst inst = this.getActivityInst(routeBean.getActivityInstId());
                processInstId = inst == null ? null : inst.getProcessInstId();
            } catch (Exception ignore) {
                // 缓存未命中/远端不可达时跳过流程缓存失效，不影响路由本身
            }
            this.activityInstCache.remove(routeBean.getActivityInstId());

            ReturnType rt = getIdsClientService().routeto(routeBean).get();
            if (processInstId != null && !processInstId.isEmpty()) {
                this.processInstCache.remove(processInstId);
            }
            return rt;

        } catch (JDSException e) {
            // ★ 2026-09-12: **不得静默吞异常** —— 原先此处直接返回 MAINCODE_FAIL（message/subCode 均为空），
            //   真机表现为 `routeTo: <actInst> → <target>, success=false, mainCode=MAINCODE_FAIL, message=`，
            //   远端拒绝/链路异常的真实原因（JDSException）被完全吞掉，排障只能靠猜。
            log.warn("CtBPMCacheManager.routeTo 远端 routeto 失败: activityInstId=" + routeBean.getActivityInstId()
                    + ", nextActivityDefId=" + routeBean.getNextActivityDefId()
                    + ", uiAction=" + routeBean.getUIAction(), e);
            return new ReturnType(ReturnType.MAINCODE_FAIL);
        }

    }

    public ReturnType mrouteto(RouteToBean routetoBean) {
        ReturnType returnType = new ReturnType(ReturnType.MAINCODE_FAIL);
        try {
            ActivityInst inst = this.getActivityInst(routetoBean.getActivityInstId());

            this.activityInstCache.remove(routetoBean.getActivityInstId());
            returnType = getIdsClientService().mrouteto(routetoBean).get();
            this.processInstCache.remove(inst.getProcessInstId());
        } catch (JDSException e) {
            // ★ 2026-09-12: 同上 —— 原实现连异常都不记录，直接返回 MAINCODE_FAIL。
            log.warn("CtBPMCacheManager.mrouteto 远端 mrouteto 失败: activityInstId="
                    + routetoBean.getActivityInstId(), e);
            // return new ReturnType(ReturnType.MAINCODE_FAIL);
        }

        return returnType;
    }

    public ReturnType endRead(String activityInstId) {
        try {
            this.activityInstCache.remove(activityInstId);
            return getIdsClientService().endRead(activityInstId).get();
        } catch (JDSException e) {
            return new ReturnType(ReturnType.MAINCODE_FAIL);
        }
    }

    public ReturnType takeBack(String activityInstId) {
        try {
            this.activityInstCache.remove(activityInstId);
            return getIdsClientService().takeBack(activityInstId).get();
        } catch (JDSException e) {
            return new ReturnType(ReturnType.MAINCODE_FAIL);
        }
    }

    public ReturnType routeBack(String fromActivityInstID,
                                String toActivityInstHistoryID) {
        try {
            this.activityInstCache.remove(fromActivityInstID);
            return getIdsClientService().routeBack(fromActivityInstID, toActivityInstHistoryID).get();
        } catch (JDSException e) {
            return new ReturnType(ReturnType.MAINCODE_FAIL);
        }
    }

    public ReturnType signReceive(String activityInstId) {
        try {
            this.activityInstCache.remove(activityInstId);
            return getIdsClientService().signReceive(activityInstId).get();
        } catch (JDSException e) {
            return new ReturnType(ReturnType.MAINCODE_FAIL);
        }
    }

    /**
     * ★ 2026-11-01（P0-2b）：签收（显式办理人）—— 走服务端 signReceiveWithUser，
     * 解决"代理调用人无法签收（服务端只认 BPM 会话用户 app_admin）"。
     */
    public ReturnType signReceive(String activityInstId, String actingUserId) {
        try {
            this.activityInstCache.remove(activityInstId);
            return getIdsClientService().signReceiveWithUser(activityInstId, actingUserId).get();
        } catch (JDSException e) {
            return new ReturnType(ReturnType.MAINCODE_FAIL);
        }
    }

    /** ★ 2026-11-01（P0-2b）：阅毕（显式用户）。 */
    public ReturnType endRead(String activityInstId, String actingUserId) {
        try {
            this.activityInstCache.remove(activityInstId);
            return getIdsClientService().endReadWithUser(activityInstId, actingUserId).get();
        } catch (JDSException e) {
            return new ReturnType(ReturnType.MAINCODE_FAIL);
        }
    }

    public ReturnType suspendActivityInst(String activityInstId) {
        try {
            this.activityInstCache.remove(activityInstId);
            return getIdsClientService().suspendActivityInst(activityInstId).get();
        } catch (JDSException e) {
            return new ReturnType(ReturnType.MAINCODE_FAIL);
        }
    }

    public ReturnType resumeActivityInst(String activityInstId) {
        try {
            this.activityInstCache.remove(activityInstId);
            return getIdsClientService().resumeActivityInst(activityInstId).get();
        } catch (JDSException e) {
            return new ReturnType(ReturnType.MAINCODE_FAIL);
        }
    }


    public List<AttributeDef> getProcessDefAttributes(String processVersionDefId) throws JDSException {
        List<AttributeDef> attributeDefs = attributeDefListCache.get(processVersionDefId);
        if (attributeDefs == null) {
            try {
                if (attributeDefs == null) {
                    attributeDefs = new ArrayList<AttributeDef>();
                    List<AttributeDef> dbattributeDefs = processDefService().loadProcessDefArrtibutes(processVersionDefId).get();
                    if (dbattributeDefs != null) {
                        for (int k = 0; k < dbattributeDefs.size(); k++) {
                            AttributeDef attributeDef = dbattributeDefs.get(k);
                            if (attributeDef != null) {
                                attributeDef = new CtAttributeDef(attributeDef);
                                attributeDefs.add(attributeDef);
                                this.attributeDefCache.put(attributeDef.getId(), attributeDef);
                            }
                        }
                    }
                    attributeDefListCache.put(processVersionDefId, attributeDefs);
                }

            } catch (JDSException e) {
                e.printStackTrace();
            }
        }
        return attributeDefs;
    }

    public List<String> getActivityInstRightAttribute(String activityInstId, ActivityInstRightAtt group) throws JDSException {
        List<String> ids = null;
        Map<String, List<String>> arrMap = attributeIdListCache.get(activityInstId);

        if (arrMap == null) {
            arrMap = new HashMap<String, List<String>>();
            attributeIdListCache.put(activityInstId, arrMap);
        }


        if (arrMap.get(group.getType()) == null) {
            ids = rightService().getActivityInstRightAttribute(activityInstId, group).get();
            arrMap.put(group.getType(), ids);
            attributeIdListCache.put(activityInstId, arrMap);

        } else {
            ids = arrMap.get(group.getType());
        }
        return ids;
    }

    public List<AttributeInst> getActivityInstAttributes(String activityInstId) throws JDSException {
        List<AttributeInst> attributeInsts = new ArrayList<AttributeInst>();

        if (attributeListCache.get(activityInstId) == null) {
            List<AttributeInst> remoteAttributeInsts = processInstService().loadActivityInstArrtibutes(activityInstId).get();

            if (remoteAttributeInsts != null) {
                for (AttributeInst attributeInst : remoteAttributeInsts) {
                    if (attributeInst != null) {
                        attributeInst = new CtAttributeInst(attributeInst);
                        attributeInsts.add(attributeInst);
                    }
                }
                attributeListCache.put(activityInstId, attributeInsts);
            }

        } else {
            attributeInsts = attributeListCache.get(activityInstId);
        }


        return attributeInsts;
    }

    public List<AttributeInst> getActivityInstHistoryAttributes(String activityInstHistoryId) throws JDSException {
        List<AttributeInst> attributeInsts = new ArrayList<AttributeInst>();
        List<String> attributeInstHistoryIds = attributeInstHistoryIdsCache.get(activityInstHistoryId);

        if (attributeInstHistoryIds == null) {
            attributeInstHistoryIds = processHistoryService().loadActivityInstHistoryArrtibuteIds(activityInstHistoryId).get();
        }

        List<String> loadattributeInstIds = new ArrayList<String>();
        for (String attributeInstId : attributeInstHistoryIds) {
            AttributeInst attributeInst = attributeInstHistoryCache.get(attributeInstId);
            if (attributeInst != null) {
                attributeInsts.add(attributeInst);
            } else {
                loadattributeInstIds.add(attributeInstId);
            }
        }
        if (loadattributeInstIds.size() > 0) {
            List<AttributeInst> remoteAttributeInsts = processHistoryService().loadActivityInstHistoryArrtibutes(loadattributeInstIds.toArray(new String[loadattributeInstIds.size()])).get();
            attributeInsts.addAll(remoteAttributeInsts);
        }


        return attributeInsts;
    }


    public List<AttributeInst> getProcessInstAttributes(String processInstId) throws JDSException {

        List<AttributeInst> attributeInsts = new ArrayList<AttributeInst>();

        if (attributeListCache.get(processInstId) == null) {

            List<AttributeInst> remoteAttributeInsts = processInstService().loadProcessInstArrtibutes(processInstId).get();
            if (remoteAttributeInsts != null) {
                for (AttributeInst attributeInst : remoteAttributeInsts) {

                    if (attributeInst != null) {
                        attributeInst = new CtAttributeInst(attributeInst);
                        attributeInsts.add(attributeInst);
                    }
                }
                attributeListCache.put(processInstId, attributeInsts);
            }

        } else {
            attributeInsts = attributeListCache.get(processInstId);
        }


        return attributeInsts;
    }


    public void setActivityInstAttribute(String activityInstId, String name, String value) throws JDSException {

        processInstService().setActivityInstAttribute(activityInstId, name, value);
    }


    public List<ActivityInstHistory> getActivityInstHistoryListByActvityInst(String activityInstId) throws JDSException {
        List<ActivityInstHistory> historyList = new ArrayList<ActivityInstHistory>();
        List<String> historyIds = processHistoryService().getActivityInstHistoryListByActvityInst(activityInstId).get();

        return fillActivityInstHistory(historyIds);

    }

    public List<ActivityInstHistory> getRouteBackActivityHistoryInstList(String activityInstId) throws JDSException {
        List<ActivityInstHistory> historyList = new ArrayList<ActivityInstHistory>();
        List<String> historyIds = processHistoryService().getRouteBackActivityHistoryInstList(activityInstId).get();

        return fillActivityInstHistory(historyIds);
    }


    public ProcessDefForm getProcessFormDef(String processDefVersionId) {
        ProcessDefForm processDefForm = this.processDefFormCache.get(processDefVersionId);
        try {
            if (processDefForm == null) {
                ProcessDefForm rprocessDefForm = fdtService().getProcessDefForm(processDefVersionId).get();
                // ★ 2026-10-07(4-B-7 修复 E)：该版本**没有表单定义**时（如财务流程/流程编排类定义）
                //   远端返回 null。原实现直接 `new CtProcessDefForm(null)` ⇒ 构造器首行解引用入参
                //   即 NullPointerException（且此处只 catch JDSException，NPE 直接冒泡）
                //   ⇒ VFSFileEngine#startProcessInst 取表单模块建文件夹时崩 ⇒ 远程 newProcess 失败
                //   ⇒ 该财务流程无法启动。此处按"无表单"语义返回 null，由调用方容忍。
                if (rprocessDefForm == null) {
                    return null;
                }
                processDefForm = new CtProcessDefForm(rprocessDefForm);
                processDefFormCache.put(processDefVersionId, processDefForm);
            }
        } catch (JDSException e) {
            e.printStackTrace();
        } catch (RuntimeException e) {
            // 防御：缓存未命中且远端异常时不再让 NPE/其它运行时异常冒泡打断流程启动
            e.printStackTrace();
        }
        return processDefForm;
    }

    public List<FormClassBean> getAllDataFormDef(String activityDefId) {
        try {

            ActivityDef activityDef = this.getActivityDef(activityDefId);

            List<FormClassBean> formList = (List<FormClassBean>) JDSActionContext.getActionContext().getContext().get("visForm[" + activityDefId + "]");

//            if (formList == null) {
//
//                formList = new ArrayList<FormClassBean>();
//               // String path = OrgConstants.WORKFLOWBASEPATH + OrgConstants.WORKFLOWFORMPATH + activityDef.getProcessDefVersionId() + "/" + activityDef.getActivityDefId() + "/";
//
//                formList = getVfsFormClassBeanListByPath(path, formList);
//                // JDSActionContext.getActionContext().getContext().put("visForm[" + activityDefId + "]", formList);
//
//                List processDefForm = this.getProcessDefAllDataFormDef(activityDef.getProcessDefVersionId());
//                formList = compForm(formList, processDefForm);
//            }

            return formList;

            //  return fdtService().getAllActivityDataFormDef(activityDefId).get();
        } catch (JDSException e) {
            e.printStackTrace();
        }
        return null;
    }


    private List compForm(List<FormClassBean> activityFormList, List<FormClassBean> prcoessFormList) {
        List formList = activityFormList;

        for (int k = 0; k < prcoessFormList.size(); k++) {
            FormClassBean processForm = prcoessFormList.get(k);
            String processFormId = processForm.getId();
            boolean hasid = hasId(activityFormList, processFormId);
            if (!hasid) {
                formList.add(processForm);
            }
        }
        return formList;

    }

    private boolean hasId(List<FormClassBean> activityFormList, String id) {

        boolean hasId = false;
        for (int k = 0; k < activityFormList.size(); k++) {
            FormClassBean activityForm = activityFormList.get(k);
            String formId = activityForm.getId();
            if (formId.equals(id)) {
                return true;
            }
        }
        return hasId;

    }

    public List<FormClassBean> getActivityDefAllDataFormDef(String activityDefId) throws BPMException {

        List<FormClassBean> formList = (List<FormClassBean>) JDSActionContext.getActionContext().getContext().get("visForm[" + activityDefId + "]");
        try {
            if (formList == null) {
                ActivityDef activityDef = null;

                activityDef = this.getActivityDef(activityDefId);

                ProcessDef pdf = activityDef.getProcessDef();
                formList = new ArrayList<FormClassBean>();
//                String path = OrgConstants.WORKFLOWBASEPATH + OrgConstants.WORKFLOWFORMPATH + activityDef.getProcessDefVersionId() + "/" + activityDef.getActivityDefId() + "/";
//
//                formList = getVfsFormClassBeanListByPath(path, formList);
//                // JDSActionContext.getActionContext().getContext().put("visForm[" + activityDefId + "]", formList);

                List processDefForm = this.getProcessDefAllDataFormDef(activityDef.getProcessDefVersionId());
                formList = compForm(formList, processDefForm);

            }
        } catch (JDSException e) {
            e.printStackTrace();
        }

        return formList;
    }


    public List<FormClassBean> getProcessDefAllDataFormDef(String processDefVersionId) throws JDSException {

        List<FormClassBean> formList = new ArrayList<FormClassBean>();
        ProcessDefVersion processDefVersion = processDefVersion = this.getProcessDefVersion(processDefVersionId);

//
//        String path = OrgConstants.WORKFLOWBASEPATH + OrgConstants.WORKFLOWFORMPATH + processDefVersionId + "/";
//
//        formList = getVfsFormClassBeanListByPath(path, formList);

        return formList;
    }

    ;


    public List<FormClassBean> getVfsFormClassBeanListByPath(String path, List<FormClassBean> formList) {


        try {
            Folder folder = CtVfsFactory.getCtVfsService().getFolderByPath(path);

            if (folder != null) {
                List<FileInfo> files = folder.getFileList();
                for (int k = 0; k < files.size(); k++) {
                    FileInfo fileInfo = files.get(k);
                    FormClassBean formClassBean = null;
                    try {
                        formClassBean = FormClassFactory.getInstance().vfsfile2FormClassbean(fileInfo.getPath());
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                    if (formClassBean != null) {
                        formList.add(formClassBean);
                    }

                }

            }
        } catch (JDSException e1) {
            // TODO Auto-generated catch block
            e1.printStackTrace();
        }

        return formList;
    }


    public FormClassBean getActivityDefMainForm(String activityDefId, Map<RightCtx, Object> ctx) throws BPMException {

        FormClassBean formClassBean = new FormClassBean();

        ActivityDef activityDef = null;
        try {
            activityDef = this.getActivityDef(activityDefId);
        } catch (JDSException e) {
            e.printStackTrace();
        }

        String mdforms = null;
        if ((activityDef.getAttribute("APPLICATION.VFSFORM")) != null) {
            mdforms = activityDef.getAttribute("APPLICATION.VFSFORM").toString();
        }
        String[] formsArr = null;
        if (mdforms != null) {
            formsArr = mdforms.split(":");
            for (int k = 0; formsArr.length > k; k++) {

                try {
                    String value = activityDef.getAttribute("APPLICATION.VFSFORM." + formsArr[k]).toString();
                    formClassBean.setId(formsArr[k]);
                    formClassBean.setName(value.split(";")[0]);
                    formClassBean.setExperss(value.split(";")[1]);

                } catch (Exception e) {
                    throw new BPMException(e);
                }

            }
        }
        return formClassBean;
    }

    public List<String> getActivityHistoryRightAttribute(String activityHistoryId, ActivityInstHistoryAtt name) throws JDSException {

        List<String> ids = null;
        Map<String, List<String>> arrMap = attributeIdListCache.get(activityHistoryId);

        if (arrMap == null) {
            arrMap = new HashMap<String, List<String>>();
            attributeIdListCache.put(activityHistoryId, arrMap);
        }


        if (arrMap.get(name.getType()) == null) {
            ids = rightService().getActivityInstHistoryRightAttribute(activityHistoryId, name).get();
            arrMap.put(name.getType(), ids);
            attributeIdListCache.put(activityHistoryId, arrMap);

        } else {
            ids = arrMap.get(name.getType());
        }
        return ids;

    }

    public String getActivityHistoryPersonAttribute(String activityHistoryId, String personId, String name) {
        return null;
    }

    public void setActivityHistoryPersonAttribute(String activityHistoryId, String personId, String name, String value) {
    }

    public void setActivityHistoryAttribute(String activityDefId, String name, String value) {
        processHistoryService().setActivityHistoryAttribute(activityDefId, name, value);
    }


    public String getProcessInstPersonAttribute(String processInstId, String personId, String name) {
        return null;
    }

    public void setProcessInstAttribute(String processInstId, String name, String value) {
        processInstService().setProcessInstAttribute(processInstId, name, value);
    }


    public ReturnType updateProcessInstName(String processInstId, String name) {
        try {
            return this.getIdsClientService().updateProcessInstName(processInstId, name).get();
        } catch (JDSException e) {
            e.printStackTrace();
        }
        return new ReturnType(ReturnType.MAINCODE_FAIL);
    }

    public ReturnType updateProcessInstUrgency(String processInstId, String urgency) {

        try {
            return this.getIdsClientService().updateProcessInstUrgency(processInstId, urgency).get();
        } catch (JDSException e) {
            e.printStackTrace();
        }
        return new ReturnType(ReturnType.MAINCODE_FAIL);
    }

    public ReturnType suspendProcessInst(String processInstId) {
        try {
            return this.getIdsClientService().suspendProcessInst(processInstId).get();
        } catch (JDSException e) {
            e.printStackTrace();
        }
        return new ReturnType(ReturnType.MAINCODE_FAIL);
    }

    public ReturnType resumeProcessInst(String processInstId) {
        try {
            return this.getIdsClientService().resumeProcessInst(processInstId).get();
        } catch (JDSException e) {
            e.printStackTrace();
        }
        return new ReturnType(ReturnType.MAINCODE_FAIL);
    }


    public ReturnType abortProcessInst(String processInstId) {
        try {
            return this.getIdsClientService().abortProcessInst(processInstId).get();
        } catch (JDSException e) {
            e.printStackTrace();
        }
        return new ReturnType(ReturnType.MAINCODE_FAIL);
    }

    public ReturnType completeProcessInst(String processInstId) {
        try {
            // ★ 2026-11-05（D-W09）：完成后必须失效流程缓存，否则 processinst/get 仍返回 RUNNING
            //   （实测：DB 已 COMPLETED、事件已发 completed，接口仍读旧缓存）。
            ReturnType rt = this.getIdsClientService().completeProcessInst(processInstId).get();
            this.processInstCache.remove(processInstId);
            return rt;
        } catch (JDSException e) {
            e.printStackTrace();
            this.processInstCache.remove(processInstId);
        }
        return new ReturnType(ReturnType.MAINCODE_FAIL);
    }

    public ReturnType deleteProcessInst(String processInstId) {
        try {
            return this.getIdsClientService().deleteProcessInst(processInstId).get();
        } catch (JDSException e) {
            e.printStackTrace();
        }
        return new ReturnType(ReturnType.MAINCODE_FAIL);
    }

    public ListResultModel<List<ActivityInstHistory>> getActivityInstHistoryListByProcessInst(String processInstId) {
        ListResultModel<List<ActivityInstHistory>> historyModule = new ListResultModel<>();
        List<String> historyIds = null;
        try {
            ListResultModel<List<String>> module = processHistoryService().getActivityInstHistoryListByProcessInst(processInstId);

            historyIds = module.get();
            historyModule.setSize(module.getSize());
            List<ActivityInstHistory> histories = fillActivityInstHistory(historyIds);
            historyModule.setData(histories);
        } catch (JDSException e) {
            e.printStackTrace();
        }

        return historyModule;
    }

    public List<ActivityInstHistory> fillActivityInstHistory(List<String> historyIds) {

        if (historyIds == null) {
            return new ArrayList<ActivityInstHistory>();
        }
        List<ActivityInstHistory> histories = new ArrayList<ActivityInstHistory>();
        try {
            List<String> loadIds = new ArrayList<String>();
            for (String historyId : historyIds) {
                ActivityInstHistory history = activityHistoryCache.get(historyId);
                if (history == null) {
                    loadIds.add(historyId);
                }
            }

            if (loadIds.size() > 0) {
                List<ActivityInstHistory> remotehistories = null;

                remotehistories = processHistoryService().loadHistoryActivityInstHistoryList(loadIds.toArray(new String[loadIds.size()])).get();

                for (ActivityInstHistory his : remotehistories) {
                    his = new CtActivityInstHistory(his);
                    activityHistoryCache.put(his.getActivityHistoryId(), his);

                }
            }
            for (String id : historyIds) {

                histories.add(this.getActivityInstHistory(id));

            }
        } catch (JDSException e) {
            e.printStackTrace();
        }
        return histories;
    }


    /**
     * ★ R3(2026-09-06): 兼容入口 — 无 ctx（系统/会话身份），委托 3 参版本
     */
    public ListResultModel<List<ActivityInstHistory>> getActivityInstHistoryList(BPMCondition condition, RightConditionEnums conditionEnus) {
        return getActivityInstHistoryList(condition, conditionEnus, null);
    }

    /**
     * ★ R3(2026-09-06): 取得符合条件的所有历史活动实例（按用户权限过滤）
     * <p>ctx 经 WebRightCondition 透传引擎端（bpm-server ProcessHistoryServiceImpl →
     * WorkflowClientServiceImpl.getActivityInstHistoryList），实现多用户维度历史过滤；
     * 修复原实现丢弃 ctx 导致"历史列表不按操作者过滤"的问题。</p>
     */
    public ListResultModel<List<ActivityInstHistory>> getActivityInstHistoryList(BPMCondition condition, RightConditionEnums conditionEnus, Map<RightCtx, Object> ctx) {
        ListResultModel<List<ActivityInstHistory>> historyModule = new ListResultModel<>();
        List<String> historyIds = null;
        try {
            WebRightCondition webcondition = new WebRightCondition();
            // ★ F0(2026-09-06): condition 可能为 null(如 ProcessInstProxyController 列表端点传 null)，
            //   原实现直接 condition.getPage() → NPE(远端 activity/list code=-1)。此处防御性置默认分页。
            if (condition == null) {
                condition = new BPMCondition();
                condition.setPage(new Page(1, 1000));
            }
            webcondition.setCondition(condition);
            webcondition.setRightCondition(conditionEnus);
            webcondition.setCtx(ctx);
            webcondition.setPage(condition.getPage());
            ListResultModel<List<String>> module = processHistoryService().getActivityInstHistoryList(webcondition);

            historyIds = module.get();
            historyModule.setSize(module.getSize());
            List<ActivityInstHistory> histories = fillActivityInstHistory(historyIds);
            historyModule.setData(histories);
        } catch (JDSException e) {
            e.printStackTrace();
        }

        return historyModule;
    }


    public ListResultModel<List<ProcessDefVersion>> getProcessDefVersionList(BPMCondition condition) {
        List<ProcessDefVersion> procesDefVersions = new ArrayList<ProcessDefVersion>();
        ListResultModel<List<ProcessDefVersion>> module = new ListResultModel<>();
        List<String> versionIds = new ArrayList<String>();

        try {
            ListResultModel<List<String>> idmodule = processDefService().getProcessDefVersionIdList(condition);

            versionIds = idmodule.get();
            module.setSize(idmodule.getSize());

            List<String> loadIds = new ArrayList<String>();

            for (String versionid : versionIds) {
                ProcessDefVersion version = this.processDefVersionCache.get(versionid);

                if (version == null) {
                    loadIds.add(versionid);
                }
            }
            if (loadIds.size() > 0) {
                List<ProcessDefVersion> remoteInsts = processDefService().getProcessDefVersionList(loadIds.toArray(new String[loadIds.size()])).get();
                for (ProcessDefVersion processDefVersion : remoteInsts) {
                    processDefVersion = new CtProcessDefVersion(processDefVersion);
                    processDefVersionCache.put(processDefVersion.getProcessDefVersionId(), processDefVersion);

                }
            }

            for (String id : versionIds) {
                procesDefVersions.add(this.getProcessDefVersion(id));
            }
            module.setData(procesDefVersions);
        } catch (JDSException e) {
            e.printStackTrace();
        }
        return module;
    }

    public ListResultModel<List<ProcessDef>> getProcessDefList(BPMCondition condition, Filter filter, Map<RightCtx, Object> ctx) {
        List<String> defIds = new ArrayList<String>();
        ListResultModel<List<ProcessDef>> module = new ListResultModel<>();
        List<ProcessDef> procesDefs = new ArrayList<ProcessDef>();
        try {

            ListResultModel<List<String>> idmodule = processDefService().getProcessDefIdList(condition);

            defIds = idmodule.get();
            module.setSize(idmodule.getSize());
            List<String> loadIds = new ArrayList<String>();

            for (String defId : defIds) {
                ProcessDef ProcessDef = this.processDefCache.get(defId);
                if (ProcessDef == null) {
                    loadIds.add(defId);
                }
            }
            if (loadIds.size() > 0) {
                List<ProcessDef> remoteInsts = processDefService().getProcessDefList(loadIds.toArray(new String[loadIds.size()])).get();

                for (ProcessDef processDef : remoteInsts) {
                    processDef = new CtProcessDef(processDef);
                    processDefCache.put(processDef.getProcessDefId(), processDef);
                }
            }

            for (String id : defIds) {
                procesDefs.add(this.getProcessDef(id));
            }
            module.setData(procesDefs);
        } catch (JDSException e) {
            e.printStackTrace();
        }
        return module;
    }


    public ListResultModel<List<ProcessInst>> getProcessInstList(BPMCondition condition, RightConditionEnums conditionEnus, Filter filter, Map<RightCtx, Object> ctx) {
        List<ProcessInst> processInsts = new ArrayList<ProcessInst>();
        ListResultModel<List<ProcessInst>> module = new ListResultModel<>();
        List<String> processInstIds = null;
        try {
            WebRightCondition webcondition = new WebRightCondition();
            // ★ F0(2026-09-06): condition 可能为 null(如 ProcessInstProxyController 列表端点传 null)，
            //   原实现直接 condition.getPage() → NPE(远端 activity/list code=-1)。此处防御性置默认分页。
            if (condition == null) {
                condition = new BPMCondition();
                condition.setPage(new Page(1, 1000));
            }
            webcondition.setCondition(condition);
            webcondition.setRightCondition(conditionEnus);
            webcondition.setFilter(filter);
            webcondition.setCtx(ctx);
            webcondition.setPage(condition.getPage());

            ListResultModel<List<String>> idmodule = processInstService().getProcessInstList(webcondition);

            processInstIds = idmodule.get();
            for (String processInstId : processInstIds) {
                processInsts.add(this.getProcessInst(processInstId));
            }
            List<String> loadIds = new ArrayList<String>();

            for (String processInstId : processInstIds) {
                ProcessInst processInst = this.processInstCache.get(processInstId);
                if (processInst == null) {
                    loadIds.add(processInstId);
                }
            }
            if (loadIds.size() > 0) {
                List<ProcessInst> remoteInsts = processInstService().loadProcessInstLists(loadIds.toArray(new String[loadIds.size()])).get();

                for (ProcessInst processInst : remoteInsts) {
                    processInst = new CtProcessInst(processInst);
                    processInstCache.put(processInst.getProcessInstId(), processInst);


                }


            }
            for (String id : processInstIds) {
                processInsts.add(this.getProcessInst(id));
            }
            module.setData(processInsts);

        } catch (JDSException e) {
            e.printStackTrace();
        }

        return module;
    }

    public ListResultModel<List<ActivityInst>> getActivityInstList(BPMCondition condition, RightConditionEnums conditionEnus, Filter filter, Map<RightCtx, Object> ctx) {
        List<ActivityInst> activityInsts = new ArrayList<ActivityInst>();
        ListResultModel<List<ActivityInst>> activityInstsModel = new ListResultModel<>();
        List<String> activityInstIds = null;
        try {

            WebRightCondition webcondition = new WebRightCondition();
            // ★ F0(2026-09-06): condition 可能为 null(如 ProcessInstProxyController 列表端点传 null)，
            //   原实现直接 condition.getPage() → NPE(远端 activity/list code=-1)。此处防御性置默认分页。
            if (condition == null) {
                condition = new BPMCondition();
                condition.setPage(new Page(1, 1000));
            }
            webcondition.setCondition(condition);
            webcondition.setRightCondition(conditionEnus);
            webcondition.setFilter(filter);
            webcondition.setCtx(ctx);
            webcondition.setPage(condition.getPage());

            ListResultModel<List<String>> idmodel = processInstService().getActivityInstList(webcondition);


            activityInstIds = idmodel.get();
            activityInstsModel.setSize(idmodel.getSize());
//            for (String activityInstId : activityInstIds) {
//                activityInsts.add(this.getActivityInst(activityInstId));
//            }
            List<String> loadIds = new ArrayList<String>();

            for (String activityInstId : activityInstIds) {
                ActivityInst activityInst = this.activityInstCache.get(activityInstId);
                if (activityInst == null) {
                    loadIds.add(activityInstId);
                }
            }
            if (loadIds.size() > 0) {
                List<ActivityInst> remoteInsts = processInstService().loadActivityInstList(loadIds.toArray(new String[loadIds.size()])).get();
                for (ActivityInst activityInst : remoteInsts) {
                    activityInst = new CtActivityInst(activityInst);
                    activityInstCache.put(activityInst.getActivityInstId(), activityInst);
                }
            }


            for (String id : activityInstIds) {
                activityInsts.add(this.getActivityInst(id));
            }
            activityInstsModel.setData(activityInsts);

        } catch (JDSException e) {
            e.printStackTrace();
        }

        return activityInstsModel;
    }

    public List<ActivityInst> fillActivityInst(List<String> activityInstIds) throws JDSException {
        List<String> loadIds = new ArrayList<String>();
        List<ActivityInst> activityInsts = new ArrayList<ActivityInst>();
        for (String activityInstId : activityInstIds) {
            ActivityInst activityInst = this.activityInstCache.get(activityInstId);
            if (activityInst == null) {
                loadIds.add(activityInstId);
            }
        }
        if (loadIds.size() > 0) {
            List<ActivityInst> remoteInsts = processInstService().loadActivityInstList(loadIds.toArray(new String[loadIds.size()])).get();
            for (ActivityInst activityInst : remoteInsts) {
                activityInst = new CtActivityInst(activityInst);
                activityInstCache.put(activityInst.getActivityInstId(), activityInst);
            }
        }
        for (String id : activityInstIds) {
            activityInsts.add(this.getActivityInst(id));
        }
        return activityInsts;

    }

    public List<ActivityInst> getActivityInstListByOutActvityInstHistory(String activityInstHistoryId) throws JDSException {
        List<String> activityInstIds = null;
        try {
            activityInstIds = processHistoryService().getActivityInstListByOutActvityInstHistory(activityInstHistoryId).get();
        } catch (JDSException e) {
            e.printStackTrace();
        }
        return fillActivityInst(activityInstIds);

    }


    public List<ActivityInstHistory> getLastActivityInstHistoryListByActvityInst(String actvityInstId) {
        List<String> historyIds = null;
        try {
            historyIds = processHistoryService().getLastActivityInstHistoryListByActvityInst(actvityInstId).get();
        } catch (JDSException e) {
            e.printStackTrace();
        }

        return fillActivityInstHistory(historyIds);
    }

    public List<ActivityInstHistory> getAllOutActivityInstHistoryByActvityInstHistory(String historyHisroryId, boolean noSplit) {
        List<String> historyIds = null;
        try {
            historyIds = processHistoryService().getAllOutActivityInstHistoryByActvityInstHistory(historyHisroryId, noSplit).get();
        } catch (JDSException e) {
            e.printStackTrace();
        }

        return fillActivityInstHistory(historyIds);
    }


    public ActivityInst newProcess(String processDefId, String processInstName) throws JDSException {
        return newProcess(processDefId, processInstName, null);
    }

    /**
     * ★ U4/R-G(2026-09-07) 空洞修复: newProcess 携带发起人。
     * <p>审计实证 ESB 对 <code>Map&lt;RightCtx,Object&gt; ctx</code> 方法参数不可靠（本地引擎实测
     * SPONSOR 仍落 JDS 会话用户而非 ctx.USERID），故改为<b>显式 String startUserId</b> 参数经 ESB 可靠传递，
     * 引擎侧本地组装 ctx（USERID=startUserId）→ RT_ACTIVITY_PERSON 写 SPONSOR/PERFORMER=发起人，
     * 修复"我的工作"(MYWORK/ALLWORK)空洞。兼容：远端引擎不含带发起人版(旧 jar)时回退旧方法。</p>
     */
    public ActivityInst newProcess(String processDefId, String processInstName, Map<RightCtx, Object> ctx) throws JDSException {
        // 从 ctx 提取显式发起人（未显式注入则回退 null = 引擎兜底会话用户）
        String startUserId = null;
        if (ctx != null && ctx.get(RightCtx.USERID) != null) {
            String userId = String.valueOf(ctx.get(RightCtx.USERID));
            if (!userId.isEmpty() && !"system".equals(userId)) {
                startUserId = userId;
            }
        }
        ActivityInst activityInst;
        // ★ 2026-11-11 诊断（定位 null 来源）：解析到的 IDS 客户端实现类决定了请求是走 HTTP 远端还是本地引擎。
        IDSClientService idsSvc;
        try {
            idsSvc = this.getIdsClientService();
            log.info("[CtBPMCacheManager.newProcess] 入口诊断: idsClientClass="
                    + (idsSvc == null ? "NULL" : idsSvc.getClass().getName())
                    + ", processDefId=" + processDefId + ", startUserId=" + startUserId);
        } catch (Throwable resolveErr) {
            log.error("[CtBPMCacheManager.newProcess] IDS 客户端解析失败: cause="
                    + resolveErr.getClass().getName() + ": " + resolveErr.getMessage(), resolveErr);
            throw new JDSException("IDS 服务解析失败: " + resolveErr.getMessage(), resolveErr);
        }
        boolean tryWithUser = startUserId != null && shouldTryNewProcessWithUser();
        log.info("[CtBPMCacheManager.newProcess] 入口诊断: idsClientClass="
                + (idsSvc == null ? "NULL" : idsSvc.getClass().getName())
                + ", processDefId=" + processDefId + ", startUserId=" + startUserId
                + ", tryWithUser=" + tryWithUser);
        try {
            if (tryWithUser) {
                try {
                    // 带发起人版：String 参数经 ESB 可靠到达，规避 Map ctx 传输丢失
                    activityInst = idsSvc.newProcessWithUser(processDefId, processInstName, startUserId)
                            .get(NEW_PROCESS_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
                    markNewProcessWithUserSupported();
                } catch (InterruptedException | java.util.concurrent.TimeoutException hard) {
                    // 中断/超时不回退（回退只会再等一个超时窗口），交外层分类处理
                    throw hard;
                } catch (Throwable unsupported) {
                    markNewProcessWithUserUnsupported(unsupported);
                    log.warn("[CtBPMCacheManager.newProcess] 带发起人版调用失败(远端引擎可能为旧版), 回退旧方法: cause="
                            + unsupported.getClass().getName() + ": " + unsupported.getMessage(), unsupported);
                    activityInst = idsSvc.newProcess(processDefId, processInstName)
                            .get(NEW_PROCESS_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
                }
            } else {
                if (startUserId != null) {
                    // 能力探测已判定远端不支持 → 直接走旧方法，省去每单一次的失败等待
                    log.debug("[CtBPMCacheManager.newProcess] 跳过带发起人版(能力探测=不支持): processDefId=" + processDefId);
                }
                activityInst = idsSvc.newProcess(processDefId, processInstName)
                        .get(NEW_PROCESS_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new JDSException("远程流程创建被中断：processDefId=" + processDefId, ie);
        } catch (java.util.concurrent.TimeoutException te) {
            log.error("[CtBPMCacheManager.newProcess] 远程流程创建超时(" + NEW_PROCESS_TIMEOUT_MS
                    + "ms)，终止无界等待：processDefId=" + processDefId + ", startUserId=" + startUserId);
            throw new JDSException("远程流程创建超时(" + NEW_PROCESS_TIMEOUT_MS
                    + "ms)：请检查 bpm.server.url 连通性/远端写事务；processDefId=" + processDefId, te);
        } catch (Throwable te) {
            log.error("[CtBPMCacheManager.newProcess] 旧方法同样失败: cause="
                    + te.getClass().getName() + ": " + te.getMessage() + ", startUserId=" + startUserId, te);
            throw new JDSException("远程流程创建失败/超时(" + NEW_PROCESS_TIMEOUT_MS
                    + "ms)：请检查 bpm.server.url 连通性；processDefId=" + processDefId, te);
        }
        // ★ 2026-08-22 诊断: 打印反序列化后的 activityInst 类型与关键字段, 排查 processInstId 丢失
        if (log.isInfoEnabled()) {
            log.info("[CtBPMCacheManager.newProcess] activityInst.class=" + (activityInst != null ? activityInst.getClass().getName() : "NULL")
                    + " processInstId=[" + (activityInst != null ? activityInst.getProcessInstId() : "null") + "]"
                    + " activityInstId=[" + (activityInst != null ? activityInst.getActivityInstId() : "null") + "]");
        }
        ActivityInst inst = new CtActivityInst(activityInst);
        this.activityInstCache.put(activityInst.getActivityInstId(), inst);

        return inst;
    }

    public ReturnType display(String activityInstID) throws JDSException {
        ActivityInst activityInst = this.getActivityInst(activityInstID);
        if (ActivityStatus.PENDING.equals(activityInst.getState())) {
            // 如果当前办理人只有一个人，而且配置了自动签收，则执行自动签收操作。
            List performers = (List) getActivityInstRightAttribute(activityInstID, ActivityInstRightAtt.PERFORMER);
            if (performers != null && performers.size() == 1) {
                ActivityDefPerformSequence performSequence = activityInst.getActivityDef().getRightAttribute().getPerformSequence();
                // 自动签收还未签收时
                if (ActivityDefPerformSequence.AUTOSIGN.equals(performSequence) && canSignReceive(activityInstID)) {
                    signReceive(activityInstID);
                }
            }
        }


        return this.getIdsClientService().display(activityInstID).get();
    }

    public List<RouteDef> getNextRoutes(String startActivityInstID) throws JDSException {
        return getNextRoutes(startActivityInstID, null, null, null, null);
    }

    /**
     * ★ 2.2(2026-09-07) 参数透传: getNextRoutes 全参数链路（condition/routeFilter/ctx 不再丢弃）。
     *
     * <p>语义（getNextRoutes-audit §7.3 对齐）：客户端返回<b>定义级候选</b>（含 CONDITION 型，仅展示/审计）；
     * 条件求值由 scene 本地决策完成。本方法额外：</p>
     * <ul>
     *   <li>{@code routeFilter} — 调用方过滤器（如 RouteDefFilter 定义级过滤）逐候选过滤；</li>
     *   <li>{@code condition} — 保留透传（定义级过滤由 routeFilter 承担；供未来远端引擎语义扩展）；</li>
     *   <li>{@code ctx} — 保留透传（权限/审计，供未来远端引擎调用）。</li>
     * </ul>
     *
     * @param systemCode 系统代码（供 Filter.filterObject 过滤）
     */
    public List<RouteDef> getNextRoutes(String startActivityInstID, BPMCondition condition, Filter routeFilter,
                                        String systemCode, Map<RightCtx, Object> ctx) throws JDSException {
        List<String> routeIds = this.getActivityInst(startActivityInstID).getActivityDef().getOutRouteIds();
        List<RouteDef> routeDefs = new ArrayList<RouteDef>();
        for (String routeDefId : routeIds) {
            RouteDef routeDef = null;
            try {
                routeDef = CtBPMCacheManager.getInstance().getRouteDef(routeDefId);
            } catch (JDSException e) {
                e.printStackTrace();
            }
            if (routeDef != null) {
                // ★ P2(2026-09-06) 双评估消除(getNextRoutes-audit §7.3): 客户端不再对路由条件求值，
                // 远程仅返回"定义级候选"(含 CONDITION 型，仅展示/审计)；条件求值由引擎侧或 scene 本地决策完成。
                // ★ 2.2(2026-09-07): routeFilter 逐候选过滤；condition/ctx 保留透传。
                if (routeFilter != null && !routeFilter.filterObject(routeDef, systemCode)) {
                    continue;
                }
                routeDefs.add(routeDef);
            }
        }
        return routeDefs;
    }

    /**
     * 委托/转办(仅变更办理权限) — C2 对齐(2026-09-06)。
     * <p>经 ESB/HTTP 网关转发到引擎 {@code WorkflowClientService.transferActivity}
     * （引擎侧 IOTRightEngine.changePerformer：删 RT_ACTIVITY_PERSON 全行按 performers 重建）。</p>
     *
     * @param activityInstId 目标活动实例ID(须为 HUMAN 活动)
     * @param performers     委托后的办理人集合
     * @param ctx            权限上下文(USERID 作为真实操作者透传)
     * @return 结果标识
     * @throws JDSException 网关/引擎失败
     */
    public ReturnType transferActivity(String activityInstId, List<String> performers, Map<RightCtx, Object> ctx) throws JDSException {
        TransferActivityRequest request = new TransferActivityRequest();
        request.setActivityInstId(activityInstId);
        request.setPerformers(performers);
        if (ctx != null && ctx.get(RightCtx.USERID) != null) {
            request.setUserId(String.valueOf(ctx.get(RightCtx.USERID)));
        }
        ResultModel<Boolean> result = processInstService().transferActivity(request);
        if (result != null && Boolean.TRUE.equals(result.getData())) {
            return new ReturnType(ReturnType.MAINCODE_SUCCESS);
        }
        return new ReturnType(ReturnType.MAINCODE_FAIL);
    }


    public ReturnType copyTo(String activityInstHistoryId, List<String> readers) throws JDSException {
        return this.getIdsClientService().copyTo(activityInstHistoryId, readers.toArray(new String[readers.size()])).get();
    }

    public List<Listener> getActivityListeners(String activityDefId) {

        try {
            return processDefService().getActivityListeners(activityDefId).get();
        } catch (JDSException e) {
            e.printStackTrace();
        }
        return null;
    }


    public List<AttributeDef> getRouteDefAttributes(String routeDefId) throws JDSException {
        List<AttributeDef> attributeDefs = attributeDefListCache.get(routeDefId);
        if (attributeDefs == null) {
            attributeDefs = new ArrayList<AttributeDef>();
            List<AttributeDef> realAttributeDefs = processDefService().loadRouteDefArrtibutes(routeDefId).get();
            for (AttributeDef attributeDef : realAttributeDefs) {
                if (attributeDef != null) {
                    attributeDef = new CtAttributeDef(attributeDef);
                    attributeDefs.add(attributeDef);
                    this.attributeDefCache.put(attributeDef.getId(), attributeDef);
                }
            }
            attributeDefListCache.put(routeDefId, attributeDefs);
        }
        return attributeDefs;
    }


    public void setActivityInstPersonAttribute(String activityInstId, String name, String value) {
    }

    public void setProcessInstPersonAttribute(String processInstId, String personId, String name, String value) {

    }

    public List<AttributeDef> getActivityDefAttributes(String activitydefId) {
        List<AttributeDef> attributeDefs = attributeDefListCache.get(activitydefId);
        try {
            if (attributeDefs == null) {
                attributeDefs = new ArrayList<AttributeDef>();
                List<AttributeDef> dbattributeDefs = processDefService().loadActivityDefArrtibutes(activitydefId).get();
                for (AttributeDef attributeDef : dbattributeDefs) {
                    if (attributeDef != null) {
                        attributeDef = new CtAttributeDef(attributeDef);
                        attributeDefs.add(attributeDef);
                        this.attributeDefCache.put(attributeDef.getId(), attributeDef);
                    }
                }
                attributeDefListCache.put(activitydefId, attributeDefs);

            }


        } catch (JDSException e) {
            e.printStackTrace();
        }
        return attributeDefs;
    }

    public ActivityInst copyActivityInstByHistory(String activityHistoryInstId) throws JDSException {

        ActivityInst inst = getIdsClientService().copyActivityInstByHistory(activityHistoryInstId, false).get();
        return inst;
    }

    public ActivityInst copyActivityInstByHistory(String activityHistoryInstId, Boolean isNew) throws JDSException {

        ActivityInst inst = getIdsClientService().copyActivityInstByHistory(activityHistoryInstId, isNew).get();
        return inst;
    }


    public ActivityInst newActivityInstByActivityDefId(String processInstId, String activityDefId) throws JDSException {
        ActivityInst inst = getIdsClientService().newActivityInstByActivityDefId(processInstId, activityDefId).get();
        return inst;
    }

    public Boolean canTakeBack(String activityInstID) throws JDSException {
        ActivityInst inst = this.getActivityInst(activityInstID);
        if (!ActivityStatus.PENDING.equals(inst.getState())) {
            return false;
        }

        String actionKey = activityInstID + "[canTakeBack]";
        Boolean canTakeBack = (Boolean) JDSActionContext.getActionContext().getContext().get(actionKey);
        if (canTakeBack == null) {
            canTakeBack = getIdsClientService().canTakeBack(activityInstID).get();
            JDSActionContext.getActionContext().getContext().put(actionKey, canTakeBack);
        }
        return canTakeBack;

    }

    public Boolean canEndRead(String activityInstID) throws JDSException {
        String actionKey = activityInstID + "[canEndRead]";

        ActivityInst inst = this.getActivityInst(activityInstID);
        if (!ActivityStatus.RUNNING.equals(inst.getState())) {
            return false;
        }

        Boolean canEndRead = (Boolean) JDSActionContext.getActionContext().getContext().get(actionKey);
        if (canEndRead == null) {
            canEndRead = getIdsClientService().canEndRead(activityInstID).get();
            JDSActionContext.getActionContext().getContext().put(actionKey, canEndRead);
        }
        return canEndRead;
    }

    public ReturnType endTask(String activityInstId) {
        try {
            return getIdsClientService().endTask(activityInstId).get();
        } catch (JDSException e) {
            return new ReturnType(ReturnType.MAINCODE_FAIL);
        }
    }

    public ReturnType abortedTask(String activityInstId) {
        try {
            return getIdsClientService().abortedTask(activityInstId).get();
        } catch (JDSException e) {
            return new ReturnType(ReturnType.MAINCODE_FAIL);
        }
    }

    public ReturnType deleteHistory(String activityInstHistoryID) {
        try {
            return processHistoryService().deleteHistory(activityInstHistoryID).get();
        } catch (JDSException e) {
            return new ReturnType(ReturnType.MAINCODE_FAIL);
        }
    }

    public ReturnType restoreHistory(String activityInstHistoryID) {
        try {
            return processHistoryService().restoreHistory(activityInstHistoryID).get();
        } catch (JDSException e) {
            return new ReturnType(ReturnType.MAINCODE_FAIL);
        }
    }

    public ReturnType clearHistory(String activityInstHistoryID) {
        try {
            return processHistoryService().clearHistory(activityInstHistoryID).get();
        } catch (JDSException e) {
            return new ReturnType(ReturnType.MAINCODE_FAIL);
        }
    }

    public Boolean canRouteBack(String activityInstID) throws BPMException {
        ActivityInst inst = this.getActivityInst(activityInstID);

        if (!ActivityStatus.RUNNING.equals(inst.getState())) {
            return false;
        }

        String actionKey = activityInstID + "[canRouteBack]";
        Boolean canRouteBack = (Boolean) JDSActionContext.getActionContext().getContext().get(actionKey);
        if (canRouteBack == null) {
            try {
                canRouteBack = getIdsClientService().canRouteBack(activityInstID).get();
            } catch (JDSException e) {
                canRouteBack = false;
            }
            JDSActionContext.getActionContext().getContext().put(actionKey, canRouteBack);
        }
        return canRouteBack;
    }

    public Boolean canPerform(String activityInstID) throws BPMException {


        ActivityInst inst = this.getActivityInst(activityInstID);

        if (!ActivityStatus.RUNNING.equals(inst.getState()) && !inst.getRunStatus().equals(ActivityInstRunStatus.PROCESSNOTSTARTED)) {
            return false;
        }

        String actionKey = activityInstID + "[canPerform]";
        Boolean canPerform = (Boolean) JDSActionContext.getActionContext().getContext().get(actionKey);
        if (canPerform == null) {
            try {
                canPerform = getIdsClientService().canPerform(activityInstID).get();
            } catch (JDSException e) {
                canPerform = false;
            }
            JDSActionContext.getActionContext().getContext().put(actionKey, canPerform);
        }
        return canPerform;

    }

    public Boolean canSignReceive(String activityInstID) throws BPMException {
        String actionKey = activityInstID + "[canSignReceive]";
        ActivityInst inst = this.getActivityInst(activityInstID);
        if (!ActivityStatus.PENDING.equals(inst.getState())) {
            return false;
        }

        Boolean canSignReceive = (Boolean) JDSActionContext.getActionContext().getContext().get(actionKey);
        if (canSignReceive == null) {
            try {
                canSignReceive = getIdsClientService().canSignReceive(activityInstID).get();
            } catch (JDSException e) {
                throw new BPMException(e);
            }
            JDSActionContext.getActionContext().getContext().put(actionKey, canSignReceive);
        }
        return canSignReceive;
    }

    public ActivityDef getFirstActivityDefInProcess(String processDefVersionId) throws JDSException {
        String activityDefId = processDefService().getFirstActivityDefInProcess(processDefVersionId).get();
        return this.getActivityDef(activityDefId);
    }

    public void addPersonTagToHistory(String activityInstHistoryID, ActivityInstHistoryAtt tagName, Map<RightCtx, Object> ctx) throws JDSException {
        processHistoryService().addPersonTagToHistory(activityInstHistoryID, tagName).get();
    }

    public void deletePersonTagToHistory(String activityInstHistoryID, ActivityInstHistoryAtt tagName, Map<RightCtx, Object> ctx) throws JDSException {
        processHistoryService().addPersonTagToHistory(activityInstHistoryID, tagName).get();
    }

//    public List<AttributeDef> getActivityDefAttributes(String activityDefId) throws JDSException {
//        List<AttributeDef> attributeDefs = new ArrayList<AttributeDef>();
//        List<String> attributeDefIds = attributeDefIdsCache.get(activityDefId);
//
//        if (attributeDefIds == null) {
//            attributeDefIds = processDefService().loadActivityDefArrtibuteIds(activityDefId).get();
//        }
//
//        List<String> loadattributeDefIds = new ArrayList<String>();
//        for (String attributeDefId : attributeDefIds) {
//            AttributeDef attributeDef = attributeDefCache.get(attributeDefId);
//            if (attributeDef != null) {
//                attributeDefs.add(attributeDef);
//            } else {
//                loadattributeDefIds.add(attributeDefId);
//            }
//        }
//        if (loadattributeDefIds.size() > 0) {
//            List<AttributeDef> remoteAttributeDefs = processDefService().loadActivityDefArrtibutes(loadattributeDefIds.toArray(new String[loadattributeDefIds.size()])).get();
//            for (AttributeDef attributeDef : remoteAttributeDefs) {
//                attributeDef = new CtAttributeDef(attributeDef);
//                attributeDefCache.put(attributeDef.getId(), attributeDef);
//                attributeDefs.add(attributeDef);
//            }
//
//        }
//        return attributeDefs;
//    }

    public List<AttributeDef> getAttributeDefs(String[] ids) {
        List<AttributeDef> attributeDefs = new ArrayList<AttributeDef>();
        for (String attributeDefId : ids) {
            AttributeDef attributeDef = attributeDefCache.get(attributeDefId);
            if (attributeDef != null) {
                attributeDefs.add(attributeDef);
            }
        }
        return attributeDefs;
    }


    public AttributeDef getAttributeDefById(String attributeDefId) {

        AttributeDef attributeDef = attributeDefCache.get(attributeDefId);

        return attributeDef;
    }


    public List<AttributeInst> getAttributeInsts(String[] ids) {
        List<AttributeInst> attributeInsts = new ArrayList<AttributeInst>();
        for (String attributeInstId : ids) {
            AttributeInst attributeInst = attributeInstCache.get(attributeInstId);
            if (attributeInst != null) {
                attributeInsts.add(attributeInst);
            }
        }
        return attributeInsts;
    }


    public Attribute getAttributeInst(String attributeInstId) {
        return attributeInstCache.get(attributeInstId);
    }

    // ==================== ARCH-002 扩展方法 ====================
    // 架构规则: Studio客户端 → CtWorkflowClientServiceImpl → CtBPMCacheManager → ESB SDK → AIServer
    // 禁止直接 RestTemplate/HttpURLConnection 调用 AIServer REST API

    /**
     * ARCH-002: 保存流程定义
     * 通过ESB远程调用AIServer的ProcessDefManagerService保存流程定义
     */
    public ProcessDef saveProcessDef(Map<String, Object> processData) throws JDSException {
        // 清除可能受影响的缓存
        ProcessDef processDef = null;
        String processDefId = (String) processData.get("processDefId");
        if (processDefId != null) {
            ProcessDef existing = processDefCache.get(processDefId);
            if (existing != null) {
                try {
                    ProcessDefVersion activeVersion = existing.getActiveProcessDefVersion();
                    if (activeVersion != null) {
                        clearProcessDefCache(activeVersion.getProcessDefVersionId());
                    }
                } catch (Exception ignored) {
                }
            }
        }
        // ESB远程调用AIServer ProcessDefManagerService
        // ★ 修复1（2026-10-11，fail-loud）：与 deleteProcessDef 对齐 —— 消除“静默返回 null”。
        //   原实现：service==null 不抛不记直接 return null；result.get()==null 同样静默 return null。
        //   后果：registerProcessDef 只见 success=false，无法区分“ESB bean 不可用”与“服务端保存失败/取回为空”。
        BPDWebService service = EsbUtil.parExpression(BPDWebService.class);
        if (service == null) {
            throw new JDSException("ARCH-002: BPDWebService 未解析（ESB bean 不可用）: processDefId=" + processDefId
                    + "（检查 bpm.server.url / 集群路由下发）");
        }
        try {
            ResultModel<ProcessDef> result = service.saveProcessDef(processData);
            if (result == null) {
                throw new JDSException("ARCH-002: BPDWebService.saveProcessDef 返回 null ResultModel: processDefId="
                        + processDefId);
            }
            processDef = result.get();
            if (processDef == null) {
                throw new JDSException("ARCH-002: 流程定义保存未返回结果(保存可能失败/取回为空): processDefId="
                        + processDefId + ", requestStatus=" + result.getRequestStatus()
                        + ", message=" + result.getMessage());
            }
        } catch (JDSException e) {
            throw e;
        } catch (Exception e) {
            e.printStackTrace();
            throw new JDSException("ARCH-002 saveProcessDef failed: " + e.getMessage(), e);
        }
        return processDef;

    }

    /**
     * ARCH-002: 删除流程定义
     *
     * <p>★ 2026-11-21（D-01 修复）：原实现反射调用 {@code BPDWebService.deleteProcessDef(String)}，
     * 该方法在接口上**并不存在** ⇒ 每次必抛 {@code NoSuchMethodException}，
     * 前端 {@code DELETE /api/processdef/{id}} 恒 500。且服务端唯一删除入口
     * {@code deleteProcessDefListToDB(versionIdsString, personId)} 需要的是**版本 ID 列表**
     * 而非 {@code processDefId}。现口径：</p>
     * <ol>
     *   <li>先从引擎读取该流程的全部版本 ID（不存在则显式报“不存在”）；</li>
     *   <li>清本地缓存；</li>
     *   <li>按版本 ID 调 {@code deleteProcessDefListToDB} 做真实级联删除。</li>
     * </ol>
     */
    public ReturnType deleteProcessDef(String processDefId, String personId) throws JDSException {
        if (processDefId == null || processDefId.trim().isEmpty()) {
            throw new JDSException("删除流程定义失败: processDefId 为空");
        }
        String defId = processDefId.trim();

        // 1. 解析版本 ID —— 服务端删除接口按版本 ID 生效
        //    ★ 直接 getProcessDef().getAllProcessDefVersionIds() 在部分 IDS 返回里为空
        //    （只带 active 版本对象、不带 versionIds 列表），故优先用服务端条件查询。
        List<String> versionIds = new ArrayList<String>();
        try {
            BPMCondition cond = new BPMCondition(
                    BPMConditionKey.PROCESSDEF_VERSION_PROCESSDEF_ID, Operator.EQUALS, defId);
            ListResultModel<List<String>> idModule = processDefService().getProcessDefVersionIdList(cond);
            if (idModule != null && idModule.get() != null) {
                versionIds.addAll(idModule.get());
            }
        } catch (Exception e) {
            log.info("按条件查询版本失败，回退 getProcessDef: defId=" + defId + ", err=" + e.getMessage());
        }
        if (versionIds.isEmpty()) {
            try {
                ProcessDef def = getProcessDef(defId);
                if (def != null && def.getAllProcessDefVersionIds() != null) {
                    versionIds.addAll(def.getAllProcessDefVersionIds());
                }
                if (versionIds.isEmpty() && def != null && def.getActiveProcessDefVersion() != null) {
                    versionIds.add(def.getActiveProcessDefVersion().getProcessDefVersionId());
                }
            } catch (Exception e) {
                throw new JDSException("删除流程定义失败: 读取版本列表异常 defId=" + defId
                        + ", err=" + e.getMessage(), e);
            }
        }
        if (versionIds.isEmpty()) {
            // 清除本地缓存后显式报“不存在”，由 Controller 映射为 404（不再伪装成 500）
            processDefCache.remove(defId);
            throw new JDSException("流程定义不存在或没有版本行: " + defId);
        }

        // 2. 先清除本地缓存
        ProcessDef existing = processDefCache.get(defId);
        if (existing != null) {
            try {
                ProcessDefVersion activeVersion = existing.getActiveProcessDefVersion();
                if (activeVersion != null) {
                    clearProcessDefCache(activeVersion.getProcessDefVersionId());
                }
            } catch (Exception ignored) {
            }
        }
        processDefCache.remove(defId);

        // 3. ESB 远程调用 BPDWebService 做真实删除
        BPDWebService service = EsbUtil.parExpression(BPDWebService.class);
        if (service == null) {
            throw new JDSException("ARCH-002: BPDWebService 未解析（ESB bean 不可用）: processDefId=" + defId);
        }
        try {
            String versionIdsCsv = String.join(",", versionIds);
            ResultModel<Boolean> resultModel = service.deleteProcessDefListToDB(versionIdsCsv, personId);
            if (resultModel == null) {
                throw new JDSException("BPDWebService.deleteProcessDefListToDB 返回 null: defId=" + defId);
            }
            Boolean ok = resultModel.get();
            if (ok == null || !ok) {
                throw new JDSException("deleteProcessDefListToDB 失败: defId=" + defId
                        + ", versions=" + versionIdsCsv + ", msg=" + resultModel.getMessage());
            }
            for (String vid : versionIds) {
                processDefVersionCache.remove(vid);
            }
            log.info("[CtBPMCache] 流程定义已删除: defId=" + defId + ", versions=" + versionIdsCsv);
            return new ReturnType(ReturnType.MAINCODE_SUCCESS);
        } catch (JDSException e) {
            throw e;
        } catch (Exception e) {
            throw new JDSException("ARCH-002 deleteProcessDef failed: " + e.getMessage(), e);
        }
    }

    /**
     * ARCH-002: 导出流程定义YAML
     */
    public String exportProcessDefYaml(String processDefId) throws JDSException {
        Object service = EsbUtil.parExpression("$ProcessDefManagerService");
        if (service != null) {
            try {
                java.lang.reflect.Method method = service.getClass().getMethod("getFullProcessDef", String.class);
                Object result = method.invoke(service, processDefId);
                if (result != null) {
                    return result.toString();
                }
            } catch (Exception e) {
                throw new JDSException("ARCH-002 exportProcessDefYaml failed: " + e.getMessage());
            }
        }
        throw new JDSException("ARCH-002: ProcessDefManagerService not available via ESB");
    }

    /**
     * ARCH-002: 导入流程定义YAML
     * YAML解析由CtWorkflowClientServiceImpl处理，此方法接收已解析的Map
     */
    public ProcessDef importProcessDefYaml(String yaml) throws JDSException {
        // YAML解析在CtWorkflowClientServiceImpl层完成，此处接收Map数据
        // 实际调用链: CtWorkflowClientServiceImpl.importProcessDefYaml() -> 解析YAML -> saveProcessDef(Map)
        throw new JDSException("ARCH-002: importProcessDefYaml should be called via CtWorkflowClientServiceImpl with YAML parsing");
    }

    /**
     * ARCH-002: 获取Agent能力列表
     * 通过ESB远程调用AIServer的AgentNetworkService
     */
    public List<String> getCapabilities() throws JDSException {
        Object service = EsbUtil.parExpression("$AgentNetworkService");
        if (service != null) {
            try {
                java.lang.reflect.Method method = service.getClass().getMethod("listAllCapabilities", String.class);
                Object result = method.invoke(service, (String) null);
                if (result instanceof List) {
                    List<?> caps = (List<?>) result;
                    List<String> capabilityIds = new ArrayList<String>();
                    for (Object cap : caps) {
                        if (cap instanceof Map) {
                            Object id = ((Map<?, ?>) cap).get("capabilityId");
                            if (id != null) {
                                capabilityIds.add(String.valueOf(id));
                            }
                        }
                    }
                    return capabilityIds;
                }
            } catch (Exception e) {
                throw new JDSException("ARCH-002 getCapabilities failed: " + e.getMessage());
            }
        }
        // 降级: 返回空列表而非抛异常
        return new ArrayList<String>();
    }
}

