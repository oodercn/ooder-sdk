package net.ooder.scene.skill.entity.axure;

import java.util.LinkedHashMap;
import java.util.Map;
import net.ooder.scene.skill.entity.axure.AxureWidgetParser;
import net.ooder.scene.skill.entity.axure.AxureStyleConverter;

/**
 * Axure样式 → ood组件CS属性转换器
 * 
 * <p>将AxureWidgetParser解析的AxureStyle转换为ood UI组件的CS(Component Style)属性Map，
 * 供组件的setCS()方法注入。对齐project_memory约束："组件样式需通过组件的setCS()方法注入"。</p>
 * 
 * <h3>转换映射表：</h3>
 * <table>
 *   <tr><th>Axure属性</th><th>ood CS属性</th><th>转换说明</th></tr>
 *   <tr><td>fontFamily</td><td>font.family</td><td>直接映射</td></tr>
 *   <tr><td>fontSize</td><td>font.size</td><td>px→em (size/16)</td></tr>
 *   <tr><td>fontWeight</td><td>font.weight</td><td>直接映射</td></tr>
 *   <tr><td>fontColor</td><td>font.color</td><td>直接映射</td></tr>
 *   <tr><td>borderColor</td><td>border.color</td><td>直接映射</td></tr>
 *   <tr><td>borderWidth</td><td>border.width</td><td>px→em</td></tr>
 *   <tr><td>borderStyle</td><td>border.style</td><td>直接映射</td></tr>
 *   <tr><td>fillColor</td><td>background.color</td><td>直接映射</td></tr>
 *   <tr><td>fillOpacity</td><td>background.opacity</td><td>0-1直接映射</td></tr>
 *   <tr><td>cornerRadius</td><td>border.radius</td><td>px→em</td></tr>
 *   <tr><td>textAlign</td><td>font.align</td><td>直接映射</td></tr>
 *   <tr><td>width</td><td>layout.width</td><td>直接映射</td></tr>
 *   <tr><td>height</td><td>layout.height</td><td>直接映射</td></tr>
 *   <tr><td>padding</td><td>layout.padding</td><td>直接映射</td></tr>
 *   <tr><td>margin</td><td>layout.margin</td><td>直接映射</td></tr>
 * </table>
 */
public class AxureStyleConverter {
    
    /**
     * 将AxureStyle转换为ood CS属性Map
     * 
     * @param style Axure样式对象（可为null）
     * @return CS属性Map，key为"font.family"等点分格式，value为字符串值
     */
    public Map<String, String> convert(AxureWidgetParser.AxureStyle style) {
        Map<String, String> cs = new LinkedHashMap<>();
        if (style == null) return cs;
        
        // 字体属性
        putIfNotNull(cs, "font.family", style.getFontFamily());
        putIfNotNull(cs, "font.size", pxToEm(style.getFontSize()));
        putIfNotNull(cs, "font.weight", style.getFontWeight());
        putIfNotNull(cs, "font.color", style.getFontColor());
        putIfNotNull(cs, "font.align", style.getTextAlign());
        
        // 边框属性
        putIfNotNull(cs, "border.color", style.getBorderColor());
        putIfNotNull(cs, "border.width", pxToEm(style.getBorderWidth()));
        putIfNotNull(cs, "border.style", style.getBorderStyle());

        // 背景属性
        putIfNotNull(cs, "background.color", style.getFillColor());
        if (style.getFillOpacity() != null) {
            cs.put("background.opacity", String.valueOf(style.getFillOpacity()));
        }

        // 布局属性
        putIfNotNull(cs, "layout.width", String.valueOf(style.getWidth()));
        putIfNotNull(cs, "layout.height", String.valueOf(style.getHeight()));
        putIfNotNull(cs, "layout.padding", style.getPadding());
        putIfNotNull(cs, "layout.margin", style.getMargin());
        
        return cs;
    }
    
    /**
     * 批量转换多个Widget的样式，合并为主组件样式
     * 
     * @param styles Axure样式列表
     * @return 合并后的CS属性Map（取第一个非空样式作为主样式）
     */
    public Map<String, String> convertBatch(java.util.List<AxureWidgetParser.AxureStyle> styles) {
        if (styles == null || styles.isEmpty()) {
            return new LinkedHashMap<>();
        }
        for (AxureWidgetParser.AxureStyle s : styles) {
            if (s != null) {
                return convert(s);
            }
        }
        return new LinkedHashMap<>();
    }
    
    /**
     * 将CS属性Map转换为嵌套Map结构（供JSON序列化）
     * 例如: {"font.family":"Arial"} → {"font":{"family":"Arial"}}
     * 
     * @param cs 扁平CS属性Map
     * @return 嵌套Map结构
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> toNestedMap(Map<String, String> cs) {
        Map<String, Object> nested = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : cs.entrySet()) {
            String[] parts = entry.getKey().split("\\.", 2);
            if (parts.length == 2) {
                String section = parts[0];
                String key = parts[1];
                Object sectionObj = nested.get(section);
                Map<String, String> sectionMap;
                if (sectionObj instanceof Map) {
                    sectionMap = (Map<String, String>) sectionObj;
                } else {
                    sectionMap = new LinkedHashMap<>();
                    nested.put(section, sectionMap);
                }
                sectionMap.put(key, entry.getValue());
            } else {
                nested.put(entry.getKey(), entry.getValue());
            }
        }
        return nested;
    }
    
    private void putIfNotNull(Map<String, String> map, String key, String value) {
        if (value != null && !value.isEmpty() && !"null".equals(value)) {
            map.put(key, value);
        }
    }
    
    /**
     * px值转em（基准16px）
     */
    private String pxToEm(Integer px) {
        if (px == null || px == 0) return null;
        if (px % 16 == 0) {
            return (px / 16) + "em";
        }
        return String.format(java.util.Locale.US, "%.2fem", px / 16.0);
    }
}
