package net.ooder.annotation.codegen;

import net.ooder.annotation.ui.ComponentBaseType;
import net.ooder.annotation.ui.ComponentType;
import net.ooder.annotation.ui.ModuleViewType;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.*;

public class MobileSchemaGenerator {

    private static final Logger log = LoggerFactory.getLogger(MobileSchemaGenerator.class);

    private static final String OUTPUT_PATH = System.getProperty("mobile.schema.output",
            "../../ooder-pro/src/main/resources/static/ood/js/MobileSchema.js");

    private static final Set<String> MOBILE_COMPONENT_TYPES = new LinkedHashSet<>(Arrays.asList(
            "MBUTTON", "MINPUT", "MLIST", "MSWITCH",
            "MPANEL", "MLAYOUT", "MGRID",
            "MNAVBAR", "MTABBAR", "MDRAWER",
            "MTOAST", "MMODAL", "MACTIONSHEET",
            "MFORM", "MCARD", "MAVATAR", "MBADGE", "MPICKER"
    ));

    private static final Set<String> MOBILE_MODULE_VIEW_TYPES = new LinkedHashSet<>(Arrays.asList(
            "MGRIDCONFIG", "MFORMCONFIG", "MTREECONFIG", "MBUTTONVIEWSCONFIG"
    ));

    private static final Map<String, String> COMPONENT_CATEGORY = new LinkedHashMap<>();
    static {
        COMPONENT_CATEGORY.put("MBUTTON", "action");
        COMPONENT_CATEGORY.put("MINPUT", "input");
        COMPONENT_CATEGORY.put("MLIST", "display");
        COMPONENT_CATEGORY.put("MSWITCH", "input");
        COMPONENT_CATEGORY.put("MPANEL", "layout");
        COMPONENT_CATEGORY.put("MLAYOUT", "layout");
        COMPONENT_CATEGORY.put("MGRID", "display");
        COMPONENT_CATEGORY.put("MNAVBAR", "navigation");
        COMPONENT_CATEGORY.put("MTABBAR", "navigation");
        COMPONENT_CATEGORY.put("MDRAWER", "navigation");
        COMPONENT_CATEGORY.put("MTOAST", "feedback");
        COMPONENT_CATEGORY.put("MMODAL", "feedback");
        COMPONENT_CATEGORY.put("MACTIONSHEET", "feedback");
        COMPONENT_CATEGORY.put("MFORM", "form");
        COMPONENT_CATEGORY.put("MCARD", "display");
        COMPONENT_CATEGORY.put("MAVATAR", "display");
        COMPONENT_CATEGORY.put("MBADGE", "display");
        COMPONENT_CATEGORY.put("MPICKER", "form");
    }

    private static final Map<String, String[]> COMPONENT_PROPERTIES = new LinkedHashMap<>();
    static {
        COMPONENT_PROPERTIES.put("MBUTTON", new String[]{"text", "type", "size", "block", "loading", "disabled", "icon", "shape", "ghost", "onClick", "onLongPress"});
        COMPONENT_PROPERTIES.put("MINPUT", new String[]{"value", "type", "placeholder", "maxLength", "disabled", "readonly", "clearable", "showPassword", "autoFocus", "onChange", "onFocus", "onBlur", "onConfirm"});
        COMPONENT_PROPERTIES.put("MLIST", new String[]{"data", "pullRefresh", "loadMore", "selectable", "virtualList", "onItemClick", "onItemLongPress", "onPullRefresh", "onLoadMore"});
        COMPONENT_PROPERTIES.put("MSWITCH", new String[]{"value", "disabled", "size", "onChange"});
        COMPONENT_PROPERTIES.put("MPANEL", new String[]{"title", "collapsible", "collapsed"});
        COMPONENT_PROPERTIES.put("MLAYOUT", new String[]{"direction", "wrap", "justify", "align", "gap"});
        COMPONENT_PROPERTIES.put("MGRID", new String[]{"columns", "dataUrl", "rowHeight", "showHeader", "onSwipeUp", "onSwipeDown", "onSwipeRight", "onEditor"});
        COMPONENT_PROPERTIES.put("MNAVBAR", new String[]{"title", "showBack", "backText", "rightText", "fixed", "onBack", "onRightClick"});
        COMPONENT_PROPERTIES.put("MTABBAR", new String[]{"items", "activeTab", "position", "onTabChange"});
        COMPONENT_PROPERTIES.put("MDRAWER", new String[]{"visible", "placement", "width", "height", "mask", "maskClosable", "onClose"});
        COMPONENT_PROPERTIES.put("MTOAST", new String[]{"message", "type", "duration", "position"});
        COMPONENT_PROPERTIES.put("MMODAL", new String[]{"visible", "title", "content", "showCancel", "cancelText", "confirmText", "mask", "maskClosable", "onCancel", "onConfirm"});
        COMPONENT_PROPERTIES.put("MACTIONSHEET", new String[]{"visible", "actions", "cancelText", "title", "onSelect", "onCancel"});
        COMPONENT_PROPERTIES.put("MFORM", new String[]{"fields", "layout", "labelPosition", "dataUrl", "saveUrl", "searchUrl", "onSubmit", "onReset", "onLoad", "onSave"});
        COMPONENT_PROPERTIES.put("MCARD", new String[]{"title", "content", "extra", "cover", "bordered", "shadow", "onClick", "onActionClick"});
        COMPONENT_PROPERTIES.put("MAVATAR", new String[]{"src", "alt", "size", "shape", "fallback", "onClick"});
        COMPONENT_PROPERTIES.put("MBADGE", new String[]{"count", "maxCount", "showZero", "dot", "color"});
        COMPONENT_PROPERTIES.put("MPICKER", new String[]{"visible", "options", "value", "placeholder", "title", "multiple", "searchable", "onChange", "onConfirm", "onCancel"});
    }

    private static final Map<String, String> VIEW_TYPE_MAP = new LinkedHashMap<>();
    static {
        VIEW_TYPE_MAP.put("MGRIDCONFIG", "MOBILEGRID");
        VIEW_TYPE_MAP.put("MFORMCONFIG", "MOBILEFORM");
        VIEW_TYPE_MAP.put("MTREECONFIG", "MOBILETREE");
        VIEW_TYPE_MAP.put("MBUTTONVIEWSCONFIG", "MOBILELAYOUT");
    }

    public static void main(String[] args) {
        try {
            String outputPath = OUTPUT_PATH;
            if (args != null && args.length > 0 && args[0] != null && !args[0].isEmpty()) {
                outputPath = args[0];
            }
            log.info("[MobileSchemaGenerator] Starting generation...");
            String js = generate();
            writeOutput(js, outputPath);
            log.info("[MobileSchemaGenerator] Generation complete: {}", outputPath);
        } catch (Exception e) {
            log.error("[MobileSchemaGenerator] Error: {}", e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }

    public static String generate() throws Exception {
        StringBuilder sb = new StringBuilder();

        String contentBody = generateContentBody();
        String hash = md5(contentBody);

        sb.append("/*!\n");
        sb.append(" * MobileSchema - Auto-generated by MobileSchemaGenerator\n");
        sb.append(" * Do not edit manually - changes will be overwritten\n");
        sb.append(" * Version: ").append(hash, 0, 8).append("\n");
        sb.append(" */\n\n");
        sb.append("RAD.MobileSchema = {\n");
        sb.append("    _version: '").append(hash).append("',\n\n");
        sb.append(contentBody);
        sb.append("};\n");

        return sb.toString();
    }

    private static String generateContentBody() {
        StringBuilder sb = new StringBuilder();

        sb.append("    components: {\n");
        ComponentType[] types = ComponentType.values();
        boolean first = true;
        for (ComponentType ct : types) {
            String name = ct.name();
            if (!MOBILE_COMPONENT_TYPES.contains(name)) continue;
            if (!first) sb.append(",\n");
            first = false;
            sb.append("        ").append(name).append(": {\n");
            sb.append("            className: '").append(ct.getClassName()).append("',\n");
            sb.append("            type: '").append(ct.getType()).append("',\n");
            sb.append("            caption: '").append(ct.getName()).append("',\n");
            sb.append("            baseTypes: [");
            ComponentBaseType[] baseTypes = ct.getBaseType();
            for (int i = 0; i < baseTypes.length; i++) {
                if (i > 0) sb.append(", ");
                sb.append("'").append(baseTypes[i].name()).append("'");
            }
            sb.append("],\n");
            sb.append("            category: '").append(COMPONENT_CATEGORY.getOrDefault(name, "other")).append("',\n");
            sb.append("            icon: '").append(ct.getImageClass() != null ? ct.getImageClass() : "").append("',\n");
            String[] props = COMPONENT_PROPERTIES.get(name);
            if (props != null) {
                sb.append("            properties: [");
                for (int i = 0; i < props.length; i++) {
                    if (i > 0) sb.append(", ");
                    sb.append("'").append(props[i]).append("'");
                }
                sb.append("]\n");
            } else {
                sb.append("            properties: []\n");
            }
            sb.append("        }");
        }
        sb.append("\n    },\n\n");

        sb.append("    moduleViews: {\n");
        ModuleViewType[] viewTypes = ModuleViewType.values();
        first = true;
        for (ModuleViewType mvt : viewTypes) {
            String name = mvt.name();
            if (!MOBILE_MODULE_VIEW_TYPES.contains(name)) continue;
            if (!first) sb.append(",\n");
            first = false;
            sb.append("        ").append(name).append(": {\n");
            sb.append("            name: '").append(mvt.getName() != null ? mvt.getName() : name).append("',\n");
            sb.append("            viewType: '").append(VIEW_TYPE_MAP.getOrDefault(name, "")).append("'\n");
            sb.append("        }");
        }
        sb.append("\n    },\n\n");

        sb.append("    componentToView: {\n");
        sb.append("        MGRID: 'MGRIDCONFIG',\n");
        sb.append("        MFORM: 'MFORMCONFIG',\n");
        sb.append("        MPANEL: 'MFORMCONFIG',\n");
        sb.append("        MNAVBAR: 'MBUTTONVIEWSCONFIG',\n");
        sb.append("        MTABBAR: 'MBUTTONVIEWSCONFIG'\n");
        sb.append("    },\n\n");

        sb.append("    categories: {\n");
        Map<String, List<String>> catMap = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : COMPONENT_CATEGORY.entrySet()) {
            catMap.computeIfAbsent(entry.getValue(), k -> new ArrayList<>()).add(entry.getKey());
        }
        first = true;
        for (Map.Entry<String, List<String>> entry : catMap.entrySet()) {
            if (!first) sb.append(",\n");
            first = false;
            sb.append("        ").append(entry.getKey()).append(": [");
            for (int i = 0; i < entry.getValue().size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append("'").append(entry.getValue().get(i)).append("'");
            }
            sb.append("]");
        }
        sb.append("\n    }\n");

        return sb.toString();
    }

    private static String md5(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(input.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b & 0xff));
            }
            return sb.toString();
        } catch (Exception e) {
            return "unknown";
        }
    }

    private static void writeOutput(String content, String path) throws IOException {
        File file = new File(path);
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        try (FileWriter writer = new FileWriter(file)) {
            writer.write(content);
        }
    }
}
