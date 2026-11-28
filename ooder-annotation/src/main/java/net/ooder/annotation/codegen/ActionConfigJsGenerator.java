package net.ooder.annotation.codegen;

import net.ooder.annotation.action.*;
import net.ooder.annotation.CustomAction;
import net.ooder.annotation.event.ActionType;
import net.ooder.annotation.event.ActionTypeEnum;
import net.ooder.annotation.event.*;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.*;

public class ActionConfigJsGenerator {

    private static final Logger log = LoggerFactory.getLogger(ActionConfigJsGenerator.class);

    private static final List<Class<?>> ACTION_ENUMS = Arrays.asList(
            CustomFormAction.class,
            CustomTreeGridAction.class,
            CustomTreeAction.class,
            CustomGalleryAction.class,
            CustomFieldAction.class,
            CustomPageAction.class,
            CustomModuleAction.class,
            CustomGlobalAction.class,
            CustomMQTTAction.class,
            CustomAPICallerAction.class,
            CustomDataBinderAction.class,
            CustomTimerAction.class,
            CustomMessageServiceAction.class,
            CustomTabsAction.class,
            CustomMsgAction.class,
            CustomDynModuleAction.class,
            CustomMethodCallAction.class,
            CustomLoadClassAction.class,
            OnContextPageAction.class,
            LocalTreeAction.class,
            CustomRADAction.class,
            BPMAPIAction.class
    );

    private static final List<Class<?>> CALLBACK_ENUMS = Arrays.asList(
            FormCallBack.class,
            TreeCallBack.class,
            FieldCallBack.class,
            GridCallBack.class,
            APICallBack.class,
            DataCallBack.class,
            CustomCallBack.class,
            CustomBeforInvoke.class,
            CustomBeforData.class,
            CustomOnData.class,
            CustomOnError.class,
            CustomOnExecueSuccess.class,
            CustomOnExecueError.class
    );

    private static final Map<String, String> CALLBACK_TO_COMPONENT = new LinkedHashMap<>();
    static {
        CALLBACK_TO_COMPONENT.put("FormCallBack", "FORMCONFIG");
        CALLBACK_TO_COMPONENT.put("TreeCallBack", "TREECONFIG");
        CALLBACK_TO_COMPONENT.put("FieldCallBack", "FIELDCONFIG");
        CALLBACK_TO_COMPONENT.put("GridCallBack", "GRIDCONFIG");
        CALLBACK_TO_COMPONENT.put("APICallBack", "APICALLER");
        CALLBACK_TO_COMPONENT.put("DataCallBack", "DATABINDER");
        CALLBACK_TO_COMPONENT.put("CustomCallBack", "PAGE");
        CALLBACK_TO_COMPONENT.put("CustomBeforInvoke", "PAGE");
        CALLBACK_TO_COMPONENT.put("CustomBeforData", "PAGE");
        CALLBACK_TO_COMPONENT.put("CustomOnData", "PAGE");
        CALLBACK_TO_COMPONENT.put("CustomOnError", "PAGE");
        CALLBACK_TO_COMPONENT.put("CustomOnExecueSuccess", "PAGE");
        CALLBACK_TO_COMPONENT.put("CustomOnExecueError", "PAGE");
    }

    private static final List<Class<? extends Enum<?>>> METHOD_ENUMS = Arrays.asList(
            FormMethod.class,
            TreeGridMethod.class,
            TreeViewMethod.class,
            GalleryMethod.class,
            TabsMethod.class,
            DialogMethod.class,
            PanelMethod.class,
            MQTTMethod.class,
            APICallerMethod.class,
            DataBinderMethod.class,
            TimerMethod.class,
            MessageServiceMethod.class,
            AudioMethod.class,
            AnimBinderMethod.class,
            FileUploadMethod.class,
            PageBarMethod.class,
            TreeBarMethod.class,
            CustomModuleMethod.class,
            CustomAPIMethod.class,
            CustomMsgMethod.class,
            CustomTreeMethod.class,
            CustomGlobalMethod.class,
            CustomMQTTMethod.class,
            EChartsMethod.class,
            FusionChartsXTMethod.class,
            VideoMethod.class,
            ProgressBarMethod.class,
            InputMethod.class,
            ComboInputMethod.class,
            CheckBoxMethod.class,
            SliderMethod.class,
            LabelMethod.class,
            ImageMethod.class,
            RichEditorMethod.class,
            DatePickerMethod.class,
            ColorPickerMethod.class,
            ButtonLayoutMethod.class,
            FormLayoutMethod.class,
            MenuBarMethod.class,
            ToolBarMethod.class,
            UIMethod.class,
            ListMethod.class,
            ModuleMethod.class,
            DragDropMethod.class,
            ResizerMethod.class,
            EventMethod.class,
            FoldingTabsMethod.class,
            FoldingListMethod.class,
            ButtonViewsMethod.class
    );

    private static final Map<String, String> ACTION_TO_COMPONENT = new LinkedHashMap<>();
    static {
        ACTION_TO_COMPONENT.put("CustomFormAction", "FORMCONFIG");
        ACTION_TO_COMPONENT.put("CustomTreeGridAction", "GRIDCONFIG");
        ACTION_TO_COMPONENT.put("CustomTreeAction", "TREECONFIG");
        ACTION_TO_COMPONENT.put("CustomGalleryAction", "GALLERYCONFIG");
        ACTION_TO_COMPONENT.put("CustomFieldAction", "FIELDCONFIG");
        ACTION_TO_COMPONENT.put("CustomPageAction", "PAGE");
        ACTION_TO_COMPONENT.put("CustomModuleAction", "MODULE");
        ACTION_TO_COMPONENT.put("CustomGlobalAction", "GLOBAL");
        ACTION_TO_COMPONENT.put("CustomMQTTAction", "MQTT");
        ACTION_TO_COMPONENT.put("CustomAPICallerAction", "APICALLER");
        ACTION_TO_COMPONENT.put("CustomDataBinderAction", "DATABINDER");
        ACTION_TO_COMPONENT.put("CustomTimerAction", "TIMER");
        ACTION_TO_COMPONENT.put("CustomMessageServiceAction", "MESSAGESERVICE");
        ACTION_TO_COMPONENT.put("CustomTabsAction", "TABS");
        ACTION_TO_COMPONENT.put("CustomMsgAction", "MSG");
        ACTION_TO_COMPONENT.put("CustomDynModuleAction", "DYNMODULE");
        ACTION_TO_COMPONENT.put("CustomMethodCallAction", "METHODCALL");
        ACTION_TO_COMPONENT.put("CustomLoadClassAction", "LOADCLASS");
        ACTION_TO_COMPONENT.put("OnContextPageAction", "CONTEXTPAGE");
        ACTION_TO_COMPONENT.put("LocalTreeAction", "LOCALTREE");
        ACTION_TO_COMPONENT.put("CustomRADAction", "RAD");
        ACTION_TO_COMPONENT.put("BPMAPIAction", "BPMAPI");
    }

    public static void main(String[] args) {
        String outputPath = args.length > 0 ? args[0] :
                "src/main/resources/static/RAD/ActionsEditor/ActionConfigEnums.js";

        log.info("=== ActionConfigJsGenerator ===");
        log.info("Output path: {}", outputPath);

        String versionHash = computeVersionHash();

        StringBuilder sb = new StringBuilder();
        sb.append("// Auto-generated by ActionConfigJsGenerator - DO NOT EDIT\n");
        sb.append("// Generated at: ").append(new Date()).append("\n");
        sb.append("// Version: ").append(versionHash).append("\n\n");
        sb.append("RAD.ActionConfigEnums = {\n");

        sb.append("    _version: '").append(versionHash).append("',\n\n");

        sb.append("    actions: {\n");
        for (Class<?> enumClass : ACTION_ENUMS) {
            appendActionEnum(sb, enumClass);
        }
        sb.append("    },\n\n");

        sb.append("    methods: {\n");
        for (Class<? extends Enum<?>> methodEnum : METHOD_ENUMS) {
            appendMethodEnum(sb, methodEnum);
        }
        sb.append("    },\n\n");

        sb.append("    actionToComponent: {\n");
        for (Map.Entry<String, String> entry : ACTION_TO_COMPONENT.entrySet()) {
            sb.append("        ").append(entry.getKey()).append(": '").append(entry.getValue()).append("',\n");
        }
        sb.append("    },\n\n");

        sb.append("    callbacks: {\n");
        for (Class<?> callbackClass : CALLBACK_ENUMS) {
            appendCallbackEnum(sb, callbackClass);
        }
        sb.append("    },\n\n");

        sb.append("    callbackToComponent: {\n");
        for (Map.Entry<String, String> entry : CALLBACK_TO_COMPONENT.entrySet()) {
            sb.append("        ").append(entry.getKey()).append(": '").append(entry.getValue()).append("',\n");
        }
        sb.append("    },\n\n");

        sb.append("    typeToCat: {\n");
        sb.append("        page: 'con',\n");
        sb.append("        control: 'con',\n");
        sb.append("        module: 'callcb',\n");
        sb.append("        otherModuleCall: 'callcb',\n");
        sb.append("        other: 'callcb',\n");
        sb.append("        msg: 'msg',\n");
        sb.append("        var: 'var',\n");
        sb.append("        callback: 'callcb',\n");
        sb.append("        undefined: 'none'\n");
        sb.append("    },\n\n");

        sb.append("    catToType: {\n");
        sb.append("        none: 'undefined',\n");
        sb.append("        prop: 'control',\n");
        sb.append("        con: 'control',\n");
        sb.append("        mix: 'control',\n");
        sb.append("        callcb: 'other',\n");
        sb.append("        setcb: 'other',\n");
        sb.append("        fmsg: 'msg',\n");
        sb.append("        msg: 'msg',\n");
        sb.append("        log: 'other',\n");
        sb.append("        url: 'other',\n");
        sb.append("        var: 'var',\n");
        sb.append("        json: 'other',\n");
        sb.append("        data: 'other',\n");
        sb.append("        animate: 'control',\n");
        sb.append("        selfile: 'other',\n");
        sb.append("        datatransfer: 'other',\n");
        sb.append("        switch: 'other'\n");
        sb.append("    }\n");

        sb.append("};\n\n");

        sb.append("if (RAD.ActionConfig && RAD.ActionConfig.overrides) {\n");
        sb.append("    var _overrides = RAD.ActionConfig.overrides;\n");
        sb.append("    if (_overrides.actions) {\n");
        sb.append("        for (var k in _overrides.actions) {\n");
        sb.append("            if (_overrides.actions.hasOwnProperty(k)) {\n");
        sb.append("                RAD.ActionConfigEnums.actions[k] = _overrides.actions[k];\n");
        sb.append("            }\n");
        sb.append("        }\n");
        sb.append("    }\n");
        sb.append("    if (_overrides.methods) {\n");
        sb.append("        for (var k in _overrides.methods) {\n");
        sb.append("            if (_overrides.methods.hasOwnProperty(k)) {\n");
        sb.append("                RAD.ActionConfigEnums.methods[k] = _overrides.methods[k];\n");
        sb.append("            }\n");
        sb.append("        }\n");
        sb.append("    }\n");
        sb.append("}\n");

        try {
            File file = new File(outputPath);
            file.getParentFile().mkdirs();
            try (java.io.OutputStreamWriter writer = new java.io.OutputStreamWriter(
                    new java.io.FileOutputStream(file), "UTF-8")) {
                writer.write(sb.toString());
            }
            log.info("Generated: {}", file.getAbsolutePath());
            log.info("Total action enums: {}", ACTION_ENUMS.size());
            log.info("Total method enums: {}", METHOD_ENUMS.size());
        } catch (IOException e) {
            log.error("Error writing file: {}", e.getMessage());
            e.printStackTrace();
        }
    }

    private static String computeVersionHash() {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            for (Class<?> enumClass : ACTION_ENUMS) {
                md.update(enumClass.getName().getBytes("UTF-8"));
                for (Object enumObj : enumClass.getEnumConstants()) {
                    md.update(((Enum<?>) enumObj).name().getBytes("UTF-8"));
                }
            }
            for (Class<? extends Enum<?>> methodEnum : METHOD_ENUMS) {
                md.update(methodEnum.getName().getBytes("UTF-8"));
                for (Enum<?> e : methodEnum.getEnumConstants()) {
                    md.update(e.name().getBytes("UTF-8"));
                }
            }
            byte[] digest = md.digest();
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 8 && i < digest.length; i++) {
                hex.append(String.format("%02x", digest[i]));
            }
            return hex.toString();
        } catch (Exception e) {
            return Long.toHexString(System.currentTimeMillis());
        }
    }

    private static void appendCaptions(StringBuilder sb) {
        Map<String, String> captions = new LinkedHashMap<>();
        for (Class<?> enumClass : ACTION_ENUMS) {
            for (Object enumObj : enumClass.getEnumConstants()) {
                Enum<?> enumConstant = (Enum<?>) enumObj;
                ActionType action = (ActionType) enumConstant;
                String key = enumConstant.name().toLowerCase();
                if (!captions.containsKey(key)) {
                    captions.put(key, action.getDesc());
                }
            }
        }
        for (Map.Entry<String, String> entry : captions.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (key.contains("-") || key.equals("global") || key.equals("constant") ||
                key.equals("page.properties") || key.equals("call") || key.equals("set") ||
                key.equals("log") || key.equals("alert")) {
                sb.append("            \"").append(key).append("\": \"").append(value).append("\",\n");
            } else {
                sb.append("            ").append(key).append(": \"").append(value).append("\",\n");
            }
        }
    }

    private static void appendConditionSymbols(StringBuilder sb) {
        String[][] symbols = {
                {"defined", "$(RAD.action.symbol.defined)"},
                {"undefined", "$(RAD.action.symbol.undefined)"},
                {"empty", "$(RAD.action.symbol.Is empty)"},
                {"non-empty", "$(RAD.action.symbol.Is not empty)"},
                {"=", "$(RAD.action.symbol.is)"},
                {"!=", "$(RAD.action.symbol.is not)"},
                {">", "$(RAD.action.symbol.>)"},
                {"<", "$(RAD.action.symbol.<)"},
                {">=", "$(RAD.action.symbol.>=)"},
                {"<=", "$(RAD.action.symbol.<=)"},
                {"include", "$(RAD.action.symbol.Contains)"},
                {"exclude", "$(RAD.action.symbol.Does't Contain)"},
                {"start", "$(RAD.action.symbol.Starts With)"},
                {"end", "$(RAD.action.symbol.Ends With)"},
                {"objhaskey", "$(RAD.action.symbol.Object contains key)"},
                {"objnokey", "$(RAD.action.symbol.Object no key)"},
                {"arrhasvalue", "$(RAD.action.symbol.Array contains value)"},
                {"arrnovalue", "$(RAD.action.symbol.Array no value)"},
                {"objarrhaskey", "$(RAD.action.symbol.Items contains id)"},
                {"objarrnokey", "$(RAD.action.symbol.Items no id)"}
        };
        for (String[] sym : symbols) {
            sb.append("        { id: \"").append(sym[0]).append("\", caption: \"").append(sym[1]).append("\" }");
            if (sym != symbols[symbols.length - 1]) sb.append(",");
            sb.append("\n");
        }
    }

    @SuppressWarnings("unchecked")
    private static void appendActionEnum(StringBuilder sb, Class<?> enumClass) {
        String enumName = enumClass.getSimpleName();
        sb.append("        ").append(enumName).append(": {\n");

        Object[] constants = enumClass.getEnumConstants();
        for (int i = 0; i < constants.length; i++) {
            ActionType action = (ActionType) constants[i];
            String name = ((Enum<?>) constants[i]).name();

            sb.append("            ").append(name).append(": {");
            sb.append(" desc: \"").append(escapeJs(action.getDesc())).append("\"");
            sb.append(", type: \"").append(action.getActionType().name()).append("\"");
            sb.append(", target: \"").append(escapeJs(action.getTarget())).append("\"");

            String method = action.getMethod() != null ? action.getMethod().getType() : null;
            if (method != null) sb.append(", method: \"").append(method).append("\"");

            String[] args = action.getArgs();
            if (args != null && args.length > 0) {
                sb.append(", args: [");
                for (int j = 0; j < args.length; j++) {
                    if (j > 0) sb.append(", ");
                    sb.append("\"").append(escapeJs(args[j])).append("\"");
                }
                sb.append("]");
            }

            Boolean ret = action.get_return();
            if (ret != null) sb.append(", _return: ").append(ret);

            String expr = action.getExpression();
            if (expr != null) sb.append(", expression: \"").append(escapeJs(expr)).append("\"");

            String redirection = action.getRedirection();
            if (redirection != null) sb.append(", redirection: \"").append(escapeJs(redirection)).append("\"");

            sb.append(" }");
            if (i < constants.length - 1) sb.append(",");
            sb.append("\n");
        }

        sb.append("        },\n");
    }

    private static void appendMethodEnum(StringBuilder sb, Class<? extends Enum<?>> methodEnum) {
        String enumName = methodEnum.getSimpleName();
        sb.append("        ").append(enumName).append(": {\n");

        Enum<?>[] constants = methodEnum.getEnumConstants();
        for (int i = 0; i < constants.length; i++) {
            String name = constants[i].name();
            sb.append("            ").append(name).append(": {");

            try {
                java.lang.reflect.Method getTypeMethod = methodEnum.getMethod("getType");
                String type = (String) getTypeMethod.invoke(constants[i]);
                sb.append(" type: \"").append(escapeJs(type)).append("\"");
            } catch (Exception e) {
                // skip
            }

            try {
                java.lang.reflect.Method getNameMethod = methodEnum.getMethod("getName");
                String nameVal = (String) getNameMethod.invoke(constants[i]);
                sb.append(", name: \"").append(escapeJs(nameVal)).append("\"");
            } catch (Exception e) {
                // skip
            }

            try {
                java.lang.reflect.Method getParamsMethod = methodEnum.getMethod("getParameters");
                String[] params = (String[]) getParamsMethod.invoke(constants[i]);
                if (params != null && params.length > 0) {
                    sb.append(", parameters: [");
                    for (int j = 0; j < params.length; j++) {
                        if (j > 0) sb.append(", ");
                        sb.append("\"").append(escapeJs(params[j])).append("\"");
                    }
                    sb.append("]");
                }
            } catch (Exception e) {
                // skip
            }

            sb.append(" }");
            if (i < constants.length - 1) sb.append(",");
            sb.append("\n");
        }

        sb.append("        },\n");
    }

    private static String escapeJs(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "");
    }

    private static void appendCallbackEnum(StringBuilder sb, Class<?> callbackClass) {
        String enumName = callbackClass.getSimpleName();
        sb.append("        ").append(enumName).append(": {\n");

        Object[] constants = callbackClass.getEnumConstants();
        for (int i = 0; i < constants.length; i++) {
            Enum<?> enumConstant = (Enum<?>) constants[i];
            String name = enumConstant.name();
            APIEvent apiEvent = (APIEvent) enumConstant;

            sb.append("            ").append(name).append(": {");
            sb.append(" desc: \"").append(escapeJs(apiEvent.desc())).append("\"");
            sb.append(", event: \"").append(apiEvent.event().name()).append("\"");

            CustomAction[] actions = apiEvent.actions();
            if (actions != null && actions.length > 0) {
                sb.append(", actions: [");
                for (int j = 0; j < actions.length; j++) {
                    if (j > 0) sb.append(", ");
                    sb.append("\"").append(actions[j].getClass().getSimpleName()).append(".").append(((Enum<?>)actions[j]).name()).append("\"");
                }
                sb.append("]");
            }

            String eventReturn = apiEvent.eventReturn();
            if (eventReturn != null && !eventReturn.isEmpty() && !eventReturn.equals("{true}")) {
                sb.append(", eventReturn: \"").append(escapeJs(eventReturn)).append("\"");
            }

            sb.append(" }");
            if (i < constants.length - 1) sb.append(",");
            sb.append("\n");
        }

        sb.append("        },\n");
    }
}
