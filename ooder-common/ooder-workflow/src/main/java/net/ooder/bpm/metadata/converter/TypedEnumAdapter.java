package net.ooder.bpm.metadata.converter;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import net.ooder.annotation.IconEnumstype;
import net.ooder.bpm.metadata.enums.TypedEnum;

import java.util.ArrayList;
import java.util.List;

/**
 * 枚举适配器 — 桥接 TypedEnum 接口与 ood 原生枚举。
 *
 * <p>统一处理两种枚举类型，供 {@code PropertyBeanProcessor} 使用：</p>
 * <ul>
 *   <li><b>TypedEnum 枚举</b>：提取 code/label/description 三字段</li>
 *   <li><b>ood 原生枚举</b>：使用 name() 作为 code 和 label，description 为空</li>
 * </ul>
 *
 * <p>这样 {@code @ComponentAnnotation(enumClass=LlmProvider.class)} (TypedEnum)
 * 和 {@code @ComponentAnnotation(enumClass=OrgRoleType.class)} (ood原生) 都能被统一处理。</p>
 *
 * @author AI Assistant
 * @since 2026-07-14
 */
public class TypedEnumAdapter {

    /**
     * 将枚举类转换为 JSON 选项数组。
     *
     * @param enumClass 枚举类 (可能实现 TypedEnum，也可能是普通枚举)
     * @return JSON 数组，每个元素包含 {code, label, description}
     */
    public static JSONArray toOptions(Class<? extends Enum> enumClass) {
        JSONArray options = new JSONArray();
        if (enumClass == null || !enumClass.isEnum()) {
            return options;
        }

        Enum<?>[] constants = enumClass.getEnumConstants();
        boolean isTypedEnum = TypedEnum.class.isAssignableFrom(enumClass);
        boolean isIconEnum = IconEnumstype.class.isAssignableFrom(enumClass);

        for (Enum<?> constant : constants) {
            JSONObject option = new JSONObject();
            if (isTypedEnum) {
                TypedEnum typed = (TypedEnum) constant;
                option.put("code", typed.getCode());
                option.put("label", typed.getLabel());
                option.put("description", typed.getDescription());
            } else if (isIconEnum) {
                // ★ IconEnumstype 枚举（如 FormulaParams）: 使用 getType() 和 getName()
                IconEnumstype icon = (IconEnumstype) constant;
                option.put("code", icon.getType());
                option.put("label", icon.getName());
                option.put("imageClass", icon.getImageClass());
                option.put("description", "");
            } else {
                // ood 原生枚举: 使用 name() 作为 code 和 label
                option.put("code", constant.name());
                option.put("label", constant.name());
                option.put("description", "");
            }
            options.add(option);
        }
        return options;
    }

    /**
     * 将枚举类转换为 code 列表 (仅 code 值)。
     *
     * @param enumClass 枚举类
     * @return code 字符串列表
     */
    public static List<String> toCodeList(Class<? extends Enum> enumClass) {
        List<String> codes = new ArrayList<>();
        if (enumClass == null || !enumClass.isEnum()) {
            return codes;
        }

        Enum<?>[] constants = enumClass.getEnumConstants();
        boolean isTypedEnum = TypedEnum.class.isAssignableFrom(enumClass);

        for (Enum<?> constant : constants) {
            if (isTypedEnum) {
                codes.add(((TypedEnum) constant).getCode());
            } else {
                codes.add(constant.name());
            }
        }
        return codes;
    }

    /**
     * 根据 code 查找枚举实例。
     *
     * @param enumClass 枚举类
     * @param code      枚举编码
     * @return 匹配的枚举实例; 未找到返回 null
     */
    @SuppressWarnings("unchecked")
    public static <T extends Enum> T fromCode(Class<T> enumClass, String code) {
        if (enumClass == null || code == null || !enumClass.isEnum()) {
            return null;
        }

        T[] constants = enumClass.getEnumConstants();
        boolean isTypedEnum = TypedEnum.class.isAssignableFrom(enumClass);

        for (T constant : constants) {
            String enumCode;
            if (isTypedEnum) {
                enumCode = ((TypedEnum) constant).getCode();
            } else {
                enumCode = constant.name();
            }
            if (code.equals(enumCode)) {
                return constant;
            }
        }
        return null;
    }

    /**
     * 获取枚举类的元数据信息。
     *
     * @param enumClass 枚举类
     * @return 包含 enumName, isTypedEnum, values 的 JSON 对象
     */
    public static JSONObject getMetadata(Class<? extends Enum> enumClass) {
        JSONObject meta = new JSONObject();
        if (enumClass == null) {
            return meta;
        }

        meta.put("enumName", enumClass.getSimpleName());
        meta.put("isTypedEnum", TypedEnum.class.isAssignableFrom(enumClass));
        meta.put("values", toOptions(enumClass));
        return meta;
    }
}
