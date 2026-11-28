package net.ooder.scene.step;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import net.ooder.scene.core.secure.SceneEngineHolder;
import net.ooder.scene.skill.llm.LlmProvider;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.sdk.nlp.context.skill.EntityResult;
import net.ooder.sdk.nlp.context.skill.IntentResult;
import net.ooder.sdk.nlp.pipeline.NlpPipelineStep;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.ooder.sdk.llm.tool.impl.ExtensionPointRegistry;

public class EntityResolutionStep implements NlpPipelineStep {

    private static final Logger log = LoggerFactory.getLogger(EntityResolutionStep.class);
    private static final ObjectMapper mapper = new ObjectMapper();

    @Override
    public String getStepName() {
        return "entity_resolution";
    }

    @Override
    public int getOrder() {
        return 22;
    }

    @Override
    public boolean isEnabled(PipelineContext context) {
        return true;
    }

    @Override
    public PipelineResult execute(PipelineContext context, PipelineResult previousResult) {
        String query = context.getQuery();
        String moduleName = previousResult.getModuleName();
        String caption = previousResult.getCaption();
        String componentType = previousResult.getComponentType();
        List<String> fields = previousResult.getEntityResult().getFieldsAsString();

        LlmProvider provider = getLlmProvider(context);
        if (provider == null) {
            log.warn("[EntityResolutionStep] LlmProvider 不可用，跳过实体解析");
            return previousResult;
        }

        EntityResult entityResult = previousResult.getEntityResult();
        if (entityResult.getEntities() != null
                && Boolean.TRUE.equals(entityResult.getEntities().get("entityResolutionApplied"))) {
            log.info("[EntityResolutionStep] 实体解析已完成，跳过重复执行");
            return previousResult;
        }

        try {
            String buildLevel = context.getBuildLevel();
            String prompt = buildResolutionPrompt(query, moduleName, caption, componentType, fields, buildLevel);
            log.info("[EntityResolutionStep] 提交LLM实体解析: query='{}', moduleName='{}', componentType={}",
                    query, moduleName, componentType);

            String llmResponse = provider.complete(null, prompt, null);
            if (llmResponse == null || llmResponse.trim().isEmpty()) {
                log.warn("[EntityResolutionStep] LLM返回空响应");
                return previousResult;
            }

            applyResolution(previousResult, llmResponse, query);
            log.info("[EntityResolutionStep] 实体解析完成: moduleEnglishName='{}', fieldEnglishNames={}, apiBaseUrl='{}'",
                    previousResult.getEntityResult().getModuleEnglishName(),
                    previousResult.getEntityResult().getFieldEnglishNames(),
                    previousResult.getEntityResult().getApiBaseUrl());

        } catch (Exception e) {
            log.error("[EntityResolutionStep] 实体解析失败: {}", e.getMessage(), e);
        }

        return previousResult;
    }

    private String buildResolutionPrompt(String query, String moduleName, String caption,
                                         String componentType, List<String> fields, String buildLevel) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是一个专业的软件架构师。请根据用户的自然语言描述，为UI组件提取完整的实体定义信息。\n\n");
        sb.append("用户描述: ").append(query).append("\n");
        if (moduleName != null) sb.append("当前模块名: ").append(moduleName).append("\n");
        if (caption != null) sb.append("当前标题: ").append(caption).append("\n");
        if (componentType != null) sb.append("组件类型: ").append(componentType).append("\n");
        if (fields != null && !fields.isEmpty()) sb.append("当前字段列表: ").append(fields).append("\n");
        if (buildLevel != null) sb.append("构建级别(BuildLevel): ").append(buildLevel).append("\n");

        sb.append("\n请返回一个JSON对象，包含以下字段：\n");
        sb.append("{\n");
        sb.append("  \"moduleEnglishName\": \"模块英文名（PascalCase，如EmployeeManagement、CustomerInfoForm）\",\n");
        sb.append("  \"caption\": \"显示标题（中文，完整语义，如'客户信息表单'）\",\n");
        sb.append("  \"componentType\": \"组件类型（确认：Form/TreeGrid/Tree/ECharts/Gallery/NavTree/Layout/SVGPaper）\",\n");
        sb.append("  \"shouldDecompose\": false,\n");
        sb.append("  \"fields\": [{\"name\": \"字段中文名\", \"englishName\": \"FieldEnglishName\", \"fieldType\": \"Input\"，\"inputType\": \"输入辅助类型(如date/number/combobox等，仅fieldType=COMBOINPUT时需要)\"}],\n");
        sb.append("  \"apiBaseUrl\": \"/api/data/moduleEnglishName\",\n");
        sb.append("  \"subModules\": []\n");
        if ("DDD".equalsIgnoreCase(buildLevel)) {
            sb.append("  \"relationships\": [{\"name\": \"关联名称\", \"type\": \"OneToMany/ManyToOne/OneToOne/ManyToMany\", \"target\": \"TargetModuleEnglishName\", \"foreignKey\": \"ForeignKeyEnglishName\"}]\n");
        }
        sb.append("}\n\n");

        sb.append("严格要求：\n");
        sb.append("1. moduleEnglishName 必须是有语义的英文PascalCase命名，绝对不要用拼音！\n");
        sb.append("   正确示例: EmployeeManagement, CustomerInfo, OrderList, ProductCatalog, NavigationTree\n");
        sb.append("   错误示例: Yuangongguanlixitong(拼音), Dingdanliebiao(拼音), Khxxx(无意义缩写)\n");
        sb.append("   如果无法确定英文名，请使用简短但准确的英文词组合，如 EmpMgmt, CustInfo\n");
        sb.append("2. fields 是字段对象数组，每个字段包含name(中文名)、englishName(英文PascalCase)、fieldType(组件类型)\n");
        sb.append("3. fieldType 可选值: Input, COMBOINPUT（日期/时间/数字/电话/邮箱/下拉等复合输入）, TextArea, RichEditor, Checkbox, HiddenInput\n");
        sb.append("4. 字段推断规则: 姓名/名称→Input, 日期→COMBOINPUT(inputType=date), 时间→COMBOINPUT(inputType=time), 状态/类型/部门/性别/优先级→COMBOINPUT(inputType=combobox), 描述/备注/原因/地址→TextArea, 数量/金额/年龄→COMBOINPUT(inputType=number), 电话/手机→COMBOINPUT(inputType=text), 邮箱/邮件→COMBOINPUT(inputType=text), 是否/开关→Checkbox\n");
        sb.append("5. caption 必须是完整的中文描述\n");
        sb.append("6. apiBaseUrl 必须是纯英文路径，格式为 /api/data/{moduleEnglishName}，不要包含任何中文字符\n");
        sb.append("7. shouldDecompose: 只有当用户明确要求多个独立模块（如'创建一个员工管理系统，包含员工列表和请假表单'）时才为true；如果只是字段枚举（如'包含姓名、电话、地址、邮箱'）则为false\n");
        sb.append("8. subModules: 仅当shouldDecompose=true时填写，每个子模块结构与主模块相同（含name/englishName/componentType/fields/apiBaseUrl）\n");
        if ("DDD".equalsIgnoreCase(buildLevel)) {
            sb.append("9. relationships: 当BuildLevel为DDD时必须填写，描述本模块与其他模块之间的领域关联关系，每个关联包含name(关联中文名)、type(关联类型: OneToMany/ManyToOne/OneToOne/ManyToMany)、target(目标模块英文名PascalCase)、foreignKey(外键字段英文名)\n");
            sb.append("10. 只返回JSON，不要包含其他文字\n");
        } else {
            sb.append("9. 只返回JSON，不要包含其他文字\n");
        }

        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private void applyResolution(PipelineResult result, String llmResponse, String query) {
        try {
            String jsonStr = extractJson(llmResponse);
            if (jsonStr == null) {
                log.warn("[EntityResolutionStep] 无法从LLM响应中提取JSON");
                return;
            }

            Map<String, Object> parsed = mapper.readValue(jsonStr, new TypeReference<Map<String, Object>>() {
            });

            EntityResult entityResult = result.getEntityResult();
            IntentResult intentResult = result.getIntentResult();
            if (entityResult.getEntities() == null) {
                entityResult.setEntities(new HashMap<>());
            }

            if (parsed.containsKey("moduleEnglishName")) {
                String enName = parsed.get("moduleEnglishName").toString();
                if (enName != null && !enName.isEmpty() && enName.matches("[a-zA-Z][a-zA-Z0-9_]*")) {
                    String validatedName = validateAndFixPinyinName(enName, result.getCaption());
                    entityResult.setModuleEnglishName(validatedName);
                    result.setModuleName(validatedName);
                    log.info("[EntityResolutionStep] 设置moduleEnglishName并覆盖moduleName: {} (original={})", validatedName, enName);
                }
            }

            if (parsed.containsKey("fields") && parsed.get("fields") instanceof List) {
                List<Object> fieldsRaw = (List<Object>) parsed.get("fields");
                List<String> fieldNames = new ArrayList<>();
                List<String> fieldEnglishNames = new ArrayList<>();
                List<String> fieldTypes = new ArrayList<>();

                for (Object fObj : fieldsRaw) {
                    if (fObj instanceof Map) {
                        Map<String, Object> fMap = (Map<String, Object>) fObj;
                        String name = fMap.getOrDefault("name", "") != null ? fMap.get("name").toString() : "";
                        String englishName = fMap.getOrDefault("englishName", "") != null ? fMap.get("englishName").toString() : "";
                        String fieldType = fMap.getOrDefault("fieldType", "Input") != null ? fMap.get("fieldType").toString() : "Input";
                        // ★ B02（2026-11-04）：LLM 常把字段类型统一写成泛型 Input，
                        //   这里按字段中文/英文名做一次语义兜底，避免"12 个字段全落 Input"。
                        fieldType = inferFieldTypeBySemantic(name, englishName, fieldType);
                        if (!name.isEmpty()) {
                            fieldNames.add(name);
                            fieldEnglishNames.add(englishName.isEmpty() ? name : englishName);
                            fieldTypes.add(fieldType);
                        }
                    }
                }

                if (!fieldNames.isEmpty()) {
                    entityResult.setFieldsAsString(fieldNames);
                    entityResult.setFieldEnglishNames(fieldEnglishNames);
                    entityResult.getEntities().put("fieldTypes", fieldTypes);
                    log.info("[EntityResolutionStep] 设置字段: names={}, englishNames={}, types={}",
                            fieldNames, fieldEnglishNames, fieldTypes);
                }
            }

            if (parsed.containsKey("apiBaseUrl")) {
                String apiBaseUrl = parsed.get("apiBaseUrl").toString();
                if (apiBaseUrl != null && !apiBaseUrl.isEmpty()) {
                    entityResult.setApiBaseUrl(apiBaseUrl);
                    log.info("[EntityResolutionStep] 设置apiBaseUrl: {}", apiBaseUrl);
                }
            }

            if (parsed.containsKey("shouldDecompose")) {
                boolean shouldDecompose = Boolean.TRUE.equals(parsed.get("shouldDecompose"));
                entityResult.getEntities().put("shouldDecompose", shouldDecompose);
                log.info("[EntityResolutionStep] 设置shouldDecompose: {}", shouldDecompose);
            }

            if (intentResult.isShouldDecompose()) {
                Object entityShouldDecompose = entityResult.getEntities() != null ? entityResult.getEntities().get("shouldDecompose") : null;
                if (!Boolean.TRUE.equals(entityShouldDecompose)) {
                    entityResult.getEntities().put("shouldDecompose", true);
                    log.info("[EntityResolutionStep] 遵循IntentClassificationStep的shouldDecompose=true，强制分解");
                }
            }

            if (parsed.containsKey("subModules")) {
                Object smObj = parsed.get("subModules");
                if (smObj instanceof List && !((List<?>) smObj).isEmpty()) {
                    entityResult.setSubModules((List<Map<String, Object>>) smObj);
                    log.info("[EntityResolutionStep] 设置subModules: {} 个子模块", ((List<?>) smObj).size());
                }
            }

            if (parsed.containsKey("relationships")) {
                Object relObj = parsed.get("relationships");
                if (relObj instanceof List && !((List<?>) relObj).isEmpty()) {
                    entityResult.setRelationships((List<Map<String, Object>>) relObj);
                    log.info("[EntityResolutionStep] 设置relationships: {} 个关联关系", ((List<?>) relObj).size());
                }
            }

            if (parsed.containsKey("caption") && parsed.get("caption") != null) {
                String resolvedCaption = parsed.get("caption").toString();
                if (!resolvedCaption.isEmpty()) {
                    result.setCaption(resolvedCaption);
                }
            }

            if (parsed.containsKey("componentType") && parsed.get("componentType") != null) {
                String resolvedType = parsed.get("componentType").toString();
                if (result.getComponentType() == null || result.getComponentType().equals("FormLayout") || result.getComponentType().equals("Layout")) {
                    result.setComponentType(resolvedType);
                }
            }

            entityResult.setEntityResolutionApplied(true);

        } catch (Exception e) {
            log.warn("[EntityResolutionStep] 解析LLM响应失败: {}", e.getMessage());
        }
    }

    private String extractJson(String text) {
        if (text == null) return null;
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return text.substring(start, end + 1);
        }
        return null;
    }

    /**
     * ★ B02（2026-11-04）：字段类型语义兜底。
     *
     * <p>LLM 输出经常把全部字段的 fieldType 写成泛型 {@code Input}，下游据此生成
     * {@code ood.UI.Input}，导致日期/下拉/附件全部退化为文本框。此处仅在泛型值上做
     * 中文/英文名推断，显式给出的具体类型原样保留（fail-open）。</p>
     */
    private String inferFieldTypeBySemantic(String name, String englishName, String given) {
        String t = given == null ? "" : given.trim();
        String upper = t.toUpperCase();
        boolean generic = upper.isEmpty() || "INPUT".equals(upper)
                || "TEXT".equals(upper) || "STRING".equals(upper) || "VARCHAR".equals(upper);
        if (!generic) {
            return t;
        }
        String probe = ((name == null ? "" : name) + " " + (englishName == null ? "" : englishName)).toLowerCase();
        if (containsAny(probe, "日期", "时间", "date", "time")) {
            return "DATEPICKER";
        }
        if (containsAny(probe, "附件", "上传", "文件", "发票", "扫描", "图片",
                "attachment", "file", "upload", "image")) {
            return "FILEUPLOAD";
        }
        if (containsAny(probe, "类型", "类别", "状态", "方式", "部门", "type", "status", "category")) {
            return "COMBOINPUT";
        }
        if (containsAny(probe, "备注", "原因", "描述", "说明", "事由", "用途", "摘要",
                "remark", "reason", "description", "memo")) {
            return "MULTILINES";
        }
        return "Input";
    }

    private static boolean containsAny(String text, String... keywords) {
        if (text == null || text.isEmpty() || keywords == null) {
            return false;
        }
        for (String kw : keywords) {
            if (kw != null && !kw.isEmpty() && text.contains(kw.toLowerCase())) {
                return true;
            }
        }
        return false;
    }

    private String validateAndFixPinyinName(String name, String caption) {
        if (name == null || name.length() <= 6) return name;

        long upperCount = name.chars().filter(c -> c >= 'A' && c <= 'Z').count();
        if (upperCount <= 1 && name.length() > 8) {
            log.info("[EntityResolutionStep] 检测到纯拼音命名: '{}' (upperCount={}, len={}), 降级为简拼", name, upperCount, name.length());
            return downgradeToShortPinyin(name, caption);
        }

        int maxConsecutiveLower = 0;
        int currentLower = 0;
        for (char c : name.toCharArray()) {
            if (c >= 'a' && c <= 'z') {
                currentLower++;
                maxConsecutiveLower = Math.max(maxConsecutiveLower, currentLower);
            } else {
                currentLower = 0;
            }
        }
        if (maxConsecutiveLower > 8) {
            log.info("[EntityResolutionStep] 检测到疑似拼音命名: '{}' (maxConsecutiveLower={}), 降级为简拼", name, maxConsecutiveLower);
            return downgradeToShortPinyin(name, caption);
        }

        return name;
    }

    private String downgradeToShortPinyin(String fullName, String caption) {
        StringBuilder shortName = new StringBuilder();
        for (int i = 0; i < fullName.length(); i++) {
            char c = fullName.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                shortName.append(c);
            }
        }
        if (shortName.length() >= 2) {
            return shortName.toString();
        }

        if (caption != null && !caption.isEmpty()) {
            try {
                String shortSpell = net.ooder.common.util.CnToSpell.getShortSpell(caption);
                if (shortSpell != null && !shortSpell.isEmpty()) {
                    String pascal = toPascalCase(shortSpell);
                    if (pascal.length() >= 2) return pascal;
                }
            } catch (Exception e) {
                log.debug("[EntityResolutionStep] CnToSpell简拼转换失败: {}", e.getMessage());
            }
        }

        return fullName.substring(0, Math.min(6, fullName.length()));
    }

    private String toPascalCase(String input) {
        if (input == null || input.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        boolean capitalizeNext = true;
        for (char c : input.toCharArray()) {
            if (Character.isLetterOrDigit(c)) {
                if (capitalizeNext) {
                    sb.append(Character.toUpperCase(c));
                    capitalizeNext = false;
                } else {
                    sb.append(Character.toLowerCase(c));
                }
            } else {
                capitalizeNext = true;
            }
        }
        return sb.toString();
    }

    private LlmProvider getLlmProvider(PipelineContext context) {
        if (context != null && context.getLlmProvider() != null) {
            // llmProvider in PipelineContext is String (provider name), not the LlmProvider instance
            // Need to get it from SkillContext.skillRegistry or ExtensionPointRegistry
        }

        try {
            SceneEngineHolder holder = SceneEngineHolder.getInstance();
            if (holder != null && holder.isInitialized()) {
                LlmProvider provider = holder.getSceneEngine().getService(LlmProvider.class);
                if (provider != null) return provider;
            }
        } catch (Exception e) {
            log.debug("[EntityResolutionStep] 获取LlmProvider(SceneEngine)失败: {}", e.getMessage());
        }

        try {
            List<LlmProvider> providers = ExtensionPointRegistry.getInstance().getExtensions(LlmProvider.class);
            if (providers != null && !providers.isEmpty()) {
                return providers.get(0);
            }
        } catch (Exception e) {
            log.debug("[EntityResolutionStep] 获取LlmProvider(ExtensionPointRegistry)失败: {}", e.getMessage());
        }

        return null;
    }
}
