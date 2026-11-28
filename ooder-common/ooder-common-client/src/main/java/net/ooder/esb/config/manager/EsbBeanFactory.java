/**
 * $RCSfile: EsbBeanFactory.java,v $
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
package net.ooder.esb.config.manager;


import net.ooder.annotation.Enums;
import net.ooder.annotation.EsbBeanAnnotation;
import net.ooder.annotation.EsbConstructor;
import net.ooder.annotation.ServiceStatus;
import net.ooder.cluster.ServerNode;
import net.ooder.common.*;
import net.ooder.common.expression.ExpressionParser;
import net.ooder.common.expression.function.AbstractFunction;
import net.ooder.common.util.ClassUtility;
import net.ooder.common.util.JarLoader;
import net.ooder.common.util.StringUtility;
import net.ooder.common.util.java.DynamicClassLoader;
import net.ooder.config.JDSConfig;
import net.ooder.esb.config.annotation.AbstractAnnotationtExpressionTempManager;
import net.ooder.esb.config.xml.ServiceConfig;
import net.ooder.server.JDSServer;
import net.ooder.server.SubSystem;
import net.ooder.web.util.AnnotationUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Parameter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class EsbBeanFactory {
    private static final Logger logger = LoggerFactory.getLogger(EsbBeanFactory.class);
    public Map<String, ServiceBean> nameMap = new LinkedHashMap<String, ServiceBean>();
    public Map<String, ServiceBean> idMap = new LinkedHashMap<String, ServiceBean>();

    public Map<String, ServiceConfigManager> managerMap = new LinkedHashMap<String, ServiceConfigManager>();
    public Map<String, List<? extends ServiceBean>> configListMap = new LinkedHashMap<String, List<? extends ServiceBean>>();
    private Map<String, List<? extends ServiceBean>> esbBeanKeyMap = new LinkedHashMap<String, List<? extends ServiceBean>>();
    public List<ServiceBean> expressionTempBeanList = new ArrayList<ServiceBean>();
    public Map<Class, List<ServiceBean>> classBeansMap = new LinkedHashMap<Class, List<ServiceBean>>();
    public List<EsbBean> esbBeanList = new ArrayList<EsbBean>();
    public EsbBeanConfig esbBeanConfig;
    private static Map<String, Class<?>> allClass = new ConcurrentHashMap<>();
    private static EsbBeanFactory esbBeanFantory;
    private static Map<String, JarLoader> classLoaderManager = new HashMap<String, JarLoader>();
    public static final String THREAD_LOCK = "Thread Lock";
    private Map<Class, ServiceBean> classMap = new HashMap<Class, ServiceBean>();
    private static Map<String, JarLoader> jarLoadManager = new HashMap<String, JarLoader>();
    private static Map<String, JarLoader> sourceManager = new HashMap<String, JarLoader>();


    /****
     * Important Entrance
     *
     * @return EsbBean 工厂,单例模式,只初始化一次
     */
    public static EsbBeanFactory getInstance() {
        if (esbBeanFantory == null) {
            synchronized (THREAD_LOCK) {
                if (esbBeanFantory == null) {
                    esbBeanFantory = new EsbBeanFactory();
                }
            }
        }
        return esbBeanFantory;
    }

    EsbBeanFactory() {
        esbBeanConfig = EsbBeanManager.getEsbBeanList();
        this.init();
    }


    public synchronized Set<Class<?>> dyReLoad(String esbkey) {
        if (esbkey == null) {
            esbkey = "local";
        }
        Set<Class<?>> classes = new LinkedHashSet<>();
        Map<String, EsbBean> esbBeanMap = esbBeanConfig.getEsbBeanMap();
        EsbBean esbBean = esbBeanMap.get(esbkey);
        if (esbBean != null) {
            classes = initEsbBean(esbkey, esbBean);
        }

        Set<String> keySet = ClassUtility.getDynClassMap().keySet();

        for (String key : keySet) {
            classes.add(ClassUtility.getDynClassMap().get(key));
        }
        return classes;
    }

    public void initSourceJar() {
        File file = JDSConfig.Config.libPath();
        for (File jarfile : file.listFiles()) {
            if (jarfile.getName().endsWith("jar")) {
                JarLoader jarLoader = sourceManager.get(jarfile.getAbsolutePath());
                if (jarLoader == null) {
                    try {
                        jarLoader = new JarLoader(jarfile);
                        sourceManager.put(jarfile.getAbsolutePath(), jarLoader);
                    } catch (IOException e) {
                        e.printStackTrace();
                    }
                }
            }
        }
    }

    public byte[] getJavaSource(String className) {
        byte[] javaSource = null;
        JarLoader jarLoader = classLoaderManager.get(className);
        if (jarLoader == null) {
            initSourceJar();
            jarLoader = classLoaderManager.get(className);
        }

        try {
            if (jarLoader == null) {
                Set<Map.Entry<String, JarLoader>> jarSet = sourceManager.entrySet();
                for (Map.Entry<String, JarLoader> entry : jarSet) {
                    JarLoader loader = entry.getValue();
                    javaSource = loader.loadJava(className);
                    if (javaSource != null) {
                        classLoaderManager.put(className, loader);
                    }
                }
            } else {
                javaSource = jarLoader.loadJava(className);
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
        return javaSource;
    }

    public static Map<String, JarLoader> getJarLoadManager() {
        return jarLoadManager;
    }

    public static Map<String, JarLoader> getClassLoadManager() {
        return classLoaderManager;
    }

    public synchronized void reLoad() {
        nameMap.clear();
        idMap.clear();
        classBeansMap.clear();
        configListMap.clear();
        esbBeanKeyMap.clear();
        expressionTempBeanList.clear();
        classMap.clear();
        allClass.clear();
        CommonConfig.reLoad();
        ServiceConfig.clear();
        esbBeanConfig = EsbBeanManager.getEsbBeanList();
        this.init();
    }

    private EsbBean getEsbBeanByUrl(String url) {
        for (EsbBean bean : esbBeanList) {
            if (bean != null && bean.getServerUrl() != null && url.startsWith(bean.getServerUrl())) {
                return bean;
            }
        }
        return null;
    }


    public EsbBean getTopEsbBeanById(String id) {
        for (EsbBean bean : esbBeanList) {
            if (bean.getId() != null && bean.getId().equals(id)) {
                return bean;
            }
        }
        return null;
    }


    public void registerService(String systemCode, ServiceBean bean) {
        ServerNode serverNode = JDSServer.getClusterClient().getServerNodeById(systemCode);
        if (serverNode != null) {
            SubSystem system = JDSServer.getClusterClient().getSystem(serverNode.getId());
            if (system != null) {
                EsbBean esbBean = this.getEsbBeanByUrl(serverNode.getUrl());
                if (esbBean == null) {
                    esbBean = new EsbBean(system);
                }
                this.addBean(esbBean, bean);
            }
        }
    }


    /**
     * ★ 2026-11-11（BPM 拆分后的 ESB 隔离）：允许节点通过启动参数显式排除"不该在本进程注册"的服务实现类。
     *
     * <p>背景：{@code ooder-bpm-core} 既含客户端也含 BPM 服务端实现（{@code net.ooder.bpm.web.*}）。
     * aiserver 的 ESB 扫描（{@code lib:.*[.]jar}）会把 {@code IDSClientServiceImpl} 注册成本地 bean，
     * 覆盖 RO_SERVICE_ROUTE 里的远端路由；本地实现内部 {@code getClient()} 又解析回 CT 客户端，
     * 形成 {@code CtBPMCacheManager.newProcess → IDSClientServiceImpl → CT client → newProcess} 自递归，
     * 表现为 newProcess 恒超时且 BPM 侧收不到请求。</p>
     *
     * <p>用法：{@code -Dooder.esb.scan.exclude.classes=net.ooder.bpm.web.IDSClientServiceImpl}
     * （逗号/分号/空格分隔；命中完全相等或以该值开头）。被排除的类不参与本地 bean 解析，
     * 由 ESB 远端路由接管。</p>
     */
    private static final String EXCLUDE_CLASSES_PROP = "ooder.esb.scan.exclude.classes";

    private static volatile java.util.Set<String> excludedClassPrefixes = null;

    private static java.util.Set<String> excludedClassPrefixes() {
        if (excludedClassPrefixes == null) {
            synchronized (EsbBeanFactory.class) {
                if (excludedClassPrefixes == null) {
                    java.util.Set<String> set = new java.util.HashSet<String>();
                    String raw = System.getProperty(EXCLUDE_CLASSES_PROP);
                    if (raw != null) {
                        for (String s : raw.split("[,;\\s]+")) {
                            String v = s.trim();
                            if (!v.isEmpty()) {
                                set.add(v);
                            }
                        }
                    }
                    excludedClassPrefixes = set;
                }
            }
        }
        return excludedClassPrefixes;
    }

    /** 该类是否被启动参数排除在本地 ESB 注册之外。 */
    public static boolean isExcludedLocalClass(String className) {
        if (className == null) {
            return false;
        }
        for (String prefix : excludedClassPrefixes()) {
            if (className.equals(prefix) || className.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    public ExpressionTempBean registerService(Class clazz) {

        // ★ 2026-11-11：被排除的服务实现类不再走"动态注册本地 bean"，由远端路由接管。
        if (clazz != null && isExcludedLocalClass(clazz.getName())) {
            logger.info("ESB registerService skip(excluded): " + clazz.getName());
            return null;
        }

        if (clazz.getClassLoader() instanceof DynamicClassLoader) {
            try {
                clazz = ClassUtility.loadClass(clazz.getName());
                classBeansMap.remove(clazz);
            } catch (ClassNotFoundException e) {
                e.printStackTrace();
            }

        }
        ExpressionTempBean expressionTempBean = getDefaultServiceBean(clazz);
        if (expressionTempBean == null) {
            AbstractAnnotationtExpressionTempManager localTempManager = (AbstractAnnotationtExpressionTempManager) this.getManagerMap().get("local");
            if (localTempManager == null) {
                localTempManager = (AbstractAnnotationtExpressionTempManager) this.getManagerMap().get("esb");
            }
            expressionTempBean = (ExpressionTempBean) localTempManager.fillBean(clazz, new HashMap());
            if (expressionTempBean != null) {
                this.addBean(localTempManager.getEsbBean(), expressionTempBean);
                expressionTempBean = getDefaultServiceBean(clazz);
            }

        }

        return expressionTempBean;
    }


    public ExpressionTempBean getDefaultServiceBean(Class clazz) {
        ExpressionTempBean bean = (ExpressionTempBean) classMap.get(clazz);

        List<? extends ServiceBean> beans = getServiceBeanList(clazz);
        if (beans.size() > 0) {
            for (ServiceBean tempBean : beans) {
                if (tempBean.getDataType().equals(ContextType.Action)) {
                    bean = (ExpressionTempBean) tempBean;
                }
            }
            if (bean == null) {
                bean = (ExpressionTempBean) beans.get(0);
            }
            classMap.put(clazz, bean);
        }

        return bean;
    }


    public List<? extends ServiceBean> getServiceBeanList(Class clazz) {
        List<ServiceBean> beans = classBeansMap.get(clazz);
        if (beans == null || beans.isEmpty()) {
            beans = new ArrayList<ServiceBean>();

            List<ServiceBean> copyTempBeanList = new ArrayList<ServiceBean>();
            copyTempBeanList.addAll(expressionTempBeanList);
            for (ServiceBean bean : copyTempBeanList) {
                ExpressionTempBean expressionTempBean = (ExpressionTempBean) bean;
                // ★ 2026-11-11：排除类不参与本地 bean 解析（见 EXCLUDE_CLASSES_PROP）
                if (isExcludedLocalClass(expressionTempBean.getClazz())) {
                    continue;
                }
                if (expressionTempBean.getStatus().equals(ServiceStatus.normal)) {
                    Class innerClazz = null;
                    try {
                        innerClazz = ClassUtility.loadClass(expressionTempBean.getClazz());
                        if (clazz.getName().equals(innerClazz.getName()) || clazz.isAssignableFrom(innerClazz) || ClassUtility.isAssignableFrom(clazz, innerClazz)) {
                            beans.add(expressionTempBean);
                        } else if (AbstractFunction.class.isAssignableFrom(innerClazz)) {

                        }

                    } catch (ClassNotFoundException e) {
                        ((ExpressionTempBean) bean).setStatus(ServiceStatus.unavailable);
                        logger.error("bean " + bean.getId() + "(" + bean.getClazz() + "): class not found ");
                        // logger.error("ExpressionTempManager addBean Error:", e.getMessage());
                    }
                }

                if (!beans.isEmpty()) {
                    classBeansMap.put(clazz, beans);
                }
            }
        }


        return beans;
    }

    void addBean(EsbBean esbbean, ServiceBean bean) {
        if (bean.getClazz() != null) {
            if (esbbean == null) {
                esbbean = this.getTopEsbBeanById("local");
            }
            if (idMap.containsKey(bean.getId())) {
                ServiceBean oldBean = idMap.get(bean.getId());
                assertSameIdDataType(oldBean, bean);

                if (oldBean != null && (bean.getVersion() > oldBean.getVersion() || esbbean.getEsbtype().equals(EsbBeanType.Local))) {
                    // update the bean to bigger version
                    expressionTempBeanList.remove(this.idMap.get(bean.getId()));
                    expressionTempBeanList.add(bean);
                    nameMap.put(bean.getName(), bean);
                    idMap.put(bean.getId(), bean);
                    Class clazz = null;
                    try {
                        clazz = ClassUtility.loadClass(bean.getClazz());
                        classBeansMap.remove(clazz);
                        if (bean instanceof ExpressionTempBean) {
                            classMap.put(clazz, (ExpressionTempBean) bean);
                        }
                    } catch (ClassNotFoundException e) {
                        logger.error("ExpressionTempManager addBean Error:", e);
                    }
                }
            } else {
                expressionTempBeanList.add(bean);
                nameMap.put(bean.getName(), bean);
                idMap.put(bean.getId(), bean);
            }
            JDSExpressionParserManager.fullBean((ExpressionTempBean) bean);
        }

    }

    /**
     * ★ 2026-11-11（同 id 冲突前置校验）：同一 ESB 服务 id 被「不同 dataType」的两个类声明时，
     * 启动期直接失败，禁止再靠注册顺序静默裁决。
     *
     * <p><b>为什么必须失败</b>：{@link #idMap} 每个 id 只保留一个 bean，覆盖规则是
     * 「version 更高 || esbBean 是 Local」⇒ Local 无条件覆盖，即「后注册者胜」。
     * 当 {@code *Impl}（dataType=Action，进程内真实实现）与 {@code *API}（dataType=Server，
     * HTTP 门面）共用同一 id（如 {@code IDSClientService}）时，最终生效的是谁取决于注册语句顺序：
     * 解析到 Impl ⇒ 本地自调用（{@code CtBPMCacheManager.newProcess → IDSClientServiceImpl
     * → getClient() → newProcess} 自递归，表现为恒超时且服务端收不到请求）；
     * 解析到 API ⇒ 远端代理。两者语义相反，且故障表现为静默超时/500，不查注册表无法定位。</p>
     *
     * <p><b>允许的例外</b>：{@code bean.getVersion() > oldBean.getVersion()} 视为有意的版本升级
     * （沿用既有 version 机制），只记日志不中断。</p>
     *
     * <p><b>解除方式</b>：同一进程只注册一半 —— 服务端注册 {@code *Impl}，客户端注册 {@code *API}；
     * 若为扫描误入实现类，用 {@code -Dooder.esb.scan.exclude.classes=...} 排除（被排除的一方
     * 不参与本地解析，故不构成冲突，本方法直接放行）。
     * 应急可加 {@code -Dooder.esb.assert.id-datatype=warn} 降级为告警（不建议长期使用）。</p>
     *
     * <p>本方法同时被 {@link #addBean} 与
     * {@code AbstractAnnotationtExpressionTempManager#fillBean} 调用：前者管「跨来源」冲突
     * （扫描 + 显式注册），后者管「同一次扫描内」冲突（fillBean 自身按 id 去重，addBean 看不到）。</p>
     */
    public static void assertSameIdDataType(ServiceBean oldBean, ServiceBean bean) {
        if (oldBean == null || bean == null) {
            return;
        }
        // 被启动参数排除的类不参与本地 bean 解析，不构成"二选一"冲突
        if (isExcludedLocalClass(oldBean.getClazz()) || isExcludedLocalClass(bean.getClazz())) {
            return;
        }
        ContextType oldType = oldBean.getDataType();
        ContextType newType = bean.getDataType();
        if (oldType == null || newType == null || oldType == newType) {
            return;
        }
        String detail = "id=" + bean.getId()
                + ", old=" + oldBean.getClazz() + "(" + oldType + ")"
                + ", new=" + bean.getClazz() + "(" + newType + ")";
        if (bean.getVersion() > oldBean.getVersion()) {
            logger.info("[ESB-CONFLICT] 同一 id 的 dataType 按 version 升级放行: " + detail
                    + ", version " + oldBean.getVersion() + " -> " + bean.getVersion());
            return;
        }
        String msg = "[ESB-CONFLICT] 同一服务 id 被两个类以不同 dataType 声明，拒绝启动: " + detail
                + "。同一进程只能注册一半：服务端注册 *Impl(Action)，客户端注册 *API(Server)。"
                + "若为扫描误入实现类，请用 -Dooder.esb.scan.exclude.classes=" + oldBean.getClazz() + " 排除。";
        logger.error(msg);
        if ("warn".equalsIgnoreCase(System.getProperty("ooder.esb.assert.id-datatype", "fail"))) {
            return;
        }
        throw new IllegalStateException(msg);
    }


    public Map<EsbFlowType, List<? extends ServiceBean>> getAllServiceBeanByType() {
        Map<EsbFlowType, List<? extends ServiceBean>> typeListMap = new HashMap<EsbFlowType, List<? extends ServiceBean>>();
        EsbFlowType[] types = EsbFlowType.values();
        for (EsbFlowType type : types) {
            typeListMap.put(type, this.getServiceBeanByFlowType(type));
        }
        return typeListMap;
    }

    public List<? extends ServiceBean> getServiceBeanByFlowType(EsbFlowType... flowType) {
        List<? extends ServiceBean> beans = loadAllServiceBean();
        List<EsbFlowType> flowTypes = Arrays.asList(flowType);
        List<ExpressionTempBean> fitleBeans = new ArrayList<ExpressionTempBean>();
        for (ServiceBean bean : beans) {
            if (bean.getFlowType() != null && flowTypes.contains(bean.getFlowType())) {
                if (bean instanceof ExpressionTempBean) {
                    fitleBeans.add((ExpressionTempBean) bean);
                }

            }
        }
        return fitleBeans;
    }

    public List<? extends ServiceBean> getFormula(FormulaType... flowType) {
        List<? extends ServiceBean> beans = loadAllServiceBean();
        List<FormulaType> flowTypes = Arrays.asList(flowType);
        List<ExpressionTempBean> fitleBeans = new ArrayList<ExpressionTempBean>();
        for (ServiceBean bean : beans) {
            if (bean.getType() != null && flowTypes.contains(bean.getType())) {
                if (bean instanceof ExpressionTempBean) {
                    fitleBeans.add((ExpressionTempBean) bean);
                }
            }
        }
        return fitleBeans;
    }

    Set<Class<?>> initEsbBean(String key, EsbBean esbBean) {
        Set<Class<?>> classes = new LinkedHashSet<>();
        ServiceConfigManager expressionTemManager = esbBean.getManager();
        try {
            classes = expressionTemManager.init();
            if (expressionTemManager instanceof AbstractAnnotationtExpressionTempManager) {
                if (classes != null) {
                    for (Class clazz : classes) {
                        if (clazz != null) {
                            allClass.put(clazz.getName(), clazz);
                        }
                    }
                } else {
                    logger.warn("ExpressionTempManager [" + esbBean.getId() + "]Init Error: calsses is null, path[" + esbBean.getPath() + "]");
                }
            }


        } catch (JDSBusException e) {
            logger.error("ExpressionTempManager Init Error:", e);
            e.printStackTrace();
        }
        managerMap.put(key, expressionTemManager);
        configListMap.put(esbBean.getPath(), expressionTemManager.loadAllService());
        esbBeanKeyMap.put(key, expressionTemManager.loadAllService());
        List<ServiceBean> esbList = expressionTemManager.loadAllService();
        for (ServiceBean bean : esbList) {
            addBean(esbBean, bean);
        }

        for (ServiceBean bean : esbList) {
            if (bean instanceof ExpressionTempBean) {
                try {
                    if (bean.getClazz() != null) {
                        Class clazz = ClassUtility.loadClass(bean.getClazz());
                        Constructor[] constructors = clazz.getDeclaredConstructors();
                        for (Constructor constructor : constructors) {
                            Parameter[] parameters = constructor.getParameters();
                            if (bean.getDataType() != null && bean.getDataType().equals(ContextType.Server)) {
                                ((ExpressionTempBean) bean).setFlowType(EsbFlowType.remoteAction);
                            }

                            if (parameters.length > 0 && constructor.getAnnotation(EsbConstructor.class) != null) {
                                StringBuffer strMethod = new StringBuffer();
                                strMethod.append(clazz.getSimpleName() + "(");
                                for (Parameter param : parameters) {
                                    ExpressionTempBean paramBean = this.getDefaultServiceBean(param.getType());
                                    if (paramBean != null) {
                                        strMethod.append("$" + paramBean.getExpressionArr() + ",");
                                    } else {
                                        strMethod.append("null,");
                                    }
                                }
                                strMethod.deleteCharAt(strMethod.length() - 1);
                                strMethod.append(")");
                                ((ExpressionTempBean) bean).setExpressionArr(strMethod.toString());
                                // System.out.println("--------------" + ((ExpressionTempBean) bean).getExpressionArr());
                            }
                        }
                        JDSExpressionParserManager.fullBean((ExpressionTempBean) bean);
                    } else {
                        logger.warn("bean " + bean.getId() + ": class in null");
                    }


                } catch (ClassNotFoundException e) {
                    logger.warn("bean " + bean.getId() + "(" + bean.getClazz() + "): class not found ");
                    //  logger.error("ExpressionTempManager Init Error:", e);
                }
            }

        }


        return classes;

    }

    public static Class<?> addClassCache(String className, Class<?> clazz) {
        allClass.put(className, clazz);
        return clazz;
    }

    public static void clear(String className) {
        allClass.remove(className);
    }

    public static Class<?> findClass(String className) {
        Class<?> clazz = allClass.get(className);
        return clazz;
    }


    public Map<String, Class<?>> getAllClass() {
        allClass.putAll(ClassUtility.getDynClassMap());
        return allClass;
    }

    public List<Class> findDicClass(Class<Enums> dicClass) {
        List<Class> classList = new ArrayList<>();
        Set<String> classNameSet = allClass.keySet();
        for (String className : classNameSet) {
            Class clazz = findClass(className);
            if (dicClass.isAssignableFrom(clazz)) {
                classList.add(clazz);
            }
        }
        return classList;
    }

    public Set<Class<?>> getAllClassBykey(String esbkey) {
        Set<Class<?>> classes = new LinkedHashSet<>();
        if (esbkey == null) {
            esbkey = "local";
        }
        Map<String, EsbBean> esbBeanMap = esbBeanConfig.getEsbBeanMap();
        EsbBean esbBean = esbBeanMap.get(esbkey);
        if (esbBean != null) {
            ServiceConfigManager expressionTemManager = esbBean.getManager();
            try {
                classes = expressionTemManager.init();
            } catch (JDSBusException e) {
                logger.error("ExpressionTempManager Init Error:", e);
                e.printStackTrace();
            }
        }
        return classes;
    }


    Map<String, ServiceConfigManager> getManagerMap() {
        return managerMap;
    }

    Map<String, ServiceBean> getNameMap() {
        return nameMap;
    }

    public List<? extends ServiceBean> getAllServiceBeanByEsbKey(String key) {
        return esbBeanKeyMap.get(key);
    }


    public List<? extends ServiceBean> getServiceBeanByName(String serviceName) {
        Set<String> keySet = configListMap.keySet();
        List<ServiceBean> beans = new ArrayList<ServiceBean>();
        for (String key : keySet) {
            ServiceBean bean = getServiceBeanInEsb(key, serviceName);
            if (bean != null) {
                beans.add(bean);
            }
        }
        return beans;
    }


    private ServiceBean getServiceBeanInEsb(String esbkey, String serviceName) {
        List<? extends ServiceBean> beans = configListMap.get(esbkey);
        if (beans != null) {
            for (ServiceBean serviceBean : beans) {
                if (serviceBean.getId().equals(serviceName)) {
                    return serviceBean;
                }
            }
        }
        return null;
    }


    public EsbBeanConfig getEsbBeanConfig() {
        return esbBeanConfig;
    }

    public List<? extends ServiceBean> loadAllServiceBean() {
        return expressionTempBeanList;
    }


    public Map<String, List<? extends ServiceBean>> getConfigListMap() {
        return configListMap;
    }

    /***
     * Esb 初始化
     */
    public void init() {
        logger.info("========== EsbBeanFactory.init() start ==========");
        Map<String, EsbBean> esbBeanMap = esbBeanConfig.getEsbBeanMap();
        logger.info("esbBeanMap size: " + (esbBeanMap != null ? esbBeanMap.size() : "null"));
        if (esbBeanMap == null || esbBeanMap.isEmpty()) {
            logger.warn("esbBeanMap is empty, ESB initialization skipped!");
            return;
        }
        // ★ 2026-10-17（JDK25 换装）：local.path 可被启动参数收窄/覆盖。
        //   背景：默认 `*net.ooder;*view.` 会按文件枚举 net.ooder 下全部类；当某些类只存在于
        //   fat-jar 的嵌套依赖（如 BOOT-INF/lib/scene-engine 的 scene.nlp.workflow.ActionNode）时，
        //   JarLoader 无法装载 → NoClassDefFoundError 直接阻断启动。
        //   现允许节点用 -Dooder.esb.scan.local.path=*pkg1;*pkg2;*view. 明确声明扫描范围。
        String localPathOverride = System.getProperty("ooder.esb.scan.local.path");
        if (localPathOverride != null && !localPathOverride.trim().isEmpty()) {
            EsbBean localBean = esbBeanMap.get("local");
            if (localBean != null) {
                logger.info("ESB local.path override: " + localBean.getPath() + " -> " + localPathOverride.trim());
                localBean.setPath(localPathOverride.trim());
            } else {
                logger.warn("ESB local.path override ignored: esbBeanMap has no 'local' bean");
            }
        }
        Iterator<String> it = esbBeanMap.keySet().iterator();
        for (; it.hasNext(); ) {
            String key = it.next();
            EsbBean esbBean = esbBeanMap.get(key);
            logger.info("Initializing ESB Bean: " + key + ", path: " + (esbBean != null ? esbBean.getPath() : "null"));
            initEsbBean(key, esbBean);
            esbBeanList.add(esbBean);
        }
        // ★ 2026-10-21（ESB 可观测）：扫描结果统计 —— 排障时先看这一段即可判断
        //   "某个服务为什么解析不到"（没扫到 / 扫到但不可用 / 类名不匹配）。
        logScanSummary();
        logger.info("========== EsbBeanFactory.init() end ==========");

    }

    /**
     * ★ 2026-10-21：<b>ESB 扫描结果统计</b>（启动期一次性输出，可观测）。
     *
     * <p><b>为什么需要</b>：{@code EsbUtil.parExpression(Class)} 在注册表里找不到服务 bean 时
     * <b>静默返回 null</b>（无日志）。线上因此表现为流程引擎核心服务恒为 null
     * （"远程newProcess返回null"、场景实例启动失败），但启动日志完全无线索。</p>
     *
     * <p>本方法如实打印：服务 bean 总数 / 可用与不可用 / 扫描到的 {@code net.ooder} 包分布 /
     * {@code net.ooder.bpm.client.api} 命中情况 / 4 个核心服务是否注册。
     * 用类名后缀字符串匹配判断核心服务，避免本模块反向依赖 bpm 接口。</p>
     */
    private void logScanSummary() {
        try {
            List<? extends ServiceBean> beans = loadAllServiceBean();
            int total = beans == null ? 0 : beans.size();
            int normal = 0;
            int unavailable = 0;
            int noClazz = 0;
            java.util.Map<String, Integer> pkgCount = new java.util.TreeMap<>();
            StringBuilder bpmApi = new StringBuilder();
            boolean hasProcessInst = false;
            boolean hasProcessDef = false;
            boolean hasRight = false;
            boolean hasFdt = false;
            if (beans != null) {
                for (ServiceBean sb : beans) {
                    if (!(sb instanceof ExpressionTempBean)) {
                        continue;
                    }
                    ExpressionTempBean eb = (ExpressionTempBean) sb;
                    if (eb.getStatus() != null && ServiceStatus.unavailable.equals(eb.getStatus())) {
                        unavailable++;
                    } else {
                        normal++;
                    }
                    String cn = eb.getClazz();
                    if (cn == null || cn.isEmpty()) {
                        noClazz++;
                        continue;
                    }
                    int idx = cn.lastIndexOf('.');
                    String pkg = idx > 0 ? cn.substring(0, idx) : "(default)";
                    Integer c = pkgCount.get(pkg);
                    pkgCount.put(pkg, c == null ? 1 : c + 1);
                    if (cn.startsWith("net.ooder.bpm.client.api.")) {
                        if (bpmApi.length() > 0) {
                            bpmApi.append(", ");
                        }
                        bpmApi.append(cn.substring(cn.lastIndexOf('.') + 1));
                    }
                    if (cn.endsWith("ProcessInstServiceAPI")) {
                        hasProcessInst = true;
                    }
                    if (cn.endsWith("ProcessDefServiceAPI")) {
                        hasProcessDef = true;
                    }
                    if (cn.endsWith("RightServiceAPI") || cn.endsWith("RightServiceImpl")) {
                        hasRight = true;
                    }
                    if (cn.endsWith("FDTServiceAPI") || cn.endsWith("FDTServiceImpl")) {
                        hasFdt = true;
                    }
                }
            }
            logger.info("[ESB-SCAN] 汇总: 服务bean总数={}, 可用={}, 不可用={}, 无clazz={}, 命名空间数={}",
                total, normal, unavailable, noClazz, esbBeanList == null ? 0 : esbBeanList.size());

            // ★ 2026-10-24：核心服务改按**注册表 id**判定（与 EsbUtil.parExpression 的真实查找口径一致）。
            //   旧口径按 bean.clazz 后缀匹配，当同一 id 由「API 门面」与「Impl」共同声明时
            //   （如 ProcessDefService：clazz 落在 ProcessDefServiceImpl）会误报 MISS，
            //   而服务实际可用 —— /api/ids/ProcessDefService/* 能正常返回数据。
            Map<String, ServiceBean> regMap = getIdMap();
            boolean idProcInst = regMap != null && regMap.containsKey("ProcessInstService");
            boolean idProcDef = regMap != null && regMap.containsKey("ProcessDefService");
            boolean idRight = regMap != null && regMap.containsKey("RightService");
            boolean idFdt = regMap != null && regMap.containsKey("FDTService");
            hasProcessInst = idProcInst || hasProcessInst;
            hasProcessDef = idProcDef || hasProcessDef;
            hasRight = idRight || hasRight;
            hasFdt = idFdt || hasFdt;
            logger.info("[ESB-SCAN] 核心服务id实现: ProcessInstService={}, ProcessDefService={}, RightService={}, FDTService={}",
                implOf(regMap, "ProcessInstService"), implOf(regMap, "ProcessDefService"),
                implOf(regMap, "RightService"), implOf(regMap, "FDTService"));

            List<String> top = new ArrayList<>();
            for (java.util.Map.Entry<String, Integer> e : pkgCount.entrySet()) {
                if (e.getKey().startsWith("net.ooder") || "(default)".equals(e.getKey())) {
                    top.add(e.getKey() + "=" + e.getValue());
                }
            }
            logger.info("[ESB-SCAN] 包分布(net.ooder, 共{}个包){}: {}",
                top.size(), top.size() > 60 ? "前60" : "", top.size() > 60 ? top.subList(0, 60) : top);
            logger.info("[ESB-SCAN] net.ooder.bpm.client.api 命中: {}",
                bpmApi.length() == 0 ? "MISS(该包未被扫描到)" : bpmApi.toString());
            logger.info("[ESB-SCAN] 核心服务: ProcessInstServiceAPI={}, ProcessDefServiceAPI={}, RightService={}, FDTService={}",
                hasProcessInst ? "HIT" : "MISS", hasProcessDef ? "HIT" : "MISS",
                hasRight ? "HIT" : "MISS", hasFdt ? "HIT" : "MISS");
            if (!hasProcessInst) {
                logger.error("[ESB-SCAN] ★ ProcessInstServiceAPI 未被注册 ⇒ "
                    + "EsbUtil.parExpression(ProcessInstService) 必为 null，流程实例创建(newProcess)不可用。"
                    + " 请检查 ooder-workflow 所在 jar 是否在 ESB 扫描路径内"
                    + "（fat-jar 的 BOOT-INF/lib 不会被枚举）；可用 -Dooder.esb.scan.local.path 收窄/修正，"
                    + "或将该依赖外置到 lib/ 下。");
            }
        } catch (Throwable t) {
            logger.warn("[ESB-SCAN] 统计失败(不影响启动): " + t.getMessage());
        }
    }

    /** 核心服务 id 在注册表里的**最终实现类**（SimpleName）；未注册返回 MISS。 */
    private static String implOf(Map<String, ServiceBean> regMap, String id) {
        if (regMap == null) {
            return "MISS";
        }
        ServiceBean sb = regMap.get(id);
        if (sb == null) {
            return "MISS";
        }
        if (sb instanceof ExpressionTempBean) {
            String cn = ((ExpressionTempBean) sb).getClazz();
            if (cn != null && !cn.isEmpty()) {
                return cn.substring(cn.lastIndexOf('.') + 1);
            }
        }
        return sb.getClass().getSimpleName();
    }


    public ServiceBean getEsbBeanById(String objId) {
        EsbBeanFactory factory = EsbBeanFactory.getInstance();
        if (objId.startsWith("$")) {
            objId = objId.substring(1);
        }
        ExpressionTempBean bean = (ExpressionTempBean) factory.getIdMap().get(objId);

        if (factory.getEsbBeanConfig().getReload() != null && factory.getEsbBeanConfig().getReload().equals("true")) {
            ExpressionParser parser = JDSExpressionParserManager.getExpressionParser(null);
            try {
                JDSExpressionParserManager.loadStaticAllData(true);
            } catch (Exception e) {
                e.printStackTrace();
            }
            if (bean.getPath() != null) {
                File file = new File(bean.getPath());
                if (bean.getCreatTime() == null || file.lastModified() > bean.getCreatTime()) {
                    String className = bean.getClazz();
                    try {
                        Class clazz = ClassUtility.loadClass(className);
                        EsbBeanAnnotation annotation = AnnotationUtil.getClassAnnotation(clazz, EsbBeanAnnotation.class);
                        bean.setExpressionArr(annotation.expressionArr());
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }
            }

        }
        return bean;

    }

    public static String formatFilePath(String path) {
        if (!"/".equals(File.separator)) {
            path = StringUtility.replace(path, "/", File.separator);
        } else {
            path = StringUtility.replace(path, "\\", File.separator);
        }
        return path;
    }

    public List<EsbBean> getLocalBeanList() {
        List<EsbBean> localBeans = new ArrayList<>();
        for (EsbBean esbBean : esbBeanList) {
            if (esbBean.getServerUrl() == null || esbBean.getServerUrl().equals("")) {
                esbBean.setEsbtype(EsbBeanType.Local);
                localBeans.add(esbBean);
            }
        }

        return localBeans;
    }

    public List<EsbBean> getRemoveBeanList() {
        List<EsbBean> localBeans = new ArrayList<>();
        for (EsbBean esbBean : esbBeanList) {
            if (esbBean.getServerUrl() != null && !esbBean.getServerUrl().equals("")) {
                if (esbBean.getEsbtype().equals(EsbBeanType.Local)) {
                    esbBean.setEsbtype(EsbBeanType.Remote);
                }
                localBeans.add(esbBean);
            }
        }

        return localBeans;

    }

    public List<EsbBean> getSystemBeanList() {
        List<EsbBean> localBeans = new ArrayList<>();
        for (EsbBean esbBean : esbBeanList) {
            if (esbBean.getEsbtype().equals(EsbBeanType.System)) {
                localBeans.add(esbBean);
            }
        }
        return localBeans;
    }

    public List<EsbBean> getEsbBeanList() {
        return esbBeanList;
    }

    public void setEsbBeanList(List<EsbBean> esbBeanList) {
        this.esbBeanList = esbBeanList;
    }


    public Map<String, ServiceBean> getIdMap() {
        return idMap;
    }


}