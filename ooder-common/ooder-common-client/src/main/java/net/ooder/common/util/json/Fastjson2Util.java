package net.ooder.common.util.json;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.alibaba.fastjson2.JSONReader;
import com.alibaba.fastjson2.JSONWriter;
import com.alibaba.fastjson2.TypeReference;
import com.alibaba.fastjson2.filter.Filter;
import com.alibaba.fastjson2.filter.PropertyFilter;

import java.lang.reflect.Field;
import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class Fastjson2Util {

    public static final JSONReader.Feature[] DEFAULT_READER_FEATURES = new JSONReader.Feature[]{
            JSONReader.Feature.SupportClassForName,
            JSONReader.Feature.FieldBased
    };

    public static final JSONWriter.Feature[] DEFAULT_WRITER_FEATURES = new JSONWriter.Feature[]{
            JSONWriter.Feature.NotWriteDefaultValue
    };

    public static final JSONWriter.Feature[] CONFIG_WRITER_FEATURES = new JSONWriter.Feature[]{
            JSONWriter.Feature.NotWriteDefaultValue,
            JSONWriter.Feature.WriteMapNullValue
    };

    private static final Map<Class<?>, NotNullFieldCache> notNullCache = new ConcurrentHashMap<>();

    public static String toJSONString(Object object) {
        return JSON.toJSONString(object, DEFAULT_WRITER_FEATURES);
    }

    public static String toJSONStringForConfig(Object object) {
        return JSON.toJSONString(object, CONFIG_WRITER_FEATURES);
    }

    public static <T> String toJSONStringForConfigWithValidation(Object object, Class<T> clazz) {
        Filter notNullFilter = createNotNullFilter(object.getClass());
        String json;
        if (notNullFilter != null) {
            json = JSON.toJSONString(object, notNullFilter, CONFIG_WRITER_FEATURES);
        } else {
            json = JSON.toJSONString(object, CONFIG_WRITER_FEATURES);
        }
        try {
            T validated = parseObject(json, clazz);
            if (validated == null) {
                throw new RuntimeException("Round-trip validation failed: parseObject returned null");
            }
            validateKeyFields(validated, json, clazz);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("Round-trip validation failed for " + clazz.getSimpleName() + ": " + e.getMessage(), e);
        }
        return json;
    }

    private static Filter createNotNullFilter(Class<?> objectClass) {
        NotNullFieldCache cache = notNullCache.computeIfAbsent(objectClass, NotNullFieldCache::new);
        if (cache.notNullFields.isEmpty() && cache.notNullEnumFields.isEmpty()) {
            return null;
        }
        return (PropertyFilter) (object, name, value) -> {
            if (object == null) {
                return true;
            }
            Class<?> actualClass = object.getClass();
            NotNullFieldCache actualCache = notNullCache.computeIfAbsent(actualClass, NotNullFieldCache::new);

            if (actualCache.notNullFields.contains(name)) {
                return true;
            }

            if (value != null && value instanceof String && ((String) value).isEmpty()) {
                if (actualCache.notNullEnumFields.containsKey(name)) {
                    return true;
                }
            }

            return true;
        };
    }

    private static <T> void validateKeyFields(T validated, String json, Class<T> clazz) {
        if (clazz.getSimpleName().equals("BridgeApiClassConfig")) {
            try {
                Field allMethodMapField = findField(clazz, "allMethodMap");
                if (allMethodMapField != null) {
                    allMethodMapField.setAccessible(true);
                    Map<?, ?> methodMap = (Map<?, ?>) allMethodMapField.get(validated);
                    if (methodMap == null || methodMap.isEmpty()) {
                        JSONObject jsonObj = JSON.parseObject(json);
                        if (jsonObj != null && jsonObj.containsKey("allMethodMap")) {
                            int jsonSize = jsonObj.getJSONObject("allMethodMap").size();
                            if (jsonSize > 0) {
                                throw new RuntimeException("Round-trip validation: allMethodMap lost entries (JSON had "
                                        + jsonSize + ", deserialized has 0)");
                            }
                        }
                    }
                }
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception ignored) {
            }
        }
    }

    private static Field findField(Class<?> clazz, String name) {
        Class<?> current = clazz;
        while (current != null && current != Object.class) {
            try {
                return current.getDeclaredField(name);
            } catch (NoSuchFieldException e) {
                current = current.getSuperclass();
            }
        }
        return null;
    }

    public static String toJSONStringCompact(Object object) {
        return JSON.toJSONString(object);
    }

    public static <T> T parseObject(String json, Class<T> clazz) {
        return JSON.parseObject(json, clazz, DEFAULT_READER_FEATURES);
    }

    public static <T> T parseObject(String json, Type type) {
        return JSON.parseObject(json, type, DEFAULT_READER_FEATURES);
    }

    public static <T> T parseObject(String json, TypeReference<T> typeReference) {
        return JSON.parseObject(json, typeReference, DEFAULT_READER_FEATURES);
    }

    public static JSONObject parseObject(String json) {
        return JSON.parseObject(json, DEFAULT_READER_FEATURES);
    }

    public static JSONArray parseArray(String json) {
        return JSON.parseArray(json, DEFAULT_READER_FEATURES);
    }

    public static <T> List<T> parseArray(String json, Class<T> clazz) {
        return JSON.parseArray(json, clazz);
    }

    public static JSONObject toJSONObject(Object object) {
        return JSON.parseObject(JSON.toJSONString(object), DEFAULT_READER_FEATURES);
    }

    public static <T> T toJavaObject(Object object, Class<T> clazz) {
        return parseObject(JSON.toJSONString(object), clazz);
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> toMap(Object object) {
        return JSON.parseObject(JSON.toJSONString(object), Map.class, DEFAULT_READER_FEATURES);
    }

    private static class NotNullFieldCache {
        final java.util.Set<String> notNullFields = ConcurrentHashMap.newKeySet();
        final Map<String, Class<?>> notNullEnumFields = new ConcurrentHashMap<>();

        NotNullFieldCache(Class<?> clazz) {
            scanFields(clazz);
        }

        private void scanFields(Class<?> clazz) {
            Class<?> current = clazz;
            while (current != null && current != Object.class) {
                for (Field field : current.getDeclaredFields()) {
                    if (field.isAnnotationPresent(net.ooder.annotation.NotNull.class)) {
                        notNullFields.add(field.getName());
                        if (field.getType().isEnum() || isEnumSetField(field)) {
                            notNullEnumFields.put(field.getName(), field.getType());
                        }
                    }
                }
                current = current.getSuperclass();
            }
        }

        private boolean isEnumSetField(Field field) {
            if (Set.class.isAssignableFrom(field.getType())) {
                java.lang.reflect.Type genericType = field.getGenericType();
                if (genericType instanceof java.lang.reflect.ParameterizedType) {
                    java.lang.reflect.Type[] typeArgs = ((java.lang.reflect.ParameterizedType) genericType).getActualTypeArguments();
                    if (typeArgs.length > 0 && typeArgs[0] instanceof Class) {
                        return ((Class<?>) typeArgs[0]).isEnum();
                    }
                }
            }
            return false;
        }
    }
}
