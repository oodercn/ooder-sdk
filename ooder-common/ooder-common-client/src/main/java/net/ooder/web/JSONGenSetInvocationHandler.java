/**
 * $RCSfile: JSONGenSetInvocationHandler.java,v $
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

import com.alibaba.fastjson2.*;
import com.alibaba.fastjson2.util.TypeUtils;
import com.alibaba.fastjson2.writer.ObjectWriterProvider;
import net.ooder.common.cache.CacheManagerFactory;
import net.ooder.common.logging.Log;
import net.ooder.common.logging.LogFactory;
import net.ooder.common.util.Constants;
import net.ooder.web.util.JSONGenUtil;
import net.sf.cglib.proxy.Enhancer;
import net.sf.cglib.proxy.MethodInterceptor;
import net.sf.cglib.proxy.MethodProxy;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * 生成Set方法拦截T
 *
 * @author wenzhang
 */
public class JSONGenSetInvocationHandler implements MethodInterceptor, java.io.Serializable {

    private Object josnObj;

    private static Log log = LogFactory.getLog(Constants.COMMON_CONFIGKEY, CacheManagerFactory.class);

    private final static ObjectWriterProvider snakeCaseProvider = new ObjectWriterProvider(PropertyNamingStrategy.SnakeCase);
    private final static JSONWriter.Context snakeCaseContext = new JSONWriter.Context(snakeCaseProvider);


    public JSONGenSetInvocationHandler(Object jsonobj) {
        this.josnObj = jsonobj;
    }

    /**
     * 从JSONObject中按多种key格式取值，解决大小写不匹配问题。
     * 例如getID()对应属性名可能为ID/id/Id，依次尝试。
     */
    private Object getFromJSONObject(JSONObject jsonObj, String propName) {
        Object value = jsonObj.get(propName);
        if (value != null) return value;
        // 尝试全大写
        value = jsonObj.get(propName.toUpperCase());
        if (value != null) return value;
        // 尝试全小写
        value = jsonObj.get(propName.toLowerCase());
        if (value != null) return value;
        // 尝试首字母大写
        if (propName.length() > 0) {
            String capitalized = Character.toUpperCase(propName.charAt(0)) + propName.substring(1);
            value = jsonObj.get(capitalized);
            if (value != null) return value;
        }
        // ★ 2026-08-22 修复: 尝试 snake_case (processInstId → process_inst_id),
        //   服务端可能按 PropertyNamingStrategy.SnakeCase 序列化, 导致驼峰 getter 取不到值
        String snake = toSnakeCase(propName);
        if (snake != null && !snake.equals(propName)) {
            value = jsonObj.get(snake);
            if (value != null) return value;
            // snake 全大写
            value = jsonObj.get(snake.toUpperCase());
            if (value != null) return value;
        }
        return value;
    }

    /**
     * ★ 2026-08-22: 驼峰转下划线 (processInstId → process_inst_id)
     */
    private static String toSnakeCase(String propName) {
        if (propName == null || propName.isEmpty()) return propName;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < propName.length(); i++) {
            char ch = propName.charAt(i);
            if (Character.isUpperCase(ch)) {
                if (i > 0) sb.append('_');
                sb.append(Character.toLowerCase(ch));
            } else {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    /**
     * 将JSON值转换为目标方法返回类型。
     * 主要处理枚举类型（JSON中为String，需转为枚举）、集合类型等。
     */
    private Object convertType(Object value, Class<?> targetType) {
        if (value == null) return null;
        if (targetType.isInstance(value)) return value;

        // Integer ↔ Long 转换
        if (value instanceof Integer && targetType.equals(Long.class)) {
            return ((Integer) value).longValue();
        }
        if (value instanceof Long && targetType.equals(Integer.class)) {
            return ((Long) value).intValue();
        }
        if (value instanceof Number && targetType.equals(Long.class)) {
            return ((Number) value).longValue();
        }
        if (value instanceof Number && targetType.equals(Integer.class)) {
            return ((Number) value).intValue();
        }

        // Boolean 类型转换：远端JSON中布尔字段可能以字符串形式返回
        // （如 CommonYesNoEnum 序列化为 "YES"/"NO"/"DEFAULT"，或 "true"/"false"/"1"/"0"），
        // CGLIB 生成的 getter 会强转 (Boolean)，必须在此统一转成 Boolean 避免 ClassCastException
        if (targetType.equals(Boolean.class) || targetType.equals(boolean.class)) {
            if (value instanceof Boolean) return value;
            if (value instanceof Number) return ((Number) value).intValue() != 0;
            if (value instanceof String) {
                String strVal = ((String) value).trim();
                if ("YES".equalsIgnoreCase(strVal) || "TRUE".equalsIgnoreCase(strVal)
                        || "1".equals(strVal) || "Y".equalsIgnoreCase(strVal)) {
                    return Boolean.TRUE;
                }
                // NO / DEFAULT / false / 0 / 其它统一视为 false
                return Boolean.FALSE;
            }
        }

        // 枚举类型转换
        if (targetType.isEnum() && value instanceof String) {
            String strVal = (String) value;
            for (Object enumConstant : targetType.getEnumConstants()) {
                Enum<?> e = (Enum<?>) enumConstant;
                if (e.name().equals(strVal)) return e;
            }
            // 尝试忽略大小写匹配
            for (Object enumConstant : targetType.getEnumConstants()) {
                Enum<?> e = (Enum<?>) enumConstant;
                if (e.name().equalsIgnoreCase(strVal)) return e;
            }
            // 尝试通过getType()方法匹配（FolderType等自定义枚举）
            try {
                java.lang.reflect.Method getTypeMethod = targetType.getMethod("getType");
                for (Object enumConstant : targetType.getEnumConstants()) {
                    String typeVal = (String) getTypeMethod.invoke(enumConstant);
                    if (strVal.equals(typeVal)) return enumConstant;
                }
            } catch (Exception ignored) {
            }
        }
        // JSONArray → Set/List 转换
        if (value instanceof JSONArray) {
            JSONArray arr = (JSONArray) value;
            java.util.List<?> list = arr.toJavaList(String.class);
            if (java.util.Set.class.isAssignableFrom(targetType)) {
                return new java.util.LinkedHashSet<>(list);
            }
            if (java.util.List.class.isAssignableFrom(targetType)) {
                return list;
            }
        }
        // Date/时间类型转换（JSON中为"yyyy-MM-dd HH:mm:ss"字符串或时间戳数字）
        if (java.util.Date.class.isAssignableFrom(targetType) || java.time.temporal.Temporal.class.isAssignableFrom(targetType)) {
            return TypeUtils.cast(value, targetType);
        }
        return value;
    }

    @Override
    public Object intercept(Object obj, Method method, Object[] args, MethodProxy proxy) throws Throwable {
        Object realObj = null;
        if (josnObj != null) {
            try {
                if (method.getName().startsWith("get") || (method.getName().startsWith("is") && (method.getGenericReturnType().equals(boolean.class) || method.getGenericReturnType().equals(Boolean.class))) && (args == null || args.length == 0)) {

                    Class iClass = JSONGenUtil.getInnerReturnType(method);

                    // 优先从JSONObject直接取值，绕过fastjson2接口反序列化的大小写问题
                    if (josnObj instanceof JSONObject) {
                        String propName = method.getName().startsWith("is") ? method.getName().substring(2) : method.getName().substring(3);
                        // 首字母小写（JavaBean标准推导）
                        if (propName.length() > 0) {
                            propName = Character.toLowerCase(propName.charAt(0)) + propName.substring(1);
                        }
                        realObj = getFromJSONObject((JSONObject) josnObj, propName);
                        // ★ 2026-08-22 诊断: 打印属性名与取值结果
                        if (log.isInfoEnabled() && "processInstId".equals(propName) || "processInstID".equals(propName) || "activityInstId".equals(propName)) {
                            log.info("[JSONGenGet] method=" + method.getName() + " prop=" + propName + " value=" + realObj);
                        }
                        // 类型转换（如String→枚举）
                        realObj = convertType(realObj, method.getReturnType());

                        // 处理嵌套JSONObject
                        if (realObj instanceof JSONObject) {
                            Class jsonClass = JSONGenUtil.fillSetMethod(iClass);
                            realObj = Enhancer.create(Object.class, new Class[]{iClass}, new JSONGenSetInvocationHandler(realObj));
                        } else if (realObj instanceof JSONArray) {
                            Class jsonClass = JSONGenUtil.fillSetMethod(iClass);
                            if (!jsonClass.equals(iClass)) {
                                List rmObj = new ArrayList();
                                JSONArray arr = (JSONArray) realObj;
                                for (Object item : arr) {
                                    Object proxyObj = null;
                                    if (item != null) {
                                        proxyObj = Enhancer.create(Object.class, new Class[]{iClass}, new JSONGenSetInvocationHandler(item));
                                    }
                                    rmObj.add(proxyObj);
                                }
                                realObj = rmObj;
                            }
                        }
                    } else {
                        // 非JSONObject（如动态接口代理对象），走原有反射逻辑
                        Method proxyMethod = josnObj.getClass().getDeclaredMethod(method.getName());
                        realObj = proxyMethod.invoke(josnObj, null);

                        if (realObj instanceof JSONObject) {
                            realObj = ((JSONObject) realObj).toJavaObject(JSONGenUtil.fillSetMethod(iClass), JSONReader.Feature.SupportSmartMatch);
                        } else if (realObj instanceof List) {
                            Class jsonClass = JSONGenUtil.fillSetMethod(iClass);
                            if (!jsonClass.equals(iClass)) {
                                try {
                                    List josnobj = JSONArray.parseArray(JSON.toJSONString(realObj, snakeCaseContext), jsonClass, JSONReader.Feature.SupportSmartMatch);
                                    List rmObj = new ArrayList();
                                    for (Object json : josnobj) {
                                        Object proxyObj = null;
                                        if (json != null) {
                                            proxyObj = Enhancer.create(Object.class, new Class[]{iClass}, new JSONGenSetInvocationHandler(json));
                                        }
                                        rmObj.add(proxyObj);
                                        realObj = rmObj;
                                    }
                                } catch (Throwable e) {
                                    log.warn(e);
                                    realObj = JSONArray.parseArray(JSON.toJSONString(realObj, snakeCaseContext), iClass);
                                }
                            } else {
                                realObj = JSONArray.parseArray(JSON.toJSONString(realObj, snakeCaseContext), iClass);
                            }
                        }
                    }

                } else if (method.getName().startsWith("set")) {
                    if (josnObj instanceof JSONObject) {
                        // setter对JSONObject无操作（只读代理）
                    } else {
                        Method proxyMethod = josnObj.getClass().getDeclaredMethod(method.getName(), method.getParameterTypes());
                        realObj = proxyMethod.invoke(josnObj, args);
                    }

                } else {
                    if (method.getName().equals("toString") && (args == null || args.length == 0)) {
                        return josnObj != null ? josnObj.toString() : "null";
                    }
                    realObj = proxy.invokeSuper(obj, args);
                }
            } catch (Throwable e) {
                log.error(e);

            }
        } else {
            log.error("Data error, proxyJSON jsonObj is null!");
        }


        return realObj;

    }

    @Override
    public String toString() {
        if (josnObj != null) {
            return JSON.toJSONString(josnObj, snakeCaseContext);
        }
        return " json is null!";
    }

    public Object getJosnObj() {
        return josnObj;
    }

    public void setJosnObj(Object josnObj) {
        this.josnObj = josnObj;
    }
}
