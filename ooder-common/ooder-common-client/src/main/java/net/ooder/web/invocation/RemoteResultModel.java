/**
 * $RCSfile: RemoteResultModel.java,v $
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

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.alibaba.fastjson2.JSONReader;
import com.alibaba.fastjson2.annotation.JSONField;
import com.alibaba.fastjson2.util.TypeUtils;
import net.ooder.common.JDSConstants;
import net.ooder.common.JDSException;
import net.ooder.common.logging.Log;
import net.ooder.common.logging.LogFactory;
import net.ooder.config.ErrorResultModel;
import net.ooder.config.ListResultModel;
import net.ooder.config.ResultModel;
import net.ooder.web.ConnectionLogFactory;
import net.ooder.web.JSONGenSetInvocationHandler;
import net.ooder.web.RemoteConnectionManager;
import net.ooder.web.RuntimeLog;
import net.ooder.web.util.JSONGenUtil;
import net.sf.cglib.proxy.Enhancer;
import net.sf.cglib.proxy.MethodInterceptor;
import net.sf.cglib.proxy.MethodProxy;
import org.apache.http.client.fluent.Async;
import org.apache.http.client.fluent.Content;
import org.apache.http.client.fluent.Request;
import org.apache.http.concurrent.FutureCallback;
import org.apache.http.entity.ContentType;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

public class RemoteResultModel<T> extends ResultModel<T> {

    private Future<Content> future;
    private Class iClass;

    @JSONField(serialize = false)
    private ResultModel<T> model;
    private String url;


    private static final Log logger = LogFactory.getLog(JDSConstants.CONFIG_KEY, RemoteResultModel.class);
    private static final String asyncServiceKey = "async";

    @JSONField(name = "data")
    private Object dataObj;


    RemoteResultModel(String url, String token, Request request, final Class iClass, Async async) {
        this.iClass = iClass;
        this.url = url;
        this.token = token;
        if (System.getProperty("JDShttpProxy") != null) {
            request.viaProxy(System.getProperty("JDShttpProxy"));
        }


        this.future = async.execute(request, new FutureCallback<Content>() {
            public void failed(final Exception ex) {
                ex.printStackTrace();
            }
            public void completed(final Content content) {
                if (!InputStream.class.isAssignableFrom(iClass)) {
                    String json = content.asString();
                  //  logger.debug("return " + json);
                    RuntimeLog log = ConnectionLogFactory.getInstance().getLog(token);

                    if (log != null) {
                      //  logger.info("url= " + log.getUrl() + "requestJSON=" + log.getRequestJson() + " times=" + (System.currentTimeMillis() - log.getStartTime()));
                        log.setBodyJson(json);
                        log.setEndTime(System.currentTimeMillis());
                        log.setTime(log.getEndTime() - log.getStartTime());
                    }
                }
            }

            public void cancelled() {
            }
        });
    }

    @Override
    public void execute() {

        ExecutorService service = RemoteConnectionManager.getConntctionService(asyncServiceKey);
        service.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    RemoteResultModel.this.get();
                } catch (JDSException e) {
                    logger.error("url==" + url);
                    e.printStackTrace();
                }
            }
        });
    }

    public int getRequestStatus() {
        int status = -1;
        try {
            status = getModel().getRequestStatus();
        } catch (JDSException e) {
            // e.printStackTrace();
        } catch (Exception e) {
            // 代理未就绪/已取消（CancellationException）时静默降级，
            // 避免 FastJson2 在序列化 RemoteResultModel 时抛出未受检异常导致响应写出失败。
        }
        return status;
    }


    @JSONField(serialize = false)
    public ResultModel<T> getModel() throws JDSException {
        if (model == null) {
            this.get();
        }
        return model;
    }

    @JSONField(serialize = false)
    public T getData() {
        T data = null;
        try {
            data = get();
        } catch (JDSException e) {
            this.setRequestStatus(-1);
        }

        return data;
    }

    public Object getDataObj() {
        try {
            getData();
        } catch (Exception e) {
            // 代理未就绪/已取消（CancellationException）时静默降级，
            // 避免 FastJson2 序列化 RemoteResultModel 时抛出未受检异常。
        }
        return dataObj;
    }

    @JSONField(serialize = false)
    Future<Content> getFuture() {
        return future;
    }

    public boolean cancel(boolean mayInterruptIfRunning) {
        return future.cancel(mayInterruptIfRunning);
    }

    public T get(long timeout, TimeUnit unit) throws JDSException {
        try {

            Content content = future.get(timeout, unit);
            if (InputStream.class.isAssignableFrom(iClass) && content.getType().getMimeType().toString().equals(ContentType.APPLICATION_OCTET_STREAM.toString())) {
                return (T) content.asStream();
            } else {
                String modelStr = content.asString();
                return getResultModel(modelStr).getData();
            }
        } catch (InterruptedException e) {
            throw new JDSException("服务器异常", JDSException.HTTPERROR);
        } catch (ExecutionException e) {
            if (e instanceof JDSException) {
                throw (JDSException) e;
            }
            throw wrapServerError(e);
        } catch (java.util.concurrent.TimeoutException e) {
            future.cancel(true);
            throw new JDSException("服务器超时(" + timeout + " " + unit + ")", JDSException.HTTPERROR);
        } catch (java.util.concurrent.CancellationException e) {
            // 请求已被取消（通常因上游超时 cancel(true) 触发），降级为受检异常避免未受检异常外泄
            throw new JDSException("请求已取消", JDSException.HTTPERROR);
        } catch (RuntimeException e) {
            throw new JDSException("服务器异常:" + e.getMessage(), JDSException.HTTPERROR);
        }

    }

    private static final long DEFAULT_TIMEOUT_MS = 90000;

    public T get() throws JDSException {
        try {
            Content content = future.get(DEFAULT_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            if (InputStream.class.isAssignableFrom(iClass) && content.getType().getMimeType().toString().equals(ContentType.APPLICATION_OCTET_STREAM.toString())) {
                return (T) content.asStream();
            } else {
                String modelStr = content.asString();
                return getResultModel(modelStr).getData();
            }
        } catch (InterruptedException e) {
            throw new JDSException("服务器异常", JDSException.HTTPERROR);
        } catch (ExecutionException e) {
            if (e instanceof JDSException) {
                throw (JDSException) e;
            }
            throw wrapServerError(e);
        } catch (java.util.concurrent.TimeoutException e) {
            future.cancel(true);
            throw new JDSException("服务器超时(" + DEFAULT_TIMEOUT_MS + "ms)", JDSException.HTTPERROR);
        } catch (java.util.concurrent.CancellationException e) {
            // 请求已被取消（通常因上游超时 cancel(true) 触发），降级为受检异常避免未受检异常外泄
            throw new JDSException("请求已取消", JDSException.HTTPERROR);
        } catch (RuntimeException e) {
            throw new JDSException("服务器异常:" + e.getMessage(), JDSException.HTTPERROR);
        }
    }

    /**
     * ★ 修复(2026-09-11): 保留远端失败的原始 cause，替代此前无 cause 的裸 "服务器异常"。
     *
     * <p>底层 HTTP 调用失败（远端 500 且 body 为
     * {@code {"requestStatus":-1,"message":"服务器异常"}}、nginx 502 Bad Gateway、连接超时/拒绝等）
     * 此前一律被替换为不带 cause 的 {@code JDSException("服务器异常")}，真实状态码与异常类型全部丢失，
     * 使得远端 BPM/VFS 的间歇性故障无法定位（newProcess/saveProcessDef 全部只显示"服务器异常"）。</p>
     */
    private static JDSException wrapServerError(ExecutionException e) {
        Throwable cause = e.getCause();
        if (cause instanceof JDSException) {
            return (JDSException) cause;
        }
        String detail = "";
        if (cause != null) {
            detail = ": " + cause.getClass().getSimpleName()
                    + (cause.getMessage() != null ? " " + cause.getMessage() : "");
        }
        return new JDSException("服务器异常" + detail, cause, JDSException.HTTPERROR);
    }


    @JSONField(serialize = false)
    public boolean isCancelled() {
        return future.isCancelled();
    }


    @JSONField(serialize = false)
    public boolean isDone() {
        return future.isDone();
    }


    @JSONField(serialize = false)
    ResultModel<T> getResultModel(String modelStr) throws JDSException {
        T obj = null;
        JSONObject jsonObj = JSONObject.parseObject(modelStr);

        if (jsonObj == null || jsonObj.get("requestStatus") == null) {
            logger.error("[RemoteResultModel] invalid response: " + (modelStr != null && modelStr.length() > 200 ? modelStr.substring(0, 200) : modelStr));
            throw new JDSException("服务器格式错误" + modelStr, 500);
        }

        logger.debug("[RemoteResultModel] response: requestStatus=" + jsonObj.get("requestStatus") + ", iClass=" + iClass.getName() + ", dataClass=" + (jsonObj.get("data") != null ? jsonObj.get("data").getClass().getName() : "null") + ", data=" + (jsonObj.get("data") != null ? jsonObj.getString("data").substring(0, Math.min(100, jsonObj.getString("data").length())) : "null"));

        if (Integer.valueOf(jsonObj.get("requestStatus").toString()) == 0) {
            this.requestStatus = Integer.valueOf(jsonObj.get("requestStatus").toString());

            this.dataObj = jsonObj.get("data");

            if (dataObj == null) {
                model = new ResultModel();

                if (Boolean.class.isAssignableFrom(iClass)) {
                    model.setData((T) Boolean.TRUE);
                    obj = (T) Boolean.TRUE;
                }

            } else if (dataObj instanceof String || dataObj instanceof Boolean || dataObj instanceof Integer || dataObj instanceof Long || dataObj.getClass().isPrimitive()) {

                model = new ResultModel();
                T vlaue = (T) TypeUtils.cast(dataObj, iClass);
                model.setData(vlaue);

            } else if (dataObj instanceof JSONArray) {
                Class jsonClass = iClass;
                JSONArray arr = (JSONArray) dataObj;

                jsonClass = JSONGenUtil.fillSetMethod(iClass);
                // if (!jsonClass.equals(iClass) && iClass.isInterface() ) {
                if (!jsonClass.equals(iClass)) {
                    // 直接将JSONArray中的每个JSONObject传给JSONGenSetInvocationHandler，
                    // 绕过fastjson2接口反序列化的大小写问题
                    List rmObj = new ArrayList();
                    for (Object json : arr) {
                        Object proxyObj = null;
                        if (json != null) {
                            proxyObj = Enhancer.create(Object.class/* superClass */,
                                    new Class[]{iClass} /* interface to implement */,
                                    new JSONGenSetInvocationHandler(json)/* callbackMethod to proxy real call */
                            );
                        }
                        rmObj.add(proxyObj);
                        obj = (T) rmObj;
                    }

                } else {
                    obj = (T) JSONArray.parseArray(jsonObj.getString("data"), iClass);
                }

                Integer size = jsonObj.getInteger("size");
                if (size != null) {
                    ListResultModel listResultModel = new ListResultModel();
                    listResultModel.setSize(size);
                    model = listResultModel;

                } else {
                    model = new ResultModel();

                }
                model.setData(obj);

            } else if (dataObj instanceof JSONObject) {

                Class jsonClass = JSONGenUtil.fillSetMethod(iClass);
                /**
                 * ★ M-11(2026-09-16) 启动性能修复：该诊断日志原为 **INFO 级且位于"每个对象反序列化"路径**。
                 * 实测（一次 `switch_scene_flow` 启动窗口 05:37:49–05:39:17，共 1677 行日志）：
                 *   **1467 行（87%）就是这一条**，而真实远程操作只有 22 次 mkDir + 11 次 VFS 返回 + 7 次连接池告警；
                 *   1467 × 25~40ms ≈ **37~59s**，与"流程实例启动 61s / 用户感知 70s"高度吻合。
                 * 该行还会构造 `((JSONObject) dataObj).keySet()` 并做字符串拼接（每次都要遍历键集），属纯开销。
                 * 处理：降为 DEBUG，且**仅在 DEBUG 开启时才构造参数**（需要诊断时把该 logger 调到 DEBUG 即可，
                 * 诊断能力不丢）。零功能影响。
                 */
                if (logger.isDebugEnabled()) {
                    logger.debug("[RemoteResultModel] DESER: iClass=" + iClass.getName()
                            + " jsonClass=" + jsonClass.getName()
                            + " same=" + jsonClass.equals(iClass)
                            + " dataKeys=" + ((JSONObject) dataObj).keySet());
                }

                if (!jsonClass.equals(iClass)) {
                    // 对于接口类型，直接将JSONObject传给JSONGenSetInvocationHandler，
                    // 让它从JSONObject中按多种key格式取值，绕过fastjson2接口反序列化的大小写问题
                    obj = (T) Enhancer.create(Object.class/* superClass */,
                            new Class[]{iClass} /* interface to implement */,
                            new JSONGenSetInvocationHandler(dataObj)/* callbackMethod to proxy real call */
                    );

                } else {
                    obj = (T) JSONObject.parseObject(jsonObj.getString("data"), iClass, JSONReader.Feature.SupportSmartMatch);
                }

                model = new ResultModel();
                model.setData(obj);

            } else if (dataObj instanceof JSONObject) {

                Class jsonClass = JSONGenUtil.fillSetMethod(iClass);

                if (!jsonClass.equals(iClass)) {
                    // 同上：直接将JSONObject传给JSONGenSetInvocationHandler
                    obj = (T) Enhancer.create(Object.class/* superClass */,
                            new Class[]{iClass} /* interface to implement */,
                            new JSONGenSetInvocationHandler(dataObj)/* callbackMethod to proxy real call */
                    );

                } else {
                    obj = (T) JSONObject.parseObject(jsonObj.getString("data"), iClass, JSONReader.Feature.SupportSmartMatch);
                }

                model = new ResultModel();
                model.setData(obj);
            }

        } else {
            Integer errcode = (Integer) jsonObj.get("errCode");
            String errdes = (String) jsonObj.get("errDes");
            ErrorResultModel errmodel = (ErrorResultModel) JSONObject.parseObject(modelStr, ErrorResultModel.class);
            model = errmodel;
            throw new JDSException(errmodel.getErrdes(), errmodel.getErrcode());

        }

        return model;
    }

    /**
     * 获得方法描述
     *
     * @param clazz
     * @return
     */
    private T newProxy(Class<T> clazz) {

        MethodInterceptor staticMethodInterceptor = new MethodInterceptor() {
            public Object intercept(Object obj, Method method, Object[] objects, MethodProxy proxy) {
                String name = method.getName();
                Object returnobj = null;
                try {
                    returnobj = method.invoke(returnobj, objects);
                } catch (Throwable e) {
                    e.printStackTrace();
                }
                return returnobj;
            }
        };

        T obj = (T) Enhancer.create(Object.class, new Class[]{clazz}, staticMethodInterceptor);
        return obj;

    }

}
