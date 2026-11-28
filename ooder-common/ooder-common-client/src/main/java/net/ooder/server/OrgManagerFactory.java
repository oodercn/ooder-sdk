/**
 * $RCSfile: OrgManagerFactory.java,v $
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

import net.ooder.annotation.Permissions;
import net.ooder.app.AppManager;
import net.ooder.common.CommonConfig;
import net.ooder.common.ConfigCode;
import net.ooder.common.JDSException;
import net.ooder.common.logging.Log;
import net.ooder.common.logging.LogFactory;
import net.ooder.common.util.ClassUtility;
import net.ooder.config.JDSConfig;
import net.ooder.config.UserBean;
import net.ooder.context.JDSActionContext;
import net.ooder.jds.core.esb.EsbUtil;
import net.ooder.org.OrgManager;
import net.ooder.org.Person;
import net.ooder.org.conf.OrgConstants;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ScheduledExecutorService;


public abstract class OrgManagerFactory {
    protected static Log log = LogFactory.getLog(OrgConstants.CONFIG_KEY.getType(), OrgManagerFactory.class);
    private static OrgManagerFactory factory = null;

    private static Map<ConfigCode, AppManager> appManagerMap = new HashMap<ConfigCode, AppManager>();

    public Map<String, SubSystem> systemMap = new HashMap<String, SubSystem>();// CacheManagerFactory.getCache(OrgConstants.CONFIG_KEY,

    public static ConcurrentMap<ConfigCode, OrgManager> orgManagerMap = new ConcurrentHashMap<ConfigCode, OrgManager>();

    private static Map<String, ScheduledExecutorService> threadPoolMap = new HashMap<String, ScheduledExecutorService>();

    public static final String THREAD_LOCK = "Thread Lock";


    private static ConfigCode DEFAULTSYSCODE = ConfigCode.org;


    public OrgManagerFactory() {
        if (systemMap.isEmpty()) {
            getSystems();
        }

    }

    /**
     * 取得组织机构工厂类的实例
     *
     * @return
     */
    public synchronized static OrgManagerFactory getInstance() {

        if (factory == null) {
            synchronized (THREAD_LOCK) {
                if (!UserBean.getInstance().getConfigName().equals(OrgConstants.CONFIG_KEY) && !UserBean.getInstance().getConfigName().equals(OrgConstants.CLUSTERCONFIG_KEY)) {
                    factory = new LocalOrgManagerFactory();
                } else {
                    try {
                        Class c = ClassUtility.loadClass(CommonConfig.getValue(OrgConstants.ORGMANAGERFACTORYCLASSNAME_KEY));
                        factory = (OrgManagerFactory) c.newInstance();
                    } catch (Exception ex) {
                        //  ex.printStackTrace();
                    }
                    if (factory == null) {
                        try {
                            Class c = ClassUtility.loadClass("net.ooder.common.org.impl.database.DbOrgManagerFactory");
                            factory = (OrgManagerFactory) c.newInstance();
                        } catch (Exception ex) {
                            ex.printStackTrace();

                        }
                    }


                }
            }
        }


        return factory;
    }

    public synchronized void reLoadSystem() {
        this.systemMap.clear();
        List<SubSystem> systems = getSystems();

    }

    public final static OrgManager getOrgManager() {
        ConfigCode subSystemId = null;
        try {
            subSystemId = JDSServer.getInstance().getCurrServerBean().getConfigCode();
        } catch (JDSException e) {
            throw new RuntimeException(e);
        }
        if (subSystemId == null) {
            subSystemId = DEFAULTSYSCODE;
        }
        return getOrgManager(subSystemId);
    }


    public final AppManager getAppManager(ConfigCode configCode) {


        AppManager appManager = appManagerMap.get(configCode);
        if (appManager == null) {
            appManager = EsbUtil.parExpression(AppManager.class);
            appManager.init(configCode);
            appManagerMap.put(configCode, appManager);
        }
        return appManager;
    }


    /**
     * 取得组织机构管理器
     *
     * @return
     */
    public final static OrgManager getClientOrgManager(ConfigCode configCode) {
        // ★ G47(2026-10-10) 死锁修复：**不再持有 ConfigCode 监视器去构造/初始化**。
        //
        // 【为什么】`CtOrgManager.<init>` → `CtCacheManager.initCache` → `CacheManagerFactory.getInstance()`
        //   会去取全局 "Thread Lock"（`CacheManagerFactory:63` 与 `CtBPMCacheManager:49` 都是
        //   `public static final String THREAD_LOCK = "Thread Lock"` —— **编译期常量 → intern 同一对象**，
        //   即全仓几十个工厂意外共用的**一把全局大锁**）；而另一线程可能正持有该全局锁、并在
        //   `CtBPMCacheManager.<init>` 里经 `EsbUtil.parExpression` 回调 `OrgManagerFactory.getOrgManager`
        //   （需要本 ConfigCode 监视器）⇒ **ABBA 循环等待**。
        //
        // 【实证】Studio 指向线上 VFS 时启动期永久死锁（jstack：exec-2 持全局锁等 ConfigCode；
        //   vfs-flow-deferred-load 持 ConfigCode 等全局锁；main 等全局锁 ⇒ 启动永不完成）。见审计 G47。
        //
        // 【口径】锁只用于保护"发布/读取共享状态"，**构造与 init 一律在监视器之外执行**
        //   （本方法原本无共享状态，故直接去掉监视器；`getOrgManager` 的发布改用 ConcurrentHashMap.putIfAbsent）。
        OrgManager orgManager = null;
        try {

            String className = JDSConfig.getValue(OrgConstants.ORGMANAGERIMPLCLASSNAMEWITHNOCONFIGKEY_KEY);
            if (className == null) {
                className = OrgConstants.DEFAULTCTORGCLASS;
            }

            Class c = ClassUtility.loadClass(className);
            orgManager = (OrgManager) c.newInstance();
        } catch (Exception ex1) {
            log.error("", ex1);
        }
        orgManager.init(configCode);

        return orgManager;
    }

    /**
     * 取得组织机构管理器
     *
     * @return
     */
    public final static OrgManager getOrgManager(ConfigCode subSystemId) {
        // ★ G47(2026-10-10) 死锁修复：**构造/初始化移出 ConfigCode 监视器**（原因见 getClientOrgManager 注释）。
        //   发布语义由 `orgManagerMap`（本就是 ConcurrentHashMap）的 putIfAbsent 承担：
        //   = "至多发布一个实例"；极端并发下可能多构造一个再丢弃（无副作用，远优于死锁）。
        ConfigCode cfg = subSystemId;
        if (cfg == null) {
            cfg = JDSActionContext.getActionContext().getConfigCode();
        }

        if (cfg == null || cfg.equals("") || cfg.equals("\"\"")) {
            cfg = DEFAULTSYSCODE;
        }

        OrgManager cachedOrgManager = orgManagerMap.get(cfg);
        if (cachedOrgManager != null) {
            return cachedOrgManager;
        }

        OrgManager built = buildOrgManager(cfg);
        if (built == null) {
            return null;
        }
        OrgManager prev = orgManagerMap.putIfAbsent(cfg, built);
        return prev != null ? prev : built;
    }

    /**
     * ★ G47(2026-10-10)：`getOrgManager(ConfigCode)` 的**构造主体**。
     *
     * <p>必须**在任何监视器之外**调用 —— 内部会经 `CtOrgManager.<init>`/`init()` 间接获取全局
     * "Thread Lock"，若此时仍持有 `ConfigCode` 监视器，就会与其它线程形成 ABBA 死锁（见审计 G47）。</p>
     */
    private static OrgManager buildOrgManager(ConfigCode subSystemId) {
        {
            ConfigCode[] configCodes = new ConfigCode[]{ConfigCode.org, ConfigCode.cluster};
            OrgManager orgManager = null;

            if (orgManager == null) {
                if (Arrays.asList(configCodes).contains(subSystemId)) {
                    // ★ E3-1(2026-09-07): org/cluster 允许经 org.OrgManager.implClassName 覆盖为远程实现
                    //   （bpm-server 配 CtOrgManager → person 解析经 $OrgWebManager 远程委托 org-server，禁止直连 RO_* 表）；
                    //   未配置/加载失败回退 DbOrgManagerImpl（aiserver/org-server 本地行为不变）。
                    String implName = CommonConfig.getValue(DEFAULTSYSCODE.getType() + "." + OrgConstants.ORGMANAGERIMPLCLASSNAMEWITHNOCONFIGKEY_KEY);
                    if (implName != null && !implName.trim().isEmpty()) {
                        try {
                            Class c = ClassUtility.loadClass(implName);
                            orgManager = (OrgManager) c.newInstance();
                            log.info("org/cluster OrgManager 使用配置实现: " + implName);
                        } catch (Exception ex1) {
                            log.error("加载 org/cluster OrgManager 实现失败, 回退 DbOrgManagerImpl: " + implName, ex1);
                        }
                    }
                    if (orgManager == null) {
                        Class c = null;
                        try {
                            c = ClassUtility.loadClass("net.ooder.common.org.impl.database.DbOrgManagerImpl");
                            orgManager = (OrgManager) c.newInstance();
                        } catch (Exception ex1) {
                            log.error("", ex1);
                        }
                    }

                } else {
                    try {
                        String className = CommonConfig.getValue(DEFAULTSYSCODE.getType() + "." + OrgConstants.ORGMANAGERIMPLCLASSNAMEWITHNOCONFIGKEY_KEY);
                        if (className != null) {
                            Class c = ClassUtility.loadClass(className);
                            orgManager = (OrgManager) c.newInstance();
                        }

                    } catch (Exception ex) {
                        log.warn("Can't find OrgManager config in common_config!");
                        log.info("Try client config ...");

                    }
                }

                if (orgManager == null) {
                    try {
                        String className = JDSConfig.getValue(OrgConstants.ORGMANAGERIMPLCLASSNAMEWITHNOCONFIGKEY_KEY);
                        if (className == null) {
                            className = OrgConstants.DEFAULTCTORGCLASS;
                        }

                        Class c = ClassUtility.loadClass(className);
                        orgManager = (OrgManager) c.newInstance();
                    } catch (Exception ex1) {
                        log.error("", ex1);
                    }
                }


                if (orgManager != null) {
                    try {
                        // ★ G47：**发布交给调用方**（getOrgManager 用 ConcurrentHashMap.putIfAbsent），
                        //   这里不再直接 put；且 init 失败即不发布（保持原"失败不缓存"语义）。
                        orgManager.init(subSystemId);
                    } catch (Exception ex1) {
                        ex1.printStackTrace();
                        return null;
                    }
                }
            }


            return orgManager;
        }


    }

    /**
     * 取得组织机构管理器
     *
     * @return
     */
    public OrgManager getOrgManagerByName(String name) {
        // 超时重新装载
        SubSystem system = systemMap.get(name);
        if (system == null) {
            return null;
        }

        return getOrgManager(system.getConfigname());
    }

    /**
     * 取得组织机构管理器
     *
     * @return
     */
    public OrgManager getOrgManagerByCode(String name) {
        if (systemMap.isEmpty() || systemMap.get(name) == null) {
            this.reLoadSystem();
        }
        SubSystem system = systemMap.get(name);
        return getOrgManager(system.getConfigname());
    }

    public abstract SubSystem getSystemById(String key);

    public Map<String, SubSystem> getSystemMap() {
        return systemMap;
    }


    public abstract List<SubSystem> getSystems();

    /**
     * 取得该人员的一些特殊权限
     *
     * @param person 人员对象
     * @return 权限
     */
    public Permissions getPermissions(Person person) {
        return new Permissions();
    }
}
