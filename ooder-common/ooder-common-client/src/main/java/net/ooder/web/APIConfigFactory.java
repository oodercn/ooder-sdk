/**
 * $RCSfile: APIConfigFactory.java,v $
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
package net.ooder.web;

import net.ooder.common.JDSConstants;
import net.ooder.common.logging.Log;
import net.ooder.common.logging.LogFactory;
import net.ooder.common.util.ClassUtility;
import net.ooder.common.util.StringUtility;
import net.ooder.common.util.java.TmpJavaFileObject;
import net.ooder.esb.config.manager.EsbBeanFactory;
import net.ooder.esb.config.manager.ServiceBean;
import net.ooder.web.util.JSONGenUtil;
import javassist.*;

import javax.tools.JavaFileObject;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class APIConfigFactory {


    Map<CtClass, APIConfig> classMap = new ConcurrentHashMap<CtClass, APIConfig>();

    Map<String, APIConfig> classApiMap = new ConcurrentHashMap<String, APIConfig>();

    private Map<String, RequestMethodBean> apiConfigMap = new ConcurrentHashMap<String, RequestMethodBean>();

    private Map<String, List<APIConfig>> apiConfigPaths = new ConcurrentHashMap<String, List<APIConfig>>();

    private Map<String, Class<?>> allClassMap = new HashMap<>();

    static APIConfigFactory instance;

    private static final Log logger = LogFactory.getLog(JDSConstants.CONFIG_KEY, APIConfigFactory.class);

    public static final String THREAD_LOCK = "Thread Lock";

    private static final boolean DEBUG_GET_REQUEST_MAPPING_BEAN = false;

    public static APIConfigFactory getInstance() {
        if (instance == null) {
            synchronized (THREAD_LOCK) {
                if (instance == null) {
                    instance = new APIConfigFactory();
                }
            }
        }
        return instance;
    }

    APIConfigFactory() {
        this.reload();
    }

    public synchronized void reload() {
        classMap.clear();
        classApiMap.clear();
        apiConfigMap.clear();
        allClassMap.putAll(EsbBeanFactory.getInstance().getAllClass());
        Set<Map.Entry<String, Class<?>>> allClass = allClassMap.entrySet();
        int count = 0;
        for (Map.Entry<String, Class<?>> clazzEntry : allClass) {
            Class clazz = clazzEntry.getValue();
            try {
                getAPIConfig(clazz.getName());
                count++;
            } catch (NotFoundException e) {
                e.printStackTrace();
            }
        }
    }

    public void reload(String clazzName) throws NotFoundException {
        ClassPool pool = ClassPool.getDefault();
        classApiMap.remove(clazzName);
        CtClass ct = pool.getCtClass(clazzName);
        classMap.remove(ct);

//        Map<String, JavaFileObject> fileObjectMap = ClassUtility.getFileObjectMap();
//
//        if (fileObjectMap.containsKey(clazzName)) {
//            Set<String> classNameSet = ClassUtility.getFileObjectMap().keySet();
//            HashSet<String> nameSet = new LinkedHashSet();
//            nameSet.addAll(classNameSet);
//            for (String className : nameSet) {
//                if (className.equals(clazzName)) {
//                    // if (className.equals(clazzName) || className.startsWith(clazzName + "$")) {
//                    TmpJavaFileObject fileObject = (TmpJavaFileObject) fileObjectMap.get(className);
//                    ByteArrayClassPath path = new ByteArrayClassPath(clazzName, fileObject.getCompiledBytes());
//                    pool.appendClassPath(path);
//                }
//            }
//            CtClass ct = pool.getCtClass(clazzName);
//            classMap.remove(ct);
//
//        } else {
//            this.getAPIConfig(clazzName);
//        }

    }

    public Set<Class<?>> dyReload(Set<Class<?>> allClass) {
        if (allClass != null) {
            for (Class clazz : allClass) {
                try {
                    //if (!clazz.isInterface()) {
                    reload(clazz.getName());
                    //  }
                } catch (NotFoundException e) {
                    e.printStackTrace();
                }
            }
        }

        return allClass;


    }


    public APIConfig getAPIConfigByEsbId(String esbbeanId) throws NotFoundException {
        ClassPool pool = ClassPool.getDefault();
        ServiceBean bean = EsbBeanFactory.getInstance().getIdMap().get(esbbeanId);
        return getAPIConfig(bean.getClazz());
    }

    public void clear(String url) {
        String localPath = formatUrl(url);
        RequestMethodBean bean = this.findMethodBean(localPath);
        if (bean != null) {
            String className = null;
            try {
                className = bean.getSourceMethod().getDeclaringClass().getName();
                Class clazz = JSONGenUtil.getInnerReturnType(bean.getSourceMethod());
                getAPIConfig(clazz.getName());
                getAPIConfig(className);
            } catch (Exception e) {
                e.printStackTrace();
            }
        }

    }

    public RequestMethodBean getRequestMappingBean(String url) {
        if (DEBUG_GET_REQUEST_MAPPING_BEAN) {
            logger.debug("APIConfigFactory.getRequestMappingBean: url=" + url);
        }
        RequestMethodBean requestMethodBean = apiConfigMap.get(url);
        if (requestMethodBean == null && url.startsWith("/")) {
            requestMethodBean = apiConfigMap.get(url.substring(1));
        }
        return requestMethodBean;
    }

    public int getApiConfigMapSize() {
        return apiConfigMap.size();
    }

    private String formatUrl(String url) {
        url = StringUtility.replace(url, "//", "/");
        if (url.indexOf("/") == -1) {
            url = StringUtility.replace(url, ".", "/");
        }
        String localPath = url;
        if (!localPath.startsWith("/")) {
            localPath = "/" + localPath;
        }
        return localPath;
    }

    public RequestMethodBean findMethodBean(String url) {
        String localPath = formatUrl(url);
        RequestMethodBean methodBean = apiConfigMap.get(localPath);
        synchronized (localPath) {
            String methodUrl = "";
            if (methodBean == null) {
                HashSet<String> nameSet = new LinkedHashSet();
                Set<String> keySet = apiConfigMap.keySet();
                nameSet.addAll(keySet);
                for (String key : nameSet) {
                    String configUrl = key;
                    while (configUrl.indexOf("{") > -1 && configUrl.indexOf("}") > -1) {
                        int start = configUrl.indexOf("{");
                        int end = configUrl.indexOf("}");
                        configUrl = StringUtility.replace(configUrl, configUrl.substring(start, end + 1), ".*?");
                    }

                    if (!configUrl.endsWith("?")) {
                        configUrl = configUrl + "$";
                    }
                    Pattern p = Pattern.compile(configUrl, Pattern.CASE_INSENSITIVE);
                    Matcher matcher = p.matcher(localPath);
                    if (matcher.find()) {
                        if (key.length() > methodUrl.length()) {
                            methodBean = apiConfigMap.get(key);
                        }
                    }
                }

            }
        }

        return methodBean;
    }


    public APIConfig getAPIConfig(String clazzName) throws NotFoundException {
        ClassPool pool = ClassPool.getDefault();
        APIConfig config = classApiMap.get(clazzName);
        if (config == null) {
            CtClass ct = null;
            try {
                ct = pool.getCtClass(clazzName);
            } catch (NotFoundException e) {
                // 简写类名降级：尝试从dynClassMap/fileObjectMap中按后缀匹配全限定名
                String resolvedName = resolveFullClassName(clazzName);
                if (resolvedName != null && !resolvedName.equals(clazzName)) {
                    logger.info("[APIConfigFactory] 简写类名降级: " + clazzName + " -> " + resolvedName);
                    try {
                        ct = pool.getCtClass(resolvedName);
                        clazzName = resolvedName; // 更新为全限定名以便缓存
                    } catch (NotFoundException e2) {
                        logger.warn("[APIConfigFactory] 全限定名也无法解析: " + resolvedName);
                        // ★ 编译前阶段类未就绪，返回null而非抛异常，避免NPE传播
                        return null;
                    }
                } else {
                    // ★ 编译前阶段类未就绪，返回null而非抛异常
                    logger.debug("[APIConfigFactory] 类未编译，返回null: " + clazzName);
                    return null;
                }
            }
            // ★ ct可能为null（编译前阶段类未就绪），跳过后续处理
            if (ct == null) {
                return null;
            }
            config = getAPIConfig(ct);
            if (config!=null){
                classApiMap.put(clazzName, config);
                List<APIConfig> configs = getAPIConfigs(config.getUrl());
                if (!configs.contains(config)) {
                    configs.add(config);
                }
            }
        }


//        Map<String, JavaFileObject> fileObjectMap = ClassUtility.getFileObjectMap();
//        if (fileObjectMap.containsKey(clazzName)) {
//            Set<String> classNameSet = ClassUtility.getFileObjectMap().keySet();
//            HashSet<String> nameSet = new LinkedHashSet();
//            nameSet.addAll(classNameSet);
//            for (String className : nameSet) {
//                if (className.equals(clazzName) || className.startsWith(clazzName + "$")) {
//                    TmpJavaFileObject fileObject = (TmpJavaFileObject) fileObjectMap.get(className);
//                    ByteArrayClassPath path = new ByteArrayClassPath(clazzName, fileObject.getCompiledBytes());
//                    pool.appendClassPath(path);
//                }
//            }
//
//            CtClass ct = pool.getCtClass(clazzName);
//            // if (!ct.isInterface()) {
//            config = getAPIConfig(ct);
//            //}
//        } else {
//
//            if (config == null) {
//                CtClass ct = pool.getCtClass(clazzName);
//                //if (!ct.isInterface()) {
//                config = getAPIConfig(ct);
//                if (config!=null){
//                    classApiMap.put(clazzName, config);
//                    List<APIConfig> configs = getAPIConfigs(config.getUrl());
//                    if (!configs.contains(config)) {
//                        configs.add(config);
//                    }
//                }
//                //   }
//            }
//        }
        return config;
    }

    /**
     * 简写类名解析为全限定名。
     * 例如 "view.StudentCourseSchedule" → "net.ooder.test.view.studentcourseschedule.view.StudentCourseSchedule"
     * 优先从 dynClassMap 匹配，其次从 fileObjectMap 匹配。
     */
    private String resolveFullClassName(String shortName) {
        if (shortName == null || shortName.isEmpty()) return null;
        // 如果已经是全限定名（包含3个以上的.），直接返回
        if (shortName.split("\\.").length >= 3) return shortName;

        String simpleName = shortName.contains(".")
                ? shortName.substring(shortName.lastIndexOf(".") + 1)
                : shortName;

        // 1. 从 dynClassMap 按简单类名后缀匹配
        for (String fullKey : ClassUtility.dynClassMap.keySet()) {
            if (fullKey.endsWith("." + simpleName) || fullKey.equals(simpleName)) {
                return fullKey;
            }
        }

        // 2. 从 fileObjectMap 按简单类名后缀匹配
        Map<String, JavaFileObject> fileObjMap = ClassUtility.getFileObjectMap();
        if (fileObjMap != null) {
            for (String fullKey : fileObjMap.keySet()) {
                if (fullKey.endsWith("." + simpleName) || fullKey.equals(simpleName)) {
                    return fullKey;
                }
            }
        }

        // 3. 尝试 ClassUtility.loadClass() 反向解析
        try {
            Class<?> clazz = ClassUtility.loadClass(shortName);
            if (clazz != null) {
                return clazz.getName();
            }
        } catch (ClassNotFoundException cnfe) {
            // ignore
        }

        return null;
    }

    /**
     * ★ 2026-10-25（S13）：是否为「API 契约侧」的类（承载端点实现）。
     *
     * <p>本仓分层约定：契约在 {@code *.domain.*}（如
     * {@code net.ooder.org.domain.nav.NavDepartmentTreeAPI}）或 {@code *.api.*}
     * （如 {@code net.ooder.org.view.department.api.DepartmentService}）；
     * 视图/表单类在 {@code *.view.*}，不承载端点。仅用于同 URL 冲突裁决。</p>
     */
    private static boolean isApiSide(String className) {
        if (className == null) {
            return false;
        }
        return className.contains(".domain.") || className.contains(".api.");
    }

    public List<APIConfig> getAPIConfigs(String url) {
        List<APIConfig> configs = apiConfigPaths.get(url);
        if (configs == null) {
            configs = new ArrayList<>();
            apiConfigPaths.put(url, configs);
        }
        return configs;

    }

    public APIConfig getAPIConfig(CtClass clazz) {
        APIConfig config = classMap.get(clazz);
        if (config == null) {
            try {
                config = new APIConfig(clazz);
                for (RequestMethodBean bean : config.getMethods()) {
                    if (bean.getUrl() != null) {
                        RequestMethodBean exist = apiConfigMap.get(bean.getUrl());
                        if (exist != null && !exist.getClassName().equals(bean.getClassName())) {
                            Class sclazz = bean.getSourceMethod() != null ? bean.getSourceMethod().getDeclaringClass() : null;
                            Class oclazz = exist.getSourceMethod() != null ? exist.getSourceMethod().getDeclaringClass() : null;
                            if (sclazz == null || oclazz == null) {
                                // 无法裁决时保留先到者
                                continue;
                            }
                            if (oclazz.isAssignableFrom(sclazz)) {
                                apiConfigMap.put(bean.getUrl(), bean);
                            } else if (!sclazz.isAssignableFrom(oclazz)) {
                                /**
                                 * ★ 2026-10-25（S13）：**同 URL 冲突裁决**。
                                 *
                                 * <p>同一 URL 常被两方各注册一次：视图接口（如
                                 * {@code net.ooder.org.view.nav.DepartmentGrid}）与 API 契约
                                 * （如 {@code net.ooder.org.domain.nav.NavDepartmentTreeAPI}）。
                                 * 视图接口不承载端点实现，若让它占住 {@code apiConfigMap}，
                                 * 该 URL 就没有可用映射 ⇒ 运行期 404（org3 的 DepartmentGrid、
                                 * DepartmentBaseInfo 均由此导致）。</p>
                                 *
                                 * <p>裁决规则：**API 契约侧胜出**（包名含 {@code .domain.} 或 {@code .api.}）。</p>
                                 */
                                boolean lastIsApi = isApiSide(bean.getClassName());
                                boolean firstIsApi = isApiSide(exist.getClassName());
                                if (lastIsApi && !firstIsApi) {
                                    apiConfigMap.put(bean.getUrl(), bean);
                                    logger.warn("[APIConfigFactory] url 冲突裁决：API 契约胜出 url[" + bean.getUrl()
                                            + "] " + exist.getClassName() + " -> " + bean.getClassName());
                                } else if (firstIsApi && !lastIsApi) {
                                    logger.warn("[APIConfigFactory] url 冲突裁决：保留 API 契约 url[" + bean.getUrl()
                                            + "]，忽略视图类 " + bean.getClassName());
                                } else {
                                    logger.error("url[" + bean.getUrl() + "] error");
                                    logger.error("error info fristUlr:[" + exist.getClassName() + ":" + exist.getName() + "]===>  lastUrl[" + bean.getClassName() + ":" + bean.getName() + "]");
                                }
                            }
                        } else {
                            apiConfigMap.put(bean.getUrl(), bean);
                        }
                    }
                }
            } catch (Throwable e) {
                logger.error("class APIConfig [" + clazz.getName() + "] error");
                e.printStackTrace();
            }
            // if (!clazz.isInterface()) {
            try {
                for (CtClass iclazz : clazz.getInterfaces()) {
                    if (allClassMap.containsKey(iclazz.getName())) {
                        classMap.put(iclazz, config);
                    }
                }
            } catch (NotFoundException e) {
                e.printStackTrace();
            }
            //    }
            if (config!=null){
                classMap.put(clazz, config);
            }

        }
        return config;
    }


    public synchronized RequestMappingBean getMapping(Method method, CtClass parentClass) throws SecurityException, NotFoundException {
        ClassPool pool = ClassPool.getDefault();
        APIConfig config = getAPIConfig(parentClass);
        Class[] clazzs = method.getParameterTypes();
        CtClass[] ctClazz = new CtClass[clazzs.length];
        for (int k = 0; k < clazzs.length; k++) {
            ctClazz[k] = pool.get(clazzs[k].getName());
        }
        RequestMappingBean mapping = null;
        RequestMethodBean hit = null;
        CtMethod pmethod = null;
        try {
            pmethod = parentClass.getDeclaredMethod(method.getName(), ctClazz);
        } catch (NotFoundException e) {
            pmethod = null;
        }
        if (pmethod != null) {
            hit = config.getMethodMap().get(pmethod);
        }
        if (hit != null) {
            mapping = hit.getMappingBean();
        }
        if (mapping == null) {
            // ★ 同名重载回退(2026-09-07): 接口方法与 controller 方法名相同但含多个重载(如 newProcess(2参)
            //   与 newProcess(3参)→value=newProcessWithUser)时, methodMap 键为 controller CtMethod,
            //   与接口 CtMethod 不相等导致精确查找 miss 并错配到首个同名端点。
            //   回退按 方法名+参数个数 匹配, 使 3 参 newProcess 可靠命中 newProcessWithUser。
            for (RequestMethodBean bean : config.getMethods()) {
                if (bean == null) {
                    continue;
                }
                if (method.getName().equals(bean.getMethodName())
                        && bean.getParamsMap() != null
                        && bean.getParamsMap().size() == ctClazz.length) {
                    mapping = bean.getMappingBean();
                    if (mapping != null) {
                        break;
                    }
                }
            }
        }
        return mapping;

    }

}
