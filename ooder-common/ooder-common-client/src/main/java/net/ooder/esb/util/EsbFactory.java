/**
 * $RCSfile: EsbFactory.java,v $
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
package net.ooder.esb.util;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import net.ooder.annotation.EsbObj;
import net.ooder.annotation.EsbRequest;
import net.ooder.client.GetJDSClient;
import net.ooder.client.JDSSessionFactory;
import net.ooder.common.*;
import net.ooder.common.cache.CacheManagerFactory;
import net.ooder.common.expression.ParseException;
import net.ooder.common.expression.function.Function;
import net.ooder.common.logging.Log;
import net.ooder.common.logging.LogFactory;
import net.ooder.common.util.ClassUtility;
import net.ooder.config.JDSConfig;
import net.ooder.context.JDSActionContext;
import net.ooder.context.JDSContext;
import net.ooder.esb.config.invocation.DebugInterceptor;
import net.ooder.esb.config.manager.EsbBeanFactory;
import net.ooder.esb.config.manager.ExpressionTempBean;
import net.ooder.esb.config.manager.JDSExpressionParserManager;
import net.ooder.esb.config.manager.ServiceBean;
import net.ooder.esb.expression.*;
import net.ooder.jds.core.esb.util.ActionContext;
import net.ooder.server.JDSClientService;
import net.sf.cglib.core.Signature;
import net.sf.cglib.core.TypeUtils;
import net.sf.cglib.proxy.*;
import org.mvel2.MVEL;
import org.mvel2.Macro;
import org.mvel2.MacroProcessor;
import org.mvel2.ParserContext;
import org.mvel2.compiler.ExpressionCompiler;
import org.mvel2.integration.Interceptor;
import org.mvel2.util.ArrayTools;
import org.mvel2.util.MethodStub;
import org.mvel2.util.ParseTools;
import org.objectweb.asm.Type;
import org.springframework.beans.factory.annotation.Autowired;

import java.io.Serializable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.*;


public class EsbFactory {
    private static final Log logger = LogFactory.getLog(ESBConstants.CONFIG_KEY, EsbFactory.class);
    private final static Map signatureMap = new HashMap();
    private final static Map<String, ExpressionCompiler> compilerMap = new HashMap<String, ExpressionCompiler>();

    private static Class[] JSONClass = new Class[]{JSONObject.class, JSONArray.class};

    private static Class contextClass;
    private static Object esbContext;
    private final static String EsbKey = "$";
    private final static String ESBMVELSOURCE = "ESBMVELSOURCE";


    private static boolean init = false;

    public synchronized static void initBus() {
        try {
            if (!init) {
                loadStaticAllData(true);
                // ★ 2026-10-07(4-B-7 事后修复)：在生成 ESB context root 接口**之前**预注册
                //   GetJDSClient（@EsbBeanAnnotation(id="JDSC", expressionArr="GetJDSClient()")）。
                //
                //   根因：getEsbContext() 用 InterfaceMaker 按 EsbBeanFactory.loadAllServiceBean()
                //        （= expressionTempBeanList）一次性生成接口并**永久缓存**（if contextClass==null）。
                //        本部署 application.properties 为 `ooder.path=`（空）+ `ooder.esb.manual-register=true`，
                //        自动扫描关闭 ⇒ 若 JDSC 仅在运行时由 StudioBpmClientProvider.registerService() 事后补注册，
                //        接口里就没有 GetJDSClient() 方法 ⇒ MVEL 求值 `GetJDSClient()` 抛 PropertyAccessException
                //        ⇒ 系统级 WorkflowClientService 建不出来 ⇒ RemoteWorkflowBridge.newProcess 返回 null
                //        ⇒ 该财务流程无法启动。
                //   注：returntype 由 SpringMVCTempLoadProxy 取自 expressionArr 去括号 = "GetJDSClient"，
                //        而 addSignature 以 returntype 为方法名 ⇒ 预注册后接口即含该无参方法，MVEL 可解析。
                ensureCoreEsbBeans();
                EsbFactory.getEsbContext();
                verifyCoreEsbBeans();
                init = true;
            }

        } catch (Throwable e) {
            // ★ 2026-09-15 健壮性修复(P0): 原仅 catch(Exception) —— 类解析失败抛的是
            //   NoClassDefFoundError 这类 Error，会逃逸出 initBus 并冒泡到业务调用栈
            //   （EsbUtil.parExpression → 业务流程），使 ESB 首次 par() 直接失败。
            //   此处必须吞掉并记录，避免单个 bean 的类解析问题演变为全局 ESB 不可用。
            logger.warn("[EsbFactory] initBus 失败(已降级, 后续 par 将重试): "
                + e.getClass().getSimpleName() + ": " + e.getMessage());
            e.printStackTrace();
        }

    }

    /**
     * 预注册 ESB 核心表达式 bean（当前仅 GetJDSClient/JDSC）。
     *
     * <p>必须在 {@link #getEsbContext()} 首次调用之前执行 —— 否则生成的接口里不会有对应方法。</p>
     * <p>失败不抛出：ESB 降级为"缺该方法"，不能因此让整个 ESB 初始化失败。</p>
     */
    private static void ensureCoreEsbBeans() {
        try {
            Object bean = EsbBeanFactory.getInstance().registerService(GetJDSClient.class);
            // 说明：registerService 的返回值只表示"能否按默认查找命中"，**不等价于入表结果**
            //   —— 实测该调用常返回 null，但 bean 已写入 EsbBeanFactory（idMap / expressionTempBeanList），
            //      接口随即生成出 GetJDSClient()。故此处不作为失败判据，
            //      真实判据见 verifyCoreEsbBeans()（接口生成后是否含该方法）。
            logger.info("[EsbFactory] 预注册 ESB bean: GetJDSClient/JDSC（默认查找命中="
                    + (bean != null) + "，最终以接口校验为准）");
        } catch (Throwable t) {
            logger.warn("[EsbFactory] 预注册 ESB bean 异常(已忽略): "
                    + t.getClass().getSimpleName() + ": " + t.getMessage());
        }

        // ★ 2026-11-02（T-M1-05 / 方案 A）：预注册 skillsEngine/DataEngine。
        //   背景：本部署 ooder.esb.manual-register=true 且 ooder.path 为空 ⇒ ESB 自动扫描关闭；
        //   ensureCoreEsbBeans 只补了 JDSC，导致 CtWorkflowClientServiceImpl.initEngines 的
        //   EsbUtil.parExpression("$skillsEngine", DataEngine.class) 失败（CGLIB/MVEL:
        //   could not access: $skillsEngine）⇒ StudioBpmClientProvider 建不出客户端 ⇒
        //   新流程定义无法注册到 BPM、newProcess 报 "can't found the Process Definition"。
        //   必须在 getEsbContext() 首次生成接口前注册，否则接口缓存后不再补方法。
        try {
            Class<?> dataEngineCls = Class.forName("net.ooder.domain.bpm.bean.DataEngine");
            Object bean = EsbBeanFactory.getInstance().registerService(dataEngineCls);
            logger.info("[EsbFactory] 预注册 ESB bean: DataEngine/skillsEngine（默认查找命中="
                    + (bean != null) + "，最终以接口校验为准）");
        } catch (Throwable t) {
            logger.warn("[EsbFactory] 预注册 skillsEngine 异常(已忽略): "
                    + t.getClass().getSimpleName() + ": " + t.getMessage());
        }

        try {
            Class<?> fileEngineCls = Class.forName("net.ooder.domain.bpm.bean.FileEngine");
            Object bean = EsbBeanFactory.getInstance().registerService(fileEngineCls);
            logger.info("[EsbFactory] 预注册 ESB bean: FileEngine/vfsFileEngine（默认查找命中="
                    + (bean != null) + "，最终以接口校验为准）");
        } catch (Throwable t) {
            logger.warn("[EsbFactory] 预注册 vfsFileEngine 异常(已忽略): "
                    + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    /**
     * 校验 ESB context root 接口是否已包含 GetJDSClient/JDSC —— 预注册的**真实成功判据**。
     */
    private static void verifyCoreEsbBeans() {
        try {
            if (getESBMethod("JDSC") != null) {
                logger.info("[EsbFactory] ESB context 已含 GetJDSClient/JDSC 方法 ✓（系统级 JDSClient 可用）");
            } else {
                logger.warn("[EsbFactory] ESB context 缺少 GetJDSClient/JDSC 方法 —— "
                        + "系统级 WorkflowClientService 可能不可用（财务流程启动会失败）");
            }
            if (getESBMethod("skillsEngine") != null) {
                logger.info("[EsbFactory] ESB context 已含 skillsEngine/DataEngine 方法 ✓（BPM 数据引擎可用）");
            } else {
                logger.warn("[EsbFactory] ESB context 缺少 skillsEngine/DataEngine 方法 —— "
                        + "CtWorkflowClientServiceImpl 可能初始化失败");
            }
            if (getESBMethod("vfsFileEngine") != null) {
                logger.info("[EsbFactory] ESB context 已含 vfsFileEngine/FileEngine 方法 ✓（BPM 文件引擎可用）");
            } else {
                logger.warn("[EsbFactory] ESB context 缺少 vfsFileEngine/FileEngine 方法 —— "
                        + "CtWorkflowClientServiceImpl 可能初始化失败");
            }
        } catch (Throwable t) {
            logger.warn("[EsbFactory] ESB context 校验异常(已忽略): " + t);
        }
    }

    public synchronized static void reload() {
        creatStaticBean(true);
    }

    /***
     * get the context root
     * @param load whether reload the context.if true reload it
     * @return the context map
     */
    public static Map<String, Object> getContextRoot(boolean load) {
        Map<String, Object> contextRoot = new HashMap<String, Object>();

        EsbBeanFactory factory = EsbBeanFactory.getInstance();
        List expressionList = factory.loadAllServiceBean();
        for (int i = 0; i < expressionList.size(); i++) {
            if (!(expressionList.get(i) instanceof ExpressionTempBean)) {
                continue;
            }
            ExpressionTempBean bean = (ExpressionTempBean) expressionList.get(i);
            if (load || (bean.getDataType() != null && bean.getDataType().equals(ContextType.Action))) {
                String id = bean.getId();
                contextRoot.put(EsbKey + id, null);
                contextRoot.put(id, null);
            }
            // contextRoot.put(bean.getId(), null);
        }

        return contextRoot;
    }


    static Object eval(String expression) {
        return MVEL.eval(expression, creatStaticBean(false));
    }

    public static Object par(String expression) {
        return par(expression, Object.class);
    }


    public static Method getESBMethod(Class clazz) {
        ExpressionTempBean bean = EsbBeanFactory.getInstance().getDefaultServiceBean(clazz);
        if (bean != null) {
            return getESBMethod(bean.getId());
        }
        return null;
    }

    public static Method getESBMethod(String expression) {
        if (expression != null) {
            if (!expression.startsWith(EsbKey)) {
                expression = EsbKey + expression;
            }
            Method[] methods = getEsbContext().getDeclaredMethods();
            for (Method method : methods) {
                if (method.getName().equals("get" + expression)) {
                    return method;
                }
            }
        }
        return null;
    }


    public static <T> T par(Class<T> clazz) {

        T object = null;
        ExpressionTempBean bean = EsbBeanFactory.getInstance().getDefaultServiceBean(clazz);
        if (bean == null) {
            bean = EsbBeanFactory.getInstance().registerService(clazz);
        }

        if (bean != null) {
            String expression = EsbBeanFactory.getInstance().getDefaultServiceBean(clazz).getId();
            object = par(EsbKey + expression, clazz);
        }

        return object;
    }

    public static class EMacro implements Macro {
        public ServiceBean bean;

        public EMacro(ServiceBean bean) {
            this.bean = bean;
        }

        @Override
        public String doMacro() {
            return bean.getExpression();
        }
    }

    public static <T> T par(String expression, Class<T> clazz) {
        T obj = null;
        if (!init) {
            initBus();
        }

        if (expression != null && expression.startsWith(EsbKey)) {
            ExpressionTempBean bean = (ExpressionTempBean) EsbBeanFactory.getInstance().getEsbBeanById(expression);
            if (bean != null && bean.getDataType() != null) {
                obj = getContextRootById(expression, clazz);
            } else {
                obj = par(expression, ActionContext.getContext().getContextMap(), clazz);
            }

        } else {
            obj = par(expression, ActionContext.getContext().getContextMap(), clazz);
        }
        return obj;
    }

    public static <T> T par(String expression, Map context, Class<T> clazz) {
        if (!init) {
            initBus();
        }
        T o = par(expression, context, getContext(), clazz);
        return o;

    }

    private static Object getContextRootById(String objId) {
        return getContextRootById(objId, Object.class);
    }


    static JDSClientService getCurrJDSClient() {
        JDSClientService client = JDSActionContext.getActionContext().Par(JDSClientService.class);
        if (client == null) {
            JDSContext context = JDSActionContext.getActionContext();
            JDSSessionFactory factory = new JDSSessionFactory(context);
            ConfigCode configCode = JDSActionContext.getActionContext().getConfigCode();
            String sessionId = JDSActionContext.getActionContext().getSessionId();
            try {
                client = factory.getClientService(configCode);
            } catch (Exception e) {

            }

            if (client == null && sessionId != null) {
                try {
                    client = factory.getJDSClientBySessionId(sessionId, configCode);
                } catch (JDSException e) {
                }
            }
        }

        return client;
    }

    private static Object runExpression(ExpressionTempBean bean) {
        Class clazz = null;
        try {
            clazz = ClassUtility.loadClass(bean.getClazz());
        } catch (ClassNotFoundException e) {
            //  e.printStackTrace();
        }

        if (clazz == null) {
            clazz = (Class) JDSExpressionParserManager.getExpressionTypeMap().get(bean.getId());
            if (clazz != null) {
                try {
                    clazz = ClassUtility.loadClass(clazz.getName());
                } catch (ClassNotFoundException e) {
                    e.printStackTrace();
                }
            }
        } else {
            JDSExpressionParserManager.getExpressionTypeMap().put(bean.getId(), clazz);
        }


        Function function = (Function) JDSExpressionParserManager.getName2functionMap().get(bean.getReturntype());
        Object returnObject = null;
        String expression = bean.getExpressionArr();
        List<char[]> params = null;
        if (expression != null) {
            params = ParseTools.parseMethodOrConstructor(expression.toCharArray());
        }

        if (function != null && clazz != null) {
            try {
                Stack stack = new Stack();
                for (int k = 0; k < params.size(); k++) {
                    String param = new String(params.get(k));
                    stack.push(par(param));
                }
                function.run(stack);
                if (stack.size() > 0) {
                    returnObject = stack.pop();
                }

            } catch (Throwable e) {
                logger.error("ParseExpressionException:", e);
                e.printStackTrace();
            }

        }
        // ★ 2026-10-25（B/C 分层）：bean 定义迁到 B 接口后，实现类可能不在 ESB 的
        //   function 注册表里（表达式按类简单名解析）⇒ 按注解 clazz 直接反射无参构造。
        //   顺序仍是 function 优先，零行为变化；仅补“定义/实现分离”这一条新路径。
        if (returnObject == null && function == null && clazz != null) {
            try {
                returnObject = clazz.getDeclaredConstructor().newInstance();
            } catch (Throwable ignore) {
                // 无无参构造/非具体类：保持原返回 null 的语义
            }
        }
        return returnObject;
    }

    private static <T> T getContextRootById(String objId, Class<T> clazz) {
        ExpressionTempBean bean = (ExpressionTempBean) EsbBeanFactory.getInstance().getEsbBeanById(objId);
        T o = null;
        if (bean != null && bean.getDataType() != null) {
            switch (bean.getDataType()) {
                case Action:
                    o = (T) runExpression(bean);
                    if (o == null) {
                        o = par(bean.getExpressionArr(), clazz);
                    }
                    break;
                case Context:
                    if (ActionContext.getContext().get(bean.getId()) == null) {
                        o = (T) runExpression(bean);
                        if (o == null) {
                            o = par(bean.getExpressionArr(), clazz);
                        }

                        ActionContext.getContext().put(bean.getId(), o);
                    }
                    o = (T) ActionContext.getContext().get(bean.getId());
                    break;
                case Static:
                    Map root = (Map) EsbFactory.getDefauleRoot();
                    if (!root.containsKey(EsbKey + bean.getId()) || root.get(EsbKey + bean.getId()) == null) {
                        o = (T) runExpression(bean);
                        if (o == null) {
                            o = par(bean.getExpressionArr(), clazz);
                        }

                        if (o != null) {
                            root.put(EsbKey + bean.getId(), o);
                        }
                    }
                    o = (T) root.get(EsbKey + bean.getId());
                    break;
                case Session:
                    if (ActionContext.getContext().getSession().get(bean.getId()) == null) {
                        o = (T) runExpression(bean);
                        if (o == null) {
                            o = par(bean.getExpressionArr(), clazz);
                        }

                        ActionContext.getContext().getSession().put(bean.getId(), o);
                    }
                    o = (T) ActionContext.getContext().getSession().get(bean.getId());
                    break;
                case Server:
                    String serverUrl = bean.getServerUrl();
                    // ★ 集群归一(E2): 注册中心按 beanId 分路解析动态地址（数据源=E1 派生桥的在线节点）。
                    //   位于 bean 静态 serverUrl 之后、全局兜底之前——bean 自带地址优先，
                    //   注册表命中则替代此前"全局 user.serverUrl 打穿三路"的行为；未命中回退既有逻辑。
                    if (serverUrl == null || serverUrl.equals("")) {
                        String resolved = net.ooder.cluster.registry.ServiceAddressRegistry.resolve(bean.getId());
                        if (resolved != null && !resolved.isEmpty()) {
                            serverUrl = resolved;
                        }
                    }
                    if (serverUrl == null || serverUrl.equals("")) {
                        serverUrl = JDSConfig.getValue(bean.getId() + "." + "serverUrl");
                    }
                    if (serverUrl == null || serverUrl.equals("")) {
                        serverUrl = JDSConfig.getValue("user.serverUrl");
                    }
                    logger.debug("[EsbFactory] Server bean: id=" + bean.getId() + ", clazz=" + bean.getClazz() + ", serverUrl=" + serverUrl + ", tokenType=" + bean.getTokenType());
                    if (serverUrl != null && !serverUrl.equals("")) {
                        try {
                            switch (bean.getTokenType()) {
                                case user:
                                    RemoteClientFunction function = new RemoteClientFunction(getCurrJDSClient(), bean.getClazz(), serverUrl);
                                    o = (T) function.perform();
                                    break;
                                case admin:
                                    RemoteAdminFunction adminFunction = new RemoteAdminFunction(bean.getClazz(), serverUrl);
                                    o = (T) adminFunction.perform();
                                    break;
                                case guest:
                                    RemoteFunction gustfunction = new RemoteFunction(bean.getClazz(), serverUrl);
                                    o = (T) gustfunction.perform();
                                    break;
                                default:
                                    RemoteFunction defaultFunction = new RemoteFunction(bean.getClazz(), serverUrl);
                                    o = (T) defaultFunction.perform();
                                    break;
                            }

                        } catch (ParseException e) {
                            e.printStackTrace();
                        }
                    } else {
                        o = (T) runExpression(bean);
                        if (o == null) {
                            o = par(bean.getExpressionArr(), clazz);
                        }

                    }
                    break;
                default:
                    try {
                        throw new JDSException("service key :" + objId + " not found! place check esbConfig.", JDSException.ESBERROR);
                    } catch (JDSException e) {
                        e.printStackTrace();
                    }
                    break;

            }


        } else {
            try {
                throw new JDSException("service key :" + objId + " not found! place check esbConfig.", JDSException.ESBERROR);
            } catch (JDSException e) {
                e.printStackTrace();
            }
        }
        return o;

    }

    public static Class guessType(String expression) {
        return guessType(expression, null, null);
    }

    public static Class guessType(String expression, Map context, Object obj) {
        Class type = findClass(expression);
        if (type == null) {
            if (obj == null) {
                obj = creatStaticBean(true);
            } else {
                if (!(obj instanceof StaticBean)) {
                    obj = Mixin.createBean(new Object[]{obj, creatStaticBean(true)});
                }
            }
            ExpressionCompiler compiler = new ExpressionCompiler(expression, getParserContext());
            type = compiler.getReturnType();
        }


        return type;
    }

    public static ParserContext getParserContext() {
        ParserContext context = (ParserContext) JDSActionContext.getActionContext().getContext().get("ParserContext");
        if (context == null) {
            context = new ParserContext();
            List<? extends ServiceBean> serviceBeans = EsbBeanFactory.getInstance().getServiceBeanByFlowType(EsbFlowType.function);
            for (ServiceBean serviceBean : serviceBeans) {
                try {
                    Class clazz = ClassUtility.loadClass(serviceBean.getClazz());
                    Method[] methods = clazz.getDeclaredMethods();
                    for (Method method : methods) {
                        if (Modifier.isStatic(method.getModifiers())) {
                            context.addImport(method.getName().toLowerCase(), new MethodStub(method));
                        }

                    }
                } catch (ClassNotFoundException e) {
                    e.printStackTrace();
                }
            }
            for (Class clazz : JSONClass) {
                context.addImport(clazz.getSimpleName(), clazz);
            }
            context.addImport("Math", Math.class);
            Map<String, Interceptor> interceptors = new HashMap<String, Interceptor>();
            interceptors.put("Debug", new DebugInterceptor());
            context.setInterceptors(interceptors);
            JDSActionContext.getActionContext().getContext().put("ParserContext", context);
        }

        return context;
    }

    public static String macrosExpression(String expression, Set<String> contextKeySet) {
        if (contextKeySet == null) {
            contextKeySet = new HashSet<>();
        }
        Map<String, Macro> myMacros = new HashMap<String, Macro>();
        List<? extends ServiceBean> beans = EsbBeanFactory.getInstance().getServiceBeanByFlowType(EsbFlowType.localAction);
        for (ServiceBean serviceBean : beans) {
            myMacros.put("$" + serviceBean.getId(), new EMacro(serviceBean));
        }
        Set<String> actionKeySet = JDSActionContext.getActionContext().getContext().keySet();
        for (String contextKey : actionKeySet) {
            myMacros.put(contextKey, new CTXMacro(contextKey));
        }

        for (String contextKey : contextKeySet) {
            myMacros.put(contextKey, new CustomMacro(contextKey));
        }
        MacroProcessor macroProcessor = new MacroProcessor();
        macroProcessor.setMacros(myMacros);
        String parsedExpression = macroProcessor.parse(expression);
        return parsedExpression;
    }

    /**
     * 动态生成 serviceBean
     *
     * @param expression 表达式，Mvel 表达式。如 GetClientService("net.ooder.iot.api.AdminAPI","http://service.tujiasmart.com:82")
     * @param context    上下文
     * @param source     未知.
     * @return
     */
    public static <T> T par(String expression, Map context, Object source, Class<T> clazz) {
        if (clazz != null && (clazz.equals(boolean.class) || clazz.equals(Boolean.class))) {
            if (expression != null) {
                if (expression.equals("yes") || expression.equals("true")) {
                    return (T) Boolean.valueOf(true);
                } else if (expression.equals("no") || expression.equals("false")) {
                    return (T) Boolean.valueOf(false);
                }
            }
        }

        T o = null;
        StaticBean root = creatStaticBean(false);
        root.setSource(source);
        if (context == null || context.isEmpty()) {
            context = new HashMap();
        }


        String parsedExpression = macrosExpression(expression, null);
        final ParserContext ctx = getParserContext();
        ExpressionCompiler compiler = new ExpressionCompiler(parsedExpression, ctx);
        Serializable s = compiler.compile();
        if (clazz == null) {
            clazz = (Class<T>) Object.class;
        }

        try {
            o = MVEL.executeExpression(s, root, context, clazz);
        } catch (Throwable thrown) {
            throw thrown;
        }

        if (o != null) {
            try {
                Field[] fields = o.getClass().getDeclaredFields();
                for (Field field : fields) {
                    EsbObj param = field.getAnnotation(EsbObj.class);
                    if (param != null) {
                        String expressionStr = param.id();
                        if (expressionStr == null || expressionStr.equals("")) {
                            if (EsbBeanFactory.getInstance().getDefaultServiceBean(field.getType()) != null) {
                                expressionStr = EsbBeanFactory.getInstance().getDefaultServiceBean(field.getType()).getId();
                            }
                        }
                        Object object = par(EsbKey + expressionStr, field.getType());
                        field.set(o, object);
                    }

                    Autowired autowired = field.getAnnotation(Autowired.class);
                    if (param != null) {
                        String expressionStr = param.id();
                        if (expressionStr == null || expressionStr.equals("")) {
                            if (EsbBeanFactory.getInstance().getDefaultServiceBean(field.getType()) != null) {
                                expressionStr = EsbBeanFactory.getInstance().getDefaultServiceBean(field.getType()).getId();
                            }
                        }
                        Object object = par(EsbKey + expressionStr, field.getType());
                        field.set(o, object);
                    }

                    EsbRequest request = field.getAnnotation(EsbRequest.class);
                    if (request != null && field.getType().equals(String.class)) {
                        String expressionStr = request.expressionArr();
                        if (expressionStr != null && !expressionStr.equals("")) {
                            Object object = par(EsbKey + expressionStr, field.getType());
                            field.set(o, object);
                        } else {
                            Object object = JDSActionContext.getActionContext().getParams(field.getName());
                            field.set(o, object);
                        }
                    }
                }
            } catch (IllegalAccessException e) {
                e.printStackTrace();
            }

        }

        return o;

    }


    static void loadStaticAllData(boolean reload) throws
            InstantiationException, IllegalAccessException, ClassNotFoundException {
        JDSExpressionParserManager.loadStaticAllData(reload);

    }


    @SuppressWarnings("unchecked")
    public synchronized static StaticBean creatStaticBean(boolean reload) {

        if (esbContext == null || reload) {
            Class iface = EsbFactory.getEsbContext();
            MethodInterceptor staticMethodInterceptor = new MethodInterceptor() {
                public Object intercept(Object obj, /*proxyObject*/
                                        Method method, /*proxyMethod*/
                                        Object[] objects, /*proxyMethodParams*/
                                        MethodProxy proxy /*somethingOther?*/) {

                    String name = method.getName();
                    Object returnObject = null;
                    final Map<String, Function> nameMap = JDSExpressionParserManager.getName2functionMap();

                    if (name.equals("setSource")) {
                        if (objects != null && objects.length == 1) {
                            JDSActionContext.getActionContext().getContext().put(ESBMVELSOURCE, objects[0]);
                        }
                    } else if (name.equals("getSource")) {
                        returnObject = JDSActionContext.getActionContext().getContext().get(ESBMVELSOURCE);
                    } else if (nameMap.containsKey(name)) {
                        if ((objects == null || objects.length == 0) && name.startsWith("$")) {
                            returnObject = getContextRootById(name);
                        } else {
                            Function function = nameMap.get(name);
                            Stack stack = new Stack();
                            // put the proxy method parameter to stack
                            for (int k = 0; k < objects.length; k++) {
                                stack.push(objects[k]);
                            }
                            try {
                                function.run(stack);
                                returnObject = stack.pop();
                            } catch (Throwable e) {
                                logger.error("ParseExpressionException:", e);
                                e.printStackTrace();
                            }

                        }
                    } else if (name.equals("ctx")) {
                        return JDSActionContext.getActionContext().getContext();
                    }

                    return returnObject;
                }
            };

            esbContext = Enhancer.create(
                    Object.class/*superClass*/,
                    new Class[]{iface, StaticBean.class} /* interface to implement */,
                    staticMethodInterceptor/*callbackMethod to proxy real call*/
            );
        }
        return (StaticBean) esbContext;
    }

    private static synchronized Class findClass(String expression) {
        if (expression.startsWith(EsbKey)) {
            expression = expression.substring(1);
        }
        Class clazz = (Class) JDSExpressionParserManager.getExpressionTypeMap().get(expression);
        if (clazz == null) {
            Object obj = null;
            try {
                obj = MVEL.eval(expression);
                clazz = obj.getClass();
            } catch (Exception e) {
                clazz = Object.class;
            }
        }

        return clazz;
    }


    private static synchronized void addSignature(InterfaceMaker im, ExpressionTempBean bean) {
        Class clazz = (Class) JDSExpressionParserManager.getExpressionTypeMap().get(bean.getId());

        Function function = (Function) JDSExpressionParserManager.getName2functionMap().get(bean.getReturntype());

        if (clazz != null && function != null) {

            Signature sig = null;
            List<char[]> params = null;
            String expression = bean.getExpressionArr();
            if (expression != null) {
                params = ParseTools.parseMethodOrConstructor(expression.toCharArray());
            }

            Class[] classs = new Class[function.getNumberOfParameters()];
            if (params == null || function.getNumberOfParameters() < params.size()) {
                logger.warn("[" + bean.getId() + "=" + bean.getExpressionArr() + "] in " + function.getClass() + " NumberOfParameters=" + function.getNumberOfParameters());
                return;
            }

            Type retuntype = TypeUtils.getType(clazz.getName());
            try {
                for (int k = 0; k < params.size(); k++) {
                    String param = new String(params.get(k));
                    if (param.indexOf("(") > -1) {
                        classs[k] = findClass(new String(ParseTools.subset(param.toCharArray(), 0, ArrayTools.findFirst('(', 0, param.length(), param.toCharArray()))));
                    } else {
                        classs[k] = findClass(param);
                    }
                }
            } catch (Exception e) {
                logger.warn("[" + bean.getId() + "=" + bean.getExpressionArr() + "]" + e.getMessage());
            }

            if (function.getNumberOfParameters() > params.size()) {
                logger.warn("[" + bean.getId() + "=" + bean.getExpressionArr() + "]" + " NumberOfParameters=" + function.getNumberOfParameters());
                for (int k = params.size(); k < function.getNumberOfParameters(); k++) {
                    classs[k] = Object.class;
                }
            }

            Type[] argumentTypes = TypeUtils.getTypes(classs);
            if (retuntype != null) {

                if (bean.getReturntype() == null || bean.getReturntype().equals("")) {
                    bean.setReturntype(bean.getId());
                }
                sig = new Signature(bean.getReturntype().trim(), retuntype, argumentTypes);

                if (!signatureMap.containsValue(sig)) {
                    im.add(sig, null);
                    signatureMap.put(bean.getReturntype(), sig);
                }
                if (!bean.getId().contains(".")) {
                    Type[] nullargumentTypes = new Type[0];

                    Signature getSig = new Signature("get" + EsbKey + bean.getId(), retuntype, nullargumentTypes);
                    if (!signatureMap.containsValue(getSig)) {
                        im.add(getSig, null);
                        signatureMap.put("get" + EsbKey + bean.getId(), getSig);
                    }

                    Signature $sig = new Signature(EsbKey + bean.getId(), retuntype, nullargumentTypes);
                    if (!signatureMap.containsValue($sig)) {
                        im.add($sig, null);
                        signatureMap.put(EsbKey + bean.getId(), getSig);
                    }
                }
            }
        }
    }


    public static synchronized Class getEsbContext() {

        if (contextClass == null) {
            ContextType[] skipType = new ContextType[]{ContextType.Server, ContextType.Command, ContextType.Function};
            InterfaceMaker im = new InterfaceMaker();
            EsbBeanFactory esbfactory = EsbBeanFactory.getInstance();
            List<? extends ServiceBean> expressionList = esbfactory.loadAllServiceBean();
            for (int i = 0; i < expressionList.size(); i++) {
                if ((expressionList.get(i) instanceof ExpressionTempBean)) {
                    ExpressionTempBean bean = (ExpressionTempBean) expressionList.get(i);
                    if (bean != null && !Arrays.asList(skipType).contains(bean.getDataType())) {
                        addSignature(im, bean);
                    }
                }
            }
            im.setClassLoader(Thread.currentThread().getContextClassLoader());
            contextClass = im.create();
        }

        return contextClass;
    }

    static synchronized Object getContext() {
        ActionContext ctx = ActionContext.getContext();
        Object esbContext = ctx.get("EsbContext");
        if (esbContext == null) {
            esbContext = EsbFactory.creatStaticBean(false);
            ctx.put("EsbContext", esbContext);
        }
        return esbContext;

    }

    /****
     * @return
     */
    public static Object getDefauleRoot() {
        return CacheManagerFactory.createCache(JDSConstants.ORGCONFIG_KEY, ESBConstants.staticName);
    }

}
