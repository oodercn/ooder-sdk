package net.ooder.bpm.metadata;

import net.ooder.bpm.metadata.enums.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 枚举注册中心 — 提供运行时枚举查找和元数据生成。
 *
 * <p>所有实现 {@link TypedEnum} 接口的共享枚举在此注册，
 * 供 aiserver / ooder-pro / scene-engine 三工程统一消费。</p>
 *
 * <p>★ A09: 同时兼容 ood 原生枚举 (实现 {@code Enumstype}/{@code IconEnumstype} 接口)
 * 通过反射自动识别枚举类型, 无需 ood 枚举改造为 TypedEnum 即可注册消费。</p>
 *
 * <p>主要功能：</p>
 * <ul>
 *   <li>{@link #getAllMetadata()} — 获取所有注册枚举的元数据（供API返回给前端）</li>
 *   <li>{@link #lookup(String, String)} — 根据枚举名和code查找枚举值</li>
 *   <li>{@link #getEnumValues(String)} — 获取指定枚举的所有值列表</li>
 *   <li>{@link #registerOodEnum(String, Class)} — ★ A09 注册 ood 原生枚举</li>
 * </ul>
 *
 * @author AI Assistant
 * @version 1.1
 * @since 2026-07-14
 */
public class EnumRegistry {

    private static final Logger log = LoggerFactory.getLogger(EnumRegistry.class);

    /** 枚举名 → 枚举Class 的注册表 (TypedEnum 类型) */
    private static final Map<String, Class<? extends TypedEnum>> REGISTRY = new ConcurrentHashMap<>();

    /** ★ A09: 枚举名 → ood 原生枚举Class 的注册表 (Enumstype/IconEnumstype 类型) */
    private static final Map<String, Class<?>> OOD_REGISTRY = new ConcurrentHashMap<>();

    static {
        // 注册所有共享枚举 (TypedEnum)
        register("LlmProvider", LlmProvider.class);
        register("RouteType", RouteType.class);
        register("ConditionType", ConditionType.class);
        register("ProcessClassification", ProcessClassification.class);
        register("Implementation", Implementation.class);
        register("DurationUnit", DurationUnit.class);
        register("RightGroupStrategy", RightGroupStrategy.class);

        // ★ A09: 注册 ood 原生枚举 (按需懒加载, 此处仅注册常用的)
        try {
            registerOodEnum("RefType", "net.ooder.annotation.RefType");
            registerOodEnum("ViewType", "net.ooder.annotation.ViewType");
            registerOodEnum("SelModeType", "net.ooder.annotation.SelModeType");
            registerOodEnum("TreeGridMenu", "net.ooder.annotation.menu.TreeGridMenu");
            registerOodEnum("TreeGridRowMenu", "net.ooder.annotation.menu.TreeGridRowMenu");
        } catch (Throwable t) {
            log.debug("[EnumRegistry] ood 原生枚举注册跳过(类未找到): {}", t.getMessage());
        }

        log.info("[EnumRegistry] 枚举注册完成，TypedEnum={} 个, ood原生={} 个",
                REGISTRY.size(), OOD_REGISTRY.size());
    }

    /**
     * 注册 TypedEnum 枚举类型
     *
     * @param name      枚举名称（前端使用此名称查找）
     * @param enumClass 枚举Class
     */
    public static void register(String name, Class<? extends TypedEnum> enumClass) {
        REGISTRY.put(name, enumClass);
    }

    /**
     * ★ A09: 注册 ood 原生枚举类型 (实现 Enumstype/IconEnumstype 接口)
     * 通过反射自动识别 getCode/getLabel/getDescription/getImageClass 等方法
     *
     * @param name      枚举名称（前端使用此名称查找）
     * @param enumClass 枚举Class (必须是 Enum 子类)
     */
    public static void registerOodEnum(String name, Class<?> enumClass) {
        if (enumClass == null || !Enum.class.isAssignableFrom(enumClass)) {
            log.warn("[EnumRegistry] 注册失败, 不是枚举类型: {}", name);
            return;
        }
        OOD_REGISTRY.put(name, enumClass);
    }

    /**
     * ★ A09: 通过类全名注册 ood 原生枚举 (避免硬依赖)
     *
     * @param name      枚举名称
     * @param className 枚举类全名
     */
    public static void registerOodEnum(String name, String className) {
        try {
            Class<?> clazz = Class.forName(className);
            registerOodEnum(name, clazz);
        } catch (ClassNotFoundException e) {
            log.debug("[EnumRegistry] ood 枚举类未找到: {} ({})", name, className);
        }
    }

    /**
     * 获取所有注册枚举的元数据（供 API 返回给前端）。
     *
     * <p>返回格式：</p>
     * <pre>
     * {
     *   "LlmProvider": [
     *     {"code": "OPENAI", "label": "OpenAI", "description": "OpenAI GPT系列模型"},
     *     ...
     *   ],
     *   "RouteType": [...],
     *   ...
     * }
     * </pre>
     *
     * @return 枚举名 → 值列表 的映射
     */
    public static Map<String, List<Map<String, String>>> getAllMetadata() {
        Map<String, List<Map<String, String>>> result = new LinkedHashMap<>();
        // 1. TypedEnum 枚举
        for (Map.Entry<String, Class<? extends TypedEnum>> entry : REGISTRY.entrySet()) {
            String name = entry.getKey();
            Class<? extends TypedEnum> enumClass = entry.getValue();
            List<Map<String, String>> values = new ArrayList<>();
            for (TypedEnum enumConstant : enumClass.getEnumConstants()) {
                Map<String, String> valueMap = new LinkedHashMap<>();
                valueMap.put("code", enumConstant.getCode());
                valueMap.put("label", enumConstant.getLabel());
                valueMap.put("description", enumConstant.getDescription());
                values.add(valueMap);
            }
            result.put(name, values);
        }
        // 2. ★ A09: ood 原生枚举 (反射读取)
        for (Map.Entry<String, Class<?>> entry : OOD_REGISTRY.entrySet()) {
            result.put(entry.getKey(), extractOodEnumValues(entry.getValue()));
        }
        return result;
    }

    /**
     * 根据枚举名和 code 查找枚举值。
     *
     * @param enumName 枚举名称（如 "LlmProvider"）
     * @param code     枚举编码（如 "OPENAI"）
     * @return 匹配的枚举值，未找到返回 null
     */
    public static TypedEnum lookup(String enumName, String code) {
        if (enumName == null || code == null) return null;
        Class<? extends TypedEnum> enumClass = REGISTRY.get(enumName);
        if (enumClass == null) return null;
        for (TypedEnum enumConstant : enumClass.getEnumConstants()) {
            if (enumConstant.getCode().equalsIgnoreCase(code)) {
                return enumConstant;
            }
        }
        return null;
    }

    /**
     * ★ A09: 通用查找 (支持 TypedEnum 和 ood 原生枚举)
     * 返回 Object, 调用方需自行类型判断
     *
     * @param enumName 枚举名称
     * @param code     枚举编码
     * @return 匹配的枚举实例, 未找到返回 null
     */
    public static Object lookupAny(String enumName, String code) {
        if (enumName == null || code == null) return null;
        // 1. TypedEnum 优先
        TypedEnum typed = lookup(enumName, code);
        if (typed != null) return typed;
        // 2. ood 原生枚举
        Class<?> oodClass = OOD_REGISTRY.get(enumName);
        if (oodClass == null) return null;
        Object[] constants = oodClass.getEnumConstants();
        if (constants == null) return null;
        for (Object constant : constants) {
            String c = readEnumField(constant, "code");
            if (c != null && c.equalsIgnoreCase(code)) return constant;
        }
        return null;
    }

    /**
     * 获取指定枚举的所有值列表。
     *
     * @param enumName 枚举名称
     * @return 值列表，未注册返回空列表
     */
    public static List<Map<String, String>> getEnumValues(String enumName) {
        // 1. TypedEnum 优先
        Class<? extends TypedEnum> enumClass = REGISTRY.get(enumName);
        if (enumClass != null) {
            List<Map<String, String>> values = new ArrayList<>();
            for (TypedEnum enumConstant : enumClass.getEnumConstants()) {
                Map<String, String> valueMap = new LinkedHashMap<>();
                valueMap.put("code", enumConstant.getCode());
                valueMap.put("label", enumConstant.getLabel());
                valueMap.put("description", enumConstant.getDescription());
                values.add(valueMap);
            }
            return values;
        }
        // 2. ★ A09: ood 原生枚举
        Class<?> oodClass = OOD_REGISTRY.get(enumName);
        if (oodClass != null) {
            return extractOodEnumValues(oodClass);
        }
        return new ArrayList<>();
    }

    /**
     * 获取所有注册的枚举名称列表 (TypedEnum + ood 原生)
     *
     * @return 枚举名称集合
     */
    public static Set<String> getRegisteredNames() {
        Set<String> names = new java.util.LinkedHashSet<>();
        names.addAll(REGISTRY.keySet());
        names.addAll(OOD_REGISTRY.keySet());
        return names;
    }

    /**
     * 检查指定名称的枚举是否已注册。
     *
     * @param enumName 枚举名称
     * @return true=已注册
     */
    public static boolean isRegistered(String enumName) {
        return REGISTRY.containsKey(enumName) || OOD_REGISTRY.containsKey(enumName);
    }

    /**
     * ★ A09: 通过反射提取 ood 原生枚举的值列表
     * 支持以下方法/字段自动识别:
     *   - getCode() / code → code
     *   - getLabel() / label / getName() / name → label
     *   - getDescription() / description → description
     *   - getImageClass() / imageClass → icon
     * 若方法不存在, 使用 Enum.name() 作为 code, toString() 作为 label
     */
    private static List<Map<String, String>> extractOodEnumValues(Class<?> enumClass) {
        List<Map<String, String>> values = new ArrayList<>();
        Object[] constants = enumClass.getEnumConstants();
        if (constants == null) return values;
        for (Object constant : constants) {
            Map<String, String> valueMap = new LinkedHashMap<>();
            valueMap.put("code", readEnumField(constant, "code"));
            valueMap.put("label", readEnumField(constant, "label"));
            valueMap.put("description", readEnumField(constant, "description"));
            // 图标 (IconEnumstype 才有)
            String icon = readEnumField(constant, "imageClass");
            if (icon != null && !icon.isEmpty()) {
                valueMap.put("icon", icon);
            }
            values.add(valueMap);
        }
        return values;
    }

    /**
     * ★ A09: 反射读取枚举字段值
     * 按优先级尝试: getXxx() → xxx字段 → Enum.name()
     */
    private static String readEnumField(Object enumConstant, String fieldName) {
        if (enumConstant == null) return null;
        Class<?> clazz = enumConstant.getClass();
        // 1. 尝试 getter 方法
        String getterName = "get" + Character.toUpperCase(fieldName.charAt(0)) + fieldName.substring(1);
        try {
            Method getter = clazz.getMethod(getterName);
            Object result = getter.invoke(enumConstant);
            if (result != null) return result.toString();
        } catch (NoSuchMethodException ignored) {
        } catch (Exception e) {
            log.debug("[EnumRegistry] 反射调用 {} 失败: {}", getterName, e.getMessage());
        }
        // 2. 尝试直接字段访问
        try {
            java.lang.reflect.Field field = clazz.getDeclaredField(fieldName);
            field.setAccessible(true);
            Object result = field.get(enumConstant);
            if (result != null) return result.toString();
        } catch (NoSuchFieldException ignored) {
        } catch (Exception e) {
            log.debug("[EnumRegistry] 反射字段 {} 失败: {}", fieldName, e.getMessage());
        }
        // 3. 特殊 fallback: label 字段对应 getName()
        if ("label".equals(fieldName)) {
            try {
                Method getName = clazz.getMethod("getName");
                Object result = getName.invoke(enumConstant);
                if (result != null) return result.toString();
            } catch (Exception ignored) {
            }
            // 最终使用 toString()
            return enumConstant.toString();
        }
        // 4. code 字段对应 Enum.name()
        if ("code".equals(fieldName)) {
            return ((Enum<?>) enumConstant).name();
        }
        return null;
    }
}
