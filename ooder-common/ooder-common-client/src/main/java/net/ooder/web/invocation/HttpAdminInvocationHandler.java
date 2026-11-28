package net.ooder.web.invocation;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.alibaba.fastjson2.PropertyNamingStrategy;
import com.alibaba.fastjson2.JSONWriter;
import com.alibaba.fastjson2.writer.ObjectWriterProvider;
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
import net.ooder.server.JDSServer;
import net.ooder.web.*;
import net.ooder.web.util.JSONGenUtil;
import net.ooder.web.util.PageUtil;
import javassist.CtClass;
import javassist.CtMethod;
import javassist.Modifier;
import javassist.bytecode.CodeAttribute;
import javassist.bytecode.LocalVariableAttribute;
import javassist.bytecode.MethodInfo;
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

/**
 * HttpAdminInvocationHandler 用于处理管理端 HTTP 调用。
 */
public class HttpAdminInvocationHandler implements InvocationHandler {
    private static final Log logger = LogFactory.getLog(JDSConstants.CONFIG_KEY, HttpAdminInvocationHandler.class);

    public final static String serverUrlKey = "ServerUrl";

    public final static String jdstime = "jdstime";

    private String serverKey;
    private CtClass ctClass;

    private final static ObjectWriterProvider snakeCaseProvider = new ObjectWriterProvider(PropertyNamingStrategy.SnakeCase);
    private final static JSONWriter.Context snakeCaseContext = new JSONWriter.Context(snakeCaseProvider);


    public HttpAdminInvocationHandler(CtClass ctClass, String serverKey) throws JDSException {
        this.serverKey = serverKey;
        this.ctClass = ctClass;
    }

    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {

        Request request = null;
        JDSContext jdcontext = JDSActionContext.getActionContext();
        Map context = jdcontext != null ? jdcontext.getContext() : new java.util.HashMap();
        String requestJson = "";
        String serverUrl = serverKey;
        String sessionId = "";
        String userId = "";
        String syscode = "";

        try {
            if (JDSServer.getInstance() != null && JDSServer.getClusterClient() != null
                    && JDSServer.getClusterClient().getUDPClient() != null
                    && JDSServer.getClusterClient().getUDPClient().getUser() != null) {
                String clusterSessionId = JDSServer.getClusterClient().getUDPClient().getUser().getSessionId();
                String clusterUserId = JDSServer.getClusterClient().getUDPClient().getUser().getId();
                if (clusterSessionId != null && !clusterSessionId.isEmpty()) {
                    sessionId = clusterSessionId;
                }
                if (clusterUserId != null && !clusterUserId.isEmpty()) {
                    userId = clusterUserId;
                }
            }
        } catch (Exception e) {
            logger.debug("get session/user from cluster failed: " + e.getMessage());
        }

        if (sessionId.isEmpty() || userId.isEmpty()) {
            try {
                JDSContext actx = JDSActionContext.getActionContext();
                if (actx != null) {
                    if (sessionId.isEmpty()) {
                        String ctxSessionId = actx.getSessionId();
                        if (ctxSessionId != null && !ctxSessionId.isEmpty()) {
                            sessionId = ctxSessionId;
                        }
                    }
                    if (userId.isEmpty()) {
                        Object ctxUserId = actx.getSession() != null ? actx.getSession().get(JDSContext.JDSUSERID) : null;
                        if (ctxUserId != null && !ctxUserId.toString().isEmpty()) {
                            userId = ctxUserId.toString();
                        }
                        if (userId.isEmpty()) {
                            Object paramUserId = actx.getParams(JDSContext.JDSUSERID);
                            if (paramUserId != null && !paramUserId.toString().isEmpty()) {
                                userId = paramUserId.toString();
                            }
                        }
                    }
                }
            } catch (Exception e) {
                logger.debug("get session/user from action context failed: " + e.getMessage());
            }
        }

        if (sessionId.isEmpty()) {
            try {
                String beanUsername = net.ooder.config.UserBean.getInstance().getUsername();
                if (beanUsername != null && !beanUsername.isEmpty()) {
                    sessionId = beanUsername;
                }
            } catch (Exception e) {
                logger.debug("get sessionId from UserBean failed: " + e.getMessage());
            }
        }

        if (userId.isEmpty()) {
            try {
                String beanUsername = net.ooder.config.UserBean.getInstance().getUsername();
                if (beanUsername != null && !beanUsername.isEmpty()) {
                    userId = beanUsername;
                }
            } catch (Exception e) {
                logger.debug("get userId from UserBean failed: " + e.getMessage());
            }
        }

        try {
            if (JDSServer.getInstance() != null && JDSServer.getInstance().getCurrServerBean() != null) {
                String serverSyscode = JDSServer.getInstance().getCurrServerBean().getId();
                if (serverSyscode != null && !serverSyscode.isEmpty()) {
                    syscode = serverSyscode;
                }
            }
        } catch (Exception e) {
            logger.debug("get syscode from server bean failed: " + e.getMessage());
        }

        if (syscode.isEmpty()) {
            try {
                JDSContext actx = JDSActionContext.getActionContext();
                if (actx != null) {
                    String ctxSyscode = actx.getSystemCode();
                    if (ctxSyscode != null && !ctxSyscode.isEmpty()) {
                        syscode = ctxSyscode;
                    }
                }
            } catch (Exception e) {
                logger.debug("get syscode from action context failed: " + e.getMessage());
            }
        }

        if (syscode.isEmpty()) {
            try {
                String beanSyscode = net.ooder.config.UserBean.getInstance().getSystemCode();
                if (beanSyscode != null && !beanSyscode.isEmpty()) {
                    syscode = beanSyscode;
                }
            } catch (Exception e) {
                logger.debug("get syscode from UserBean failed: " + e.getMessage());
            }
        }

        logger.debug("[ESB-Auth] sessionId=" + sessionId + ", userId=" + userId + ", syscode=" + syscode);


        if (!serverKey.startsWith("http://")) {
            try {
                if (JDSServer.getInstance() != null && JDSServer.getInstance().getClusterClient() != null
                        && JDSServer.getInstance().getClusterClient().getServerNodeById(serverKey) != null) {
                    serverUrl = ClusterMananerFactory.getClusterManager(ConfigCode.fromType(serverKey)).getSubServer(sessionId, ConfigCode.fromType(serverKey)).getUrl();
                }
            } catch (Exception e) {
                logger.debug("cluster URL resolution failed: " + e.getMessage());
            }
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
        url = url + "&" + JDSContext.JDSUSERID + "=" + userId;
        url = url + "&" + JDSContext.SYSCODE + "=" + syscode + "&" + jdstime + "=" + System.currentTimeMillis();


        CtMethod[] cms = ctClass.getDeclaredMethods(method.getName());
        CtMethod cm = null;

        for (
                CtMethod ccm : cms) {
            if (ccm.getParameterTypes().length == method.getParameterTypes().length) {
                cm = ccm;
            }
        }

        MethodInfo methodInfo = cm.getMethodInfo();
        CodeAttribute codeAttribute = methodInfo.getCodeAttribute();
        LocalVariableAttribute attr = (LocalVariableAttribute) codeAttribute.getAttribute(LocalVariableAttribute.tag);

        String[] paramNames = new String[cm.getParameterTypes().length];
        TreeMap<Integer, String> sortMap = new TreeMap<Integer, String>();
        for (int i = 0; i < attr.tableLength(); i++) {
            sortMap.put(attr.index(i), attr.variableName(i));
            int pos = Modifier.isStatic(cm.getModifiers()) ? 0 : 1;
            paramNames = Arrays.copyOfRange(sortMap.values().toArray(new String[0]), pos, paramNames.length + pos);
        }

        if (ListResultModel.class.isAssignableFrom(method.getReturnType())) {
            url = PageUtil.appUrlParams(url, paramNames);
        }


        if (args.length == 0) {
            logger.debug(url + " {args  0 }");
            request = Request.Post(url);


        } else if (args.length == 1)

        {
            Object[][] annotations = cm.getParameterAnnotations();
            Object[] annotationa = annotations[0];
            Object obj = args[0];
            for (Object annotation : annotationa) {
                if (RequestBody.class.isAssignableFrom(annotation.getClass())) {
                    String userData = JSON.toJSONString(obj, snakeCaseContext);
                    requestJson = userData;
                    logger.debug(url + " {args 1 body}");
                    logger.debug(userData);
                    request = Request.Post(url).bodyString(userData, ContentType.APPLICATION_JSON);
                }

            }
        }
        // 固定参数
        if (request == null)

        {
            Form form = Form.form();
            Boolean isMulti = false;
            for (int i = 0; i < paramNames.length; i++) {
                if (args[i] instanceof MultipartFile) {
                    isMulti = true;
                }
            }

            // 是否包含多文件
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
                            reqEntitybuild.addTextBody(paramName, JSON.toJSONString(args[i], snakeCaseContext));
                        }
                    } else {
                        reqEntitybuild.addTextBody(paramName, JSON.toJSONString(args[i], snakeCaseContext));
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

        try {
            JDSContext ctx = JDSActionContext.getActionContext();
            if (ctx != null && ctx.getIpAddr() != null) {
                request.setHeader("Proxy-Client-IP", ctx.getIpAddr());
            }
        } catch (Exception e) {
            logger.debug("set Proxy-Client-IP failed: " + e.getMessage());
        }

        logger.debug("[ESB-Remote] " + mapping.getFristUrl() + " -> " + url);

        return resultModel;

    }
}
