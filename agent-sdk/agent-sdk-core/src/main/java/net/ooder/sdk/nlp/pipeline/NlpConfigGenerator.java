package net.ooder.sdk.nlp.pipeline;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.List;
import java.util.Map;

public interface NlpConfigGenerator {

    String getComponentType();

    String generate(NlpEntityExtraction extraction, Map<String, Object> config);

    Map<String, Object> getCallbackMapping(String componentType);

    String[] getActionMapping(String componentType);

    default JSONObject ensureModuleMeta(JSONObject module) {
        if (!module.containsKey("events")) {
            module.put("events", new JSONObject());
        }
        if (!module.containsKey("Static")) {
            module.put("Static", new JSONObject());
        }
        JSONObject staticObj = module.getJSONObject("Static");
        if (!staticObj.containsKey("viewStyles")) {
            JSONObject viewStyles = new JSONObject();
            viewStyles.put("theme", "default");
            viewStyles.put("zoom", "1");
            viewStyles.put("background-color", "#ffffff");
            staticObj.put("viewStyles", viewStyles);
        }
        if (!module.containsKey("functions")) {
            module.put("functions", new JSONObject());
        }
        if (!module.containsKey("rightFormulas")) {
            module.put("rightFormulas", new JSONArray());
        }
        if (!module.containsKey("required")) {
            module.put("required", new JSONArray());
        }
        if (!module.containsKey("dependencies")) {
            module.put("dependencies", new JSONArray());
        }
        if (!module.containsKey("customAppendStr")) {
            module.put("customAppendStr", "function(parent, subId, left, top){ return false;}");
        }
        Map<String, Object> callbackMapping = getCallbackMapping(getComponentType());
        if (callbackMapping != null && !callbackMapping.isEmpty() && module.containsKey("events")) {
            JSONObject events = module.getJSONObject("events");
            for (Map.Entry<String, Object> entry : callbackMapping.entrySet()) {
                if (!events.containsKey(entry.getKey())) {
                    Object value = entry.getValue();
                    if (value instanceof String) {
                        String callbackStr = (String) value;
                        JSONObject eventObj = parseCallbackToEvent(callbackStr);
                        events.put(entry.getKey(), eventObj);
                    } else if (value instanceof JSONObject) {
                        events.put(entry.getKey(), value);
                    }
                }
            }
        }
        String[] actionMapping = getActionMapping(getComponentType());
        if (actionMapping != null && actionMapping.length > 0) {
            if (!module.containsKey("actionMapping")) {
                module.put("actionMapping", new JSONArray());
            }
            JSONArray actions = module.getJSONArray("actionMapping");
            for (String action : actionMapping) {
                actions.add(action);
            }
        }
        return module;
    }

    default JSONObject parseCallbackToEvent(String callbackStr) {
        JSONObject eventObj = new JSONObject();
        int lastDot = callbackStr.lastIndexOf('.');
        if (lastDot > 0) {
            String eventClass = callbackStr.substring(0, lastDot);
            String eventValue = callbackStr.substring(lastDot + 1);
            eventObj.put("eventValue", eventValue);
            eventObj.put("eventClass", eventClass);
        } else {
            eventObj.put("eventValue", callbackStr);
        }
        eventObj.put("actions", new JSONArray());
        return eventObj;
    }

    default boolean isEnglishName(String name) {
        if (name == null || name.isEmpty()) return false;
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (ch >= 0x4E00 && ch <= 0x9FFF) return false;
        }
        return name.matches(".*[a-zA-Z].*");
    }

    default String chineseToPinyin(String text) {
        if (text == null || text.isEmpty()) return "";
        Object pinyinFormat = createPinyinFormat();
        StringBuilder sb = new StringBuilder();
        boolean hasChinese = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch >= 0x4E00 && ch <= 0x9FFF) {
                hasChinese = true;
                String pinyin = pinyinCharWithFormat(ch, pinyinFormat);
                if (pinyin != null && !pinyin.isEmpty()) {
                    sb.append(pinyin);
                }
            } else if (Character.isLetterOrDigit(ch) || ch == '_') {
                sb.append(ch);
            }
        }
        if (!hasChinese) {
            return text.replaceAll("[^a-zA-Z0-9_]", "");
        }
        String result = sb.toString();
        if (result.isEmpty()) {
            result = "M" + Integer.toHexString(text.hashCode()).replace("-", "N");
        }
        return result;
    }

    default Object createPinyinFormat() {
        // ★ Phase2B保留: pinyin4j为可选第三方依赖，通过反射加载避免硬依赖，无法用SPI替代
        try {
            Class<?> formatClass = Class.forName("net.sourceforge.pinyin4j.format.HanyuPinyinOutputFormat");
            Object format = formatClass.getConstructor().newInstance();
            Class<?> caseTypeClass = Class.forName("net.sourceforge.pinyin4j.format.HanyuPinyinCaseType");
            formatClass.getMethod("setCaseType", caseTypeClass).invoke(format, caseTypeClass.getField("UPPERCASE").get(null));
            Class<?> toneTypeClass = Class.forName("net.sourceforge.pinyin4j.format.HanyuPinyinToneType");
            formatClass.getMethod("setToneType", toneTypeClass).invoke(format, toneTypeClass.getField("WITHOUT_TONE").get(null));
            return format;
        } catch (Exception e) {
            return null;
        }
    }

    default String pinyinCharWithFormat(char ch, Object format) {
        try {
            Class<?> helperClass = Class.forName("net.sourceforge.pinyin4j.PinyinHelper");
            Class<?> formatClass = Class.forName("net.sourceforge.pinyin4j.format.HanyuPinyinOutputFormat");
            String[] pinyins;
            if (format != null) {
                pinyins = (String[]) helperClass.getMethod("toHanyuPinyinStringArray", char.class, formatClass).invoke(null, ch, format);
            } else {
                pinyins = (String[]) helperClass.getMethod("toHanyuPinyinStringArray", char.class).invoke(null, ch);
            }
            if (pinyins != null && pinyins.length > 0) return pinyins[0];
        } catch (Exception ignored) {}
        return "";
    }

    class NlpEntityExtraction {
        private String intent;
        private String componentType;
        private String moduleName;
        private String caption;
        private List<String> fields;
        private Map<String, Object> entities;
        private String originalQuery;
        private String moduleEnglishName;
        private List<String> fieldEnglishNames;

        public NlpEntityExtraction() {}

        public String getIntent() { return intent; }
        public void setIntent(String intent) { this.intent = intent; }
        public String getComponentType() { return componentType; }
        public void setComponentType(String componentType) { this.componentType = componentType; }
        public String getModuleName() { return moduleName; }
        public void setModuleName(String moduleName) { this.moduleName = moduleName; }
        public String getCaption() { return caption; }
        public void setCaption(String caption) { this.caption = caption; }
        public List<String> getFields() { return fields; }
        public void setFields(List<String> fields) { this.fields = fields; }
        public Map<String, Object> getEntities() { return entities; }
        public void setEntities(Map<String, Object> entities) {
            this.entities = entities;
            if (entities != null) {
                if (entities.containsKey("moduleEnglishName") && entities.get("moduleEnglishName") != null) {
                    String en = entities.get("moduleEnglishName").toString();
                    if (!en.isEmpty()) this.moduleEnglishName = en;
                }
                if (entities.containsKey("fieldEnglishNames") && entities.get("fieldEnglishNames") instanceof List) {
                    @SuppressWarnings("unchecked")
                    List<String> fen = (List<String>) entities.get("fieldEnglishNames");
                    if (!fen.isEmpty()) this.fieldEnglishNames = fen;
                }
                if (entities.containsKey("fieldTypes") && entities.get("fieldTypes") instanceof List) {
                    this.entities.put("fieldTypesResolved", true);
                }
            }
        }
        public String getOriginalQuery() { return originalQuery; }
        public void setOriginalQuery(String originalQuery) { this.originalQuery = originalQuery; }
        public String getModuleEnglishName() { return moduleEnglishName; }
        public void setModuleEnglishName(String moduleEnglishName) { this.moduleEnglishName = moduleEnglishName; }
        public List<String> getFieldEnglishNames() { return fieldEnglishNames; }
        public void setFieldEnglishNames(List<String> fieldEnglishNames) { this.fieldEnglishNames = fieldEnglishNames; }

        public String getEffectiveModuleName() {
            return moduleEnglishName != null && !moduleEnglishName.isEmpty() ? moduleEnglishName : moduleName;
        }

        public String getEffectiveFieldName(int index) {
            if (fieldEnglishNames != null && index < fieldEnglishNames.size()) {
                String en = fieldEnglishNames.get(index);
                if (en != null && !en.isEmpty()) return en;
            }
            return fields != null && index < fields.size() ? fields.get(index) : "field" + index;
        }
    }
}
