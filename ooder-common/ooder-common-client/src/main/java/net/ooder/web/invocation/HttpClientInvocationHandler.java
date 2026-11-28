/**
 * $RCSfile: HttpClientInvocationHandler.java,v $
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
package net.ooder.web.invocation;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.alibaba.fastjson2.JSONWriter;
import com.alibaba.fastjson2.PropertyNamingStrategy;
import com.alibaba.fastjson2.writer.ObjectWriterProvider;
import javassist.CtClass;
import javassist.CtMethod;
import javassist.Modifier;
import javassist.bytecode.CodeAttribute;
import javassist.bytecode.LocalVariableAttribute;
import javassist.bytecode.MethodInfo;
import net.ooder.cluster.ClusterMananerFactory;
import net.ooder.common.ConfigCode;
import net.ooder.common.JDSConstants;
import net.ooder.common.JDSException;
import net.ooder.common.logging.Log;
import net.ooder.common.logging.LogFactory;
import net.ooder.config.ListResultModel;
import net.ooder.config.ResultModel;
import net.ooder.context.JDSActionContext;
import net.ooder.context.JDSContext;
import net.ooder.server.JDSClientService;
import net.ooder.server.JDSServer;
import net.ooder.web.*;
import net.ooder.web.util.JSONGenUtil;
import net.ooder.web.util.PageUtil;
import net.sf.cglib.proxy.InvocationHandler;
import org.apache.http.client.fluent.Async;
import org.apache.http.client.fluent.Form;
import org.apache.http.client.fluent.Request;
import org.apache.http.entity.ContentType;
import org.apache.http.entity.mime.HttpMultipartMode;
import org.apache.http.entity.mime.MultipartEntityBuilder;
import org.apache.http.entity.mime.content.InputStreamBody;
import org.apache.http.util.CharsetUtils;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.multipart.MultipartFile;

import java.lang.reflect.Method;
import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

public class HttpClientInvocationHandler implements InvocationHandler {

    public final static String serverUrlKey = "ServerUrl";
    public final static String jdstime = "jdstime";

    private static final ObjectWriterProvider snakeCaseProvider = new ObjectWriterProvider(PropertyNamingStrategy.SnakeCase);
    private static final JSONWriter.Context snakeCaseContext = new JSONWriter.Context(snakeCaseProvider);

    private JDSClientService clientService;
    private String serverKey;
    private CtClass ctClass;

    private static final Log logger = LogFactory.getLog(JDSConstants.CONFIG_KEY, HttpClientInvocationHandler.class);

    public HttpClientInvocationHandler(JDSClientService clientService, CtClass ctClass, String serverKey) throws JDSException {
        if (clientService == null || clientService.getConnectInfo() == null) {
            throw new JDSException("not login error,place login!");
        }
        if (serverKey == null) {
            throw new JDSException("serverUlr  err:");
        }
        this.clientService = clientService;
        this.serverKey = serverKey;
        this.ctClass = ctClass;
    }

    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        if (clientService == null || clientService.getConnectInfo() == null) {
            throw new JDSException("session失效,请重新登录！", JDSException.NOTLOGINEDERROR);
        }

        Request request = null;
        JDSContext jdcontext = JDSActionContext.getActionContext();
        Map context = jdcontext != null ? jdcontext.getContext() : new java.util.HashMap();
        String requestJson = "";
        String serverUrl = serverKey;
        String sessionId = jdcontext != null ? jdcontext.getSessionId() : "";
        if (clientService != null && clientService.getSessionHandle() != null) {
            sessionId = clientService.getSessionHandle().getSessionID();
        }


        if (!serverKey.startsWith("http://") && JDSServer.getInstance().getClusterClient().getServerNodeById(serverKey) != null) {
            serverUrl = ClusterMananerFactory.getClusterManager(ConfigCode.fromType(serverKey)).getSubServer(sessionId, ConfigCode.fromType(serverKey)).getUrl();
        }
        // 更新用户权限信息

        if (context.get(serverUrlKey) != null && !context.get(serverUrlKey).equals("")) {
            serverUrl = (String) context.get(serverUrlKey);
        }

        // ★ 2026-09-15 修复(Connection pool shut down): 显式绑定自有连接池的 Executor ——
        //   fluent-hc 的 Executor 共享 static final CONNMGR，一旦被 close 便永久 shutdown 且
        //   无法反射替换，导致后续所有 ESB 远程调用持续失败（newProcess/routeTo/...）。
        //   改用 EsbHttpClients 的独立池（支持关闭自愈）后，不再受全局池状态影响。
        Async async = Async.newInstance()
                .use(org.apache.http.client.fluent.Executor.newInstance(EsbHttpClients.get()))
                .use(RemoteConnectionManager.getConntctionService(serverUrl));
        RequestMappingBean mapping = APIConfigFactory.getInstance().getMapping(method, ctClass);
        String url = serverUrl + mapping.getFristUrl();

        if (!url.contains("?")) {
            url = url + "?" + JDSContext.JSESSIONID + "=" + sessionId;
        } else {
            url = url + "&" + JDSContext.JSESSIONID + "=" + sessionId;
        }

        String userId = clientService.getConnectInfo().getUserID();
        String syscode = clientService.getSystemCode();
        url = url + "&" + JDSContext.SYSCODE + "=" + syscode + "&" + JDSContext.JDSUSERID + "=" + userId + "&" + jdstime + "=" + System.currentTimeMillis();

        CtMethod[] cms = ctClass.getDeclaredMethods(method.getName());
        CtMethod cm = null;
        for (CtMethod ccm : cms) {
            if (ccm.getParameterTypes().length == method.getParameterTypes().length) {
                cm = ccm;
            }
        }

        MethodInfo methodInfo = cm.getMethodInfo();
        CodeAttribute codeAttribute = methodInfo.getCodeAttribute();
        // ★ 修复 NPE：CGLIB 代理类无调试信息时 LocalVariableAttribute 为 null，
        //   attr.tableLength() 会抛 NullPointerException（客户端冷启动缓存未命中时触发）
        LocalVariableAttribute attr = codeAttribute != null
            ? (LocalVariableAttribute) codeAttribute.getAttribute(LocalVariableAttribute.tag)
            : null;

        String[] paramNames = new String[cm.getParameterTypes().length];
        if (attr != null) {
            TreeMap<Integer, String> sortMap = new TreeMap<Integer, String>();
            for (int i = 0; i < attr.tableLength(); i++) {
                sortMap.put(attr.index(i), attr.variableName(i));
                int pos = Modifier.isStatic(cm.getModifiers()) ? 0 : 1;
                paramNames = Arrays.copyOfRange(sortMap.values().toArray(new String[0]), pos, paramNames.length + pos);
            }
        } else {
            // ★ 2026-08-22 修复: CGLIB 代理类无 LocalVariableTable 时 attr==null,
            //   paramNames 保持全 null → 后续 form.add(null, ...) 抛 "Name may not be null"。
            //   修复顺序(由可靠到兜底):
            //   1. 接口方法反射参数名(MethodParameters — 编译时 -parameters 生成, ooder 各模块已配置)
            //   2. @MethodChinaName.returnStr 的 $R('paramName')
            //   3. argN 兜底
            boolean annotatedResolved = false;
            try {
                // 1. 接口方法反射参数名 (最可靠, 服务端 @RequestParam 按此名接收)
                try {
                    Class<?> iface = Class.forName(ctClass.getName());
                    for (Method ifaceMethod : iface.getDeclaredMethods()) {
                        if (ifaceMethod.getName().equals(method.getName())
                                && ifaceMethod.getParameterCount() == paramNames.length) {
                            java.lang.reflect.Parameter[] ps = ifaceMethod.getParameters();
                            boolean allNamed = true;
                            for (int i = 0; i < ps.length; i++) {
                                if (ps[i].isNamePresent()) {
                                    paramNames[i] = ps[i].getName();
                                } else {
                                    allNamed = false;
                                }
                            }
                            if (allNamed) {
                                annotatedResolved = true;
                                break;
                            }
                        }
                    }
                } catch (Exception e) {
                    logger.debug("接口参数名反射解析失败: " + e.getMessage());
                }
                // 2. 注解参数名 (接口无调试信息时兜底)
                if (!annotatedResolved) {
                    net.ooder.annotation.MethodChinaName chinaName = null;
                    try {
                        chinaName = method.getAnnotation(net.ooder.annotation.MethodChinaName.class);
                    } catch (Exception ignored) {
                    }
                    if (chinaName == null) {
                        try {
                            Object ann = cm.getAnnotation(net.ooder.annotation.MethodChinaName.class);
                            if (ann != null) {
                                chinaName = (net.ooder.annotation.MethodChinaName) ann;
                            }
                        } catch (Exception ignored) {
                        }
                    }
                    if (chinaName != null && chinaName.returnStr() != null && !chinaName.returnStr().isEmpty()) {
                        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("\\$R\\('([^']+)'\\)").matcher(chinaName.returnStr());
                        int i = 0;
                        while (matcher.find() && i < paramNames.length) {
                            paramNames[i++] = matcher.group(1);
                        }
                        annotatedResolved = true;
                    }
                }
                // 3. argN 兜底
                for (int i = 0; i < paramNames.length; i++) {
                    if (paramNames[i] == null) {
                        paramNames[i] = "arg" + i;
                        logger.warn("[HttpClientInvocationHandler] 参数名缺失, 回退arg" + i + " (method=" + method.getName() + ")");
                    }
                }
            } catch (Exception e) {
                for (int i = 0; i < paramNames.length; i++) {
                    if (paramNames[i] == null) {
                        paramNames[i] = "arg" + i;
                    }
                }
            }
        }

        if (ListResultModel.class.isAssignableFrom(method.getReturnType())) {
            url = PageUtil.appUrlParams(url, paramNames);
        }


        if (args.length == 0) {
            logger.info(url + " {args  0 }");
            request = Request.Post(url);

        } else if (args.length == 1) {
            Object[][] annotations = cm.getParameterAnnotations();
            Object[] annotationa = annotations[0];
            Object obj = args[0];
            for (Object annotation : annotationa) {
                if (RequestBody.class.isAssignableFrom(annotation.getClass())) {
                    if (obj != null) {
                        String userData = JSON.toJSONString(obj, snakeCaseContext);
                        requestJson = userData;
                        logger.debug(url + " {args 1 body}");
                        logger.debug(JSON.toJSONString(obj, snakeCaseContext));
                        request = Request.Post(url).bodyString(userData, ContentType.APPLICATION_JSON);
                    } else {
                        logger.warn(paramNames.toString() + " is null");
                        request = Request.Post(url).bodyString("{}", ContentType.APPLICATION_JSON);
                    }

                }

            }
        }
        // 固定参数
        if (request == null) {
            Form form = Form.form();
            Boolean isMulti = false;
            for (int i = 0; i < paramNames.length; i++) {
                if (args[i] instanceof MultipartFile) {
                    isMulti = true;
                }
            }


            if (isMulti) {
                MultipartEntityBuilder reqEntitybuild = MultipartEntityBuilder.create().setMode(HttpMultipartMode.BROWSER_COMPATIBLE).setCharset(CharsetUtils.get("UTF-8"));
                for (int i = 0; i < paramNames.length; i++) {
                    String paramName = paramNames[i];
                    if (args[i] instanceof String || args[i] instanceof Integer || args[i] instanceof Long || args[i].getClass().isEnum()) {
                        reqEntitybuild.addTextBody(paramName, args[i].toString());
                    } else if (args[i] instanceof MultipartFile) {
                        LocalMultipartFile part = (LocalMultipartFile) args[i];
                        InputStreamBody fileStream = new InputStreamBody(part.getInputStream(), paramName);
                        reqEntitybuild.addPart(paramName, fileStream);

                    } else if (args[i].getClass().isAssignableFrom(String[].class)
                            || args[i].getClass().isAssignableFrom(Integer[].class)
                            || args[i].getClass().isAssignableFrom(Long[].class)
                    ) {
                        Object[] array = (Object[]) args[i];
                        for (Object obj : array) {
                            reqEntitybuild.addTextBody(paramName, JSONObject.toJSONString(args[i]));
                        }
                    } else {
                        reqEntitybuild.addTextBody(paramName, JSONObject.toJSONString(args[i]));
                    }

                }
                logger.debug(url + " {args 1 body}");
                request = Request.Post(url).body(reqEntitybuild.build());
            } else {

                for (int i = 0; i < paramNames.length; i++) {
                    String paramName = paramNames[i];
                    String userData = "";
                    if (args[i] != null) {
                        if (args[i] instanceof String || args[i] instanceof Integer || args[i] instanceof Long || args[i].getClass().isEnum()) {
                            userData = args[i].toString();
                            form.add(paramName, userData);
                        } else if (args[i].getClass().isAssignableFrom(String[].class)
                                || args[i].getClass().isAssignableFrom(Integer[].class)
                                || args[i].getClass().isAssignableFrom(Long[].class)
                        ) {
                            Object[] array = (Object[]) args[i];
                            for (Object obj : array) {
                                form.add(paramName, obj.toString());
                            }
                        } else {
                            userData = JSON.toJSONString(args[i], snakeCaseContext);
                            form.add(paramName, userData);
                        }

                    }

                }
                logger.debug(url + " {paramNames " + paramNames.length + "}");
                requestJson = form.build().toString();
                logger.debug(requestJson);
                request = Request.Post(url).bodyForm(form.build(), Charset.forName("utf-8"));

            }
        }

        Class iClass = JSONGenUtil.getInnerReturnType(method);
        ResultModel resultModel = null;
        //start log
        String token = UUID.randomUUID().toString();
        RuntimeLog log = ConnectionLogFactory.getInstance().createLog(token, serverUrl, mapping.getFristUrl(), sessionId);
        log.setStartTime(System.currentTimeMillis());
        log.setRequestJson(requestJson);
        if (ListResultModel.class.isAssignableFrom(method.getReturnType())) {
            Class tClass = JSONGenUtil.getListReturnType(method);
            resultModel = new RemoteListResultModel(url, token, request, tClass, iClass, async);
        } else {
            resultModel = new RemoteResultModel(url, token, request, iClass, async);
        }

        // // 报送客户端IP
        request.setHeader("Proxy-Client-IP", JDSActionContext.getActionContext().getIpAddr());

        return resultModel;

    }


}
