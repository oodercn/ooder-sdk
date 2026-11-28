package net.ooder.scene.step;

import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.sdk.nlp.context.skill.DesignResult;
import net.ooder.sdk.nlp.context.skill.EntityResult;
import net.ooder.sdk.nlp.context.skill.IntentResult;
import net.ooder.sdk.nlp.pipeline.NlpPipelineStep;
import net.ooder.scene.core.secure.SceneEngineHolder;
import net.ooder.scene.WorkMode;
import net.ooder.scene.skill.llm.LlmProvider;
import net.ooder.sdk.llm.tool.impl.ExtensionPointRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

public class SystemDesignStep implements NlpPipelineStep {

    private static final Logger log = LoggerFactory.getLogger(SystemDesignStep.class);

    private static final Set<String> SYSTEM_KEYWORDS = new HashSet<>(Arrays.asList(
            "系统", "管理平台", "管理系统", "平台", "体系",
            "包含", "分为", "划分", "模块", "子系统",
            "部门角色", "员工角色", "角色", "权限", "组织架构",
            "crm", "erp", "oa", "mes", "wms",
            "管理页面", "管理界面", "管理模块",
            "实体", "增删改查", "crud", "数据管理", "信息管理"
    ));

    @Override
    public String getStepName() {
        return "system_design";
    }

    @Override
    public int getOrder() {
        return 5;
    }

    @Override
    public boolean isEnabled(PipelineContext context) {
        String query = context.getQuery();
        if (query == null) return false;
        String lower = query.toLowerCase();
        for (String keyword : SYSTEM_KEYWORDS) {
            if (lower.contains(keyword)) return true;
        }
        return false;
    }

    @Override
    public PipelineResult execute(PipelineContext context, PipelineResult previousResult) {
        String query = context.getQuery();
        String workMode = context.getWorkMode();
        if (workMode == null) workMode = WorkMode.ARCHITECT.code();
        log.info("[SystemDesignStep] 阶段1-系统设计: query={}, workMode={}", query, workMode);

        IntentResult intentResult = previousResult.getIntentResult();
        EntityResult entityResult = previousResult.getEntityResult();
        DesignResult designResult = previousResult.getDesignResult();

        intentResult.setPipelineStage("SYSTEM_DESIGN");
        intentResult.setSystemDesignApplied(true);

        // ★★★ P0修复(2026-08-25): 原实现用 context.getLlmProvider() 拿到的是 String(provider名称)
        //   而非 LlmProvider 实例, 反射查 complete(String,String,Map) 必然 NoSuchMethodException,
        //   且 catch 后静默降级 fallbackSystemDesign 掩盖了装配缺陷。
        //   修复: 与 LlmFallbackStep/ClsValidationStep 一致, 从 SceneEngineHolder/ExtensionPointRegistry
        //   获取真实 LlmProvider 实例, 直接接口调用; 调用失败/无返回 → 抛出错误, 不再吞掉。
        LlmProvider provider = getLlmProvider();
        if (provider != null) {
            String prompt = buildSystemDesignPrompt(query);
            String llmResponse = provider.complete(null, prompt, null);
            if (llmResponse == null || llmResponse.isEmpty()) {
                throw new IllegalStateException("[SystemDesignStep] LLM系统设计调用无返回(空响应)——阻断流程以避免错误设计");
            }
            Map<String, Object> designDoc = parseSystemDesignResponse(llmResponse);
            // ★★★ 2026-10-15（非 JSON 容错）：实测（教育版 09:51/09:55 两次）LLM 在响应外层包裹了
            //   说明文字/围栏，"整段纯 JSON"解析失败即抛 IllegalStateException 阻断流程。
            //   两层容错：① 从响应中提取第一个平衡 {...} 块再解析（忽略字符串内括号）；
            //   ② 仍失败 ⇒ 带 schema 提醒重试一次 LLM（要求只输出 JSON，不带解释/围栏）。
            String retryNote = null;
            if (designDoc == null) {
                retryNote = "首次响应非纯JSON(已尝试提取平衡块)";
                String retryResponse = provider.complete(null, buildRetryPrompt(query), null);
                if (retryResponse != null && !retryResponse.isEmpty()) {
                    designDoc = parseSystemDesignResponse(retryResponse);
                    if (designDoc != null) {
                        log.info("[SystemDesignStep] 重试成功：LLM 第2次输出为纯JSON（首次响应头200字符: {}）",
                            llmResponse.substring(0, Math.min(200, llmResponse.length())));
                        retryNote = null;
                    } else {
                        retryNote = "重试响应仍非JSON";
                    }
                } else {
                    retryNote = "重试调用无返回";
                }
            }
            if (designDoc == null) {
                throw new IllegalStateException("[SystemDesignStep] LLM系统设计响应解析失败(非JSON结构，含提取与1次重试均失败"
                    + (retryNote != null ? "，" + retryNote : "") + ")——阻断流程以避免错误设计, response="
                    + llmResponse.substring(0, Math.min(200, llmResponse.length())));
            }
            designResult.setSystemDesignDoc(designDoc);

            if (designDoc.containsKey("modules")) {
                intentResult.setShouldDecompose(true);
            }
            if (designDoc.containsKey("systemName")) {
                entityResult.setSystemName((String) designDoc.get("systemName"));
            }
            if (designDoc.containsKey("buildLevel")) {
                context.setBuildLevel((String) designDoc.get("buildLevel"));
            }
            if (designDoc.containsKey("relationships")) {
                designResult.setCrossModuleRelationships((List<Map<String, Object>>) designDoc.get("relationships"));
            }
            if (designDoc.containsKey("systemType")) {
                intentResult.setSystemType((String) designDoc.get("systemType"));
            }
            if (designDoc.containsKey("navContainer")) {
                entityResult.setNavContainer((Map<String, Object>) designDoc.get("navContainer"));
            }
            if (designDoc.containsKey("navInteractions")) {
                entityResult.setNavInteractions((List<Map<String, Object>>) designDoc.get("navInteractions"));
            }
            if (designDoc.containsKey("contentModules")) {
                entityResult.setContentModules((List<Map<String, Object>>) designDoc.get("contentModules"));
            }
            // ★ NAV_BASED 系统自动设置 componentType 和 shouldDecompose
            String systemType = (String) designDoc.get("systemType");
            // ★ P1修复：designer模式下NAV_BASED/CRUD_BASED降级
            if (WorkMode.is(workMode, WorkMode.ARCHITECT) && ("NAV_BASED".equals(systemType) || "CRUD_BASED".equals(systemType))) {
                String originalSystemType = systemType;
                if ("NAV_BASED".equals(systemType)) {
                    Map<String, Object> navContainer = (Map<String, Object>) designDoc.get("navContainer");
                    if (navContainer != null && navContainer.containsKey("navType")) {
                        String navType = (String) navContainer.get("navType");
                        designResult.setSuggestedComponentType(navType);
                        if (previousResult.getComponentType() == null) {
                            previousResult.setComponentType(navType);
                        }
                    }
                }
                systemType = "SINGLE_MODULE";
                designDoc.put("systemType", "SINGLE_MODULE");
                intentResult.setSystemType("SINGLE_MODULE");
                designResult.setOriginalSystemType(originalSystemType);
                designResult.setSystemTypeDowngradedByWorkMode(true);
                // 清除系统级元数据
                entityResult.setNavContainer(null);
                entityResult.setNavInteractions(null);
                entityResult.setContentModules(null);
                intentResult.setShouldDecompose(false);
                log.info("[SystemDesignStep] designer模式系统类型降级: {} → SINGLE_MODULE (页面级设计不含系统级意图)", originalSystemType);
            } else if ("NAV_BASED".equals(systemType)) {
                Map<String, Object> navContainer = (Map<String, Object>) designDoc.get("navContainer");
                if (navContainer != null && navContainer.containsKey("navType")) {
                    String navType = (String) navContainer.get("navType");
                    if (previousResult.getComponentType() == null) {
                        previousResult.setComponentType(navType);
                    }
                    designResult.setNavVariant(navType);
                }
                intentResult.setShouldDecompose(true);
                designResult.setNeedsLayout(true);
            }

            log.info("[SystemDesignStep] 系统设计完成: systemName={}, systemType={}, modules={}, navContainer={}, contentModules={}, relationships={}",
                    designDoc.get("systemName"),
                    designDoc.get("systemType"),
                    designDoc.get("modules") instanceof List ? ((List<?>) designDoc.get("modules")).size() : 0,
                    designDoc.get("navContainer") != null ? "YES" : "NO",
                    designDoc.get("contentModules") instanceof List ? ((List<?>) designDoc.get("contentModules")).size() : 0,
                    designDoc.get("relationships") instanceof List ? ((List<?>) designDoc.get("relationships")).size() : 0);

            // ★ LLM后处理：CRUD关键词优先级高于NAV_BASED
            String llmSystemType = (String) designDoc.get("systemType");
            if ("NAV_BASED".equals(llmSystemType)) {
                String lowerQuery = query.toLowerCase();
                boolean hasCrudKeyword = lowerQuery.contains("增删改查")
                        || lowerQuery.contains("crud");
                if (hasCrudKeyword) {
                    log.info("[SystemDesignStep] LLM判定NAV_BASED但查询含增删改查关键词，覆盖为CRUD_BASED: query={}", query);
                    intentResult.setSystemType("CRUD_BASED");
                    // 清除NAV相关元数据
                    entityResult.setNavContainer(null);
                    entityResult.setNavInteractions(null);
                    entityResult.setContentModules(null);
                    designResult.setNavVariant(null);
                }
            }
        } else {
            // ★ 无 LLM 环境(未注册 LlmProvider)时保留规则降级 — 这是配置缺失而非程序错误, 显式 WARN
            log.warn("[SystemDesignStep] LlmProvider 未注册(SceneEngine/ExtensionPointRegistry 均不可用)，执行降级系统设计");
            fallbackSystemDesign(query, previousResult, context);
        }

        return previousResult;
    }

    /**
     * ★ 获取真实 LlmProvider 实例（SceneEngine 服务优先，ExtensionPointRegistry 兑底）
     * <p>P0修复(2026-08-25): 不得使用 PipelineContext.getLlmProvider() — 其返回 String(provider名称)。</p>
     */
    private LlmProvider getLlmProvider() {
        try {
            SceneEngineHolder holder = SceneEngineHolder.getInstance();
            if (holder != null && holder.isInitialized()) {
                LlmProvider provider = holder.getSceneEngine().getService(LlmProvider.class);
                if (provider != null) return provider;
            }
        } catch (Exception e) {
            log.debug("[SystemDesignStep] 获取LlmProvider(SceneEngine)失败: {}", e.getMessage());
        }
        try {
            List<LlmProvider> providers = ExtensionPointRegistry.getInstance().getExtensions(LlmProvider.class);
            if (providers != null && !providers.isEmpty()) {
                return providers.get(0);
            }
        } catch (Exception e) {
            log.debug("[SystemDesignStep] 获取LlmProvider(ExtensionPointRegistry)失败: {}", e.getMessage());
        }
        return null;
    }

    private String buildSystemDesignPrompt(String query) {
        return "你是OODER A2UI框架的系统架构师。根据用户的系统描述，进行系统级设计分析。\n\n"
                + "## 第一步：识别系统类型\n"
                + "根据用户描述判断系统架构模式：\n"
                + "- NAV_BASED(导航型): 包含'管理系统/管理平台/后台/CRM/ERP/OA'等关键词，需要左侧导航+右侧内容区\n"
                + "- CRUD_BASED(增删改查型): 包含'管理/维护/录入'等关键词，需要表单+列表组合\n"
                + "- CHART_BASED(报表型): 包含'报表/统计/分析/看板'等关键词，需要图表+数据\n"
                + "- SINGLE_MODULE(单模块): 简单的单页面需求\n\n"
                + "## 第二步：设计系统架构\n"
                + "对于NAV_BASED系统，必须设计：\n"
                + "1. 导航容器(navContainer): 决定Nav变体类型\n"
                + "   - 左侧树形导航 → NavTree (最常见，适用于组织架构/目录/分类等层级数据)\n"
                + "   - 左侧分组导航 → NavGroup (适用于平级分类，如状态分组)\n"
                + "   - 左侧卡片导航 → NavGallery (适用于视觉化选择，如模板/主题)\n"
                + "   - 顶部菜单导航 → NavMenuBar (适用于多入口系统)\n"
                + "   - 标签页导航 → NavTabs (适用于少量平级模块)\n"
                + "2. 导航按钮(navButtons): 导航区域需要的操作按钮\n"
                + "   - 树形导航通常需要: 新增节点, 删除节点, 刷新\n"
                + "3. 导航事件(navEvents): 导航组件必须支持的事件\n"
                + "   - NavTree: SELECT(节点选中), SEARCH(搜索), GOTO(跳转)\n"
                + "4. 内容区子模块(contentModules): 右侧内容区包含的子视图\n"
                + "   - 每个子模块独立拥有字段列表，不与导航共享字段\n"
                + "   - Grid子模块: 用于展示列表数据，受导航选中过滤\n"
                + "   - Form子模块: 用于展示/编辑详情，受导航选中加载\n"
                + "5. 导航交互(navInteractions): 导航与内容区的数据流\n"
                + "   - NavTree.SELECT → Grid.filterByNav(navParam)\n"
                + "   - NavTree.SELECT → Form.load(navParam)\n\n"
                + "## 第三步：输出JSON\n"
                + "用户描述: " + query + "\n\n"
                + "请输出JSON格式的系统设计文档：\n"
                + "{\n"
                + "  \"systemName\": \"系统英文名(PascalCase)\",\n"
                + "  \"systemCaption\": \"系统中文名\",\n"
                + "  \"systemType\": \"NAV_BASED|CRUD_BASED|CHART_BASED|SINGLE_MODULE\",\n"
                + "  \"buildLevel\": \"DDD|FULL|STANDARD|SIMPLE\",\n"
                + "  \"navContainer\": {\n"
                + "    \"navType\": \"NavTree|NavGroup|NavGallery|NavMenuBar|NavTabs\",\n"
                + "    \"caption\": \"导航区标题\",\n"
                + "    \"navButtons\": [\"新增\", \"删除\", \"刷新\"],\n"
                + "    \"navEvents\": [\"SELECT\", \"SEARCH\", \"GOTO\"],\n"
                + "    \"treeLabelField\": \"name\",\n"
                + "    \"treeIdField\": \"id\",\n"
                + "    \"treeParentField\": \"parentId\",\n"
                + "    \"dataUrl\": \"/api/{entity}/tree\"\n"
                + "  },\n"
                + "  \"contentModules\": [\n"
                + "    {\n"
                + "      \"componentType\": \"Grid|Form|Block\",\n"
                + "      \"moduleName\": \"模块英文名(简短)\",\n"
                + "      \"caption\": \"模块中文名\",\n"
                + "      \"fields\": [\"字段1\", \"字段2\"],\n"
                + "      \"fieldEnglishNames\": [\"field1\", \"field2\"],\n"
                + "      \"fieldTypes\": {\"字段1\":\"INPUT\", \"字段2\":\"COMBOINPUT\"},\n"
                + "      \"filterByNav\": true,\n"
                + "      \"navParam\": \"导航参数名(如departmentId)\",\n"
                + "      \"dataUrl\": \"/api/{entity}/list\",\n"
                + "      \"saveUrl\": \"/api/{entity}/save\"\n"
                + "    }\n"
                + "  ],\n"
                + "  \"navInteractions\": [\n"
                + "    {\n"
                + "      \"source\": \"NavTree\",\n"
                + "      \"event\": \"SELECT\",\n"
                + "      \"target\": \"目标模块名\",\n"
                + "      \"action\": \"目标模块.load({navParam: node.id})\",\n"
                + "      \"navParam\": \"导航参数名\"\n"
                + "    }\n"
                + "  ],\n"
                + "  \"modules\": [\n"
                + "    {\n"
                + "      \"moduleName\": \"模块英文名(简短,如department而非departmentmanagement)\",\n"
                + "      \"caption\": \"模块中文名\",\n"
                + "      \"componentType\": \"Form|Grid|Tree|NavTree|TreeGrid\",\n"
                + "      \"description\": \"模块功能描述\",\n"
                + "      \"fields\": [\"字段1\", \"字段2\"],\n"
                + "      \"fieldEnglishNames\": [\"field1\", \"field2\"],\n"
                + "      \"fieldTypes\": {\"字段1\":\"INPUT\", \"字段2\":\"COMBOINPUT\"}\n"
                + "    }\n"
                + "  ],\n"
                + "  \"relationships\": [\n"
                + "    {\n"
                + "      \"type\": \"O2M|M2O|M2M|F2F\",\n"
                + "      \"source\": \"源模块名\",\n"
                + "      \"target\": \"目标模块名\",\n"
                + "      \"fkField\": \"外键字段名\",\n"
                + "      \"caption\": \"关系中文名\"\n"
                + "    }\n"
                + "  ]\n"
                + "}\n\n"
                + "命名规则:\n"
                + "1. moduleName必须简短精炼，如: department, employee, role (不要用departmentmanagement)\n"
                + "2. 字段名使用camelCase，如: departmentName, parentId\n"
                + "3. 英文名必须是合法Java标识符\n"
                + "4. 包含树形结构的模块使用NavTree或TreeGrid组件类型\n"
                + "5. 有多对多关系的模块(如员工-角色)必须标注M2M\n"
                + "6. NAV_BASED系统必须包含navContainer和contentModules\n"
                + "7. 每个contentModule的fields必须独立完整，不要省略\n"
                + "8. navInteractions必须明确指定数据流方向和参数映射\n\n"
                + "请只输出JSON，不要输出其他内容。";
    }

    /**
     * ★ 降级路径：当 LLM 不可用时，基于关键词构建最小化系统设计
     */
    @SuppressWarnings("unchecked")
    private void fallbackSystemDesign(String query, PipelineResult previousResult, PipelineContext context) {
        String workMode = context.getWorkMode();
        if (workMode == null) workMode = WorkMode.ARCHITECT.code();
        log.info("[SystemDesignStep] 执行降级系统设计: query={}, workMode={}", query, workMode);

        IntentResult intentResult = previousResult.getIntentResult();
        EntityResult entityResult = previousResult.getEntityResult();
        DesignResult designResult = previousResult.getDesignResult();

        // 1. 检测系统类型
        String systemType = "SINGLE_MODULE";
        String navType = null;
        String systemName = "System";
        String systemCaption = "系统";

        String lower = query != null ? query.toLowerCase() : "";

        Set<String> navKeywords = new HashSet<>(Arrays.asList(
                "管理系统", "管理平台", "后台系统", "订单系统", "crm", "erp", "oa", "mes", "wms",
                "平台", "系统"
        ));

        Set<String> crudKeywords = new HashSet<>(Arrays.asList(
                "增删改查", "crud", "CRUD"
        ));
        boolean hasCrudKeyword = false;
        for (String keyword : crudKeywords) {
            if (lower.contains(keyword.toLowerCase())) {
                hasCrudKeyword = true;
                break;
            }
        }

        for (String keyword : navKeywords) {
            if (lower.contains(keyword)) {
                if (hasCrudKeyword) {
                    systemType = "CRUD_BASED";
                    navType = null;
                    log.info("[SystemDesignStep] 查询同时含系统关键词和增删改查关键词，判定为CRUD_BASED: query={}", query);
                } else {
                    systemType = "NAV_BASED";
                    navType = "NavTree";
                }
                break;
            }
        }

        if ("SINGLE_MODULE".equals(systemType) && hasCrudKeyword) {
            systemType = "CRUD_BASED";
        }

        // ★ P1修复：designer模式下NAV_BASED/CRUD_BASED降级为SINGLE_MODULE
        if (WorkMode.is(workMode, WorkMode.ARCHITECT) && ("NAV_BASED".equals(systemType) || "CRUD_BASED".equals(systemType))) {
            String originalSystemType = systemType;
            if ("NAV_BASED".equals(systemType) && navType != null) {
                designResult.setSuggestedComponentType(navType);
            }
            systemType = "SINGLE_MODULE";
            log.info("[SystemDesignStep] designer模式降级系统类型: {} → SINGLE_MODULE (降级路径)", originalSystemType);
        }

        // 2. 从 query 中提取系统名称
        if (query != null) {
            java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                    "([\\u4e00-\\u9fa5]+?)(?:管理系统|管理平台|后台系统|系统|平台)"
            ).matcher(query);
            if (matcher.find()) {
                String prefix = matcher.group(1);
                systemCaption = prefix + "管理系统";
                systemName = chineseToPascalCase(prefix);
            } else {
                systemName = "CustomSystem";
                systemCaption = query.length() > 10 ? query.substring(0, 10) + "..." : query;
            }
        }

        // 3. 构建最小化 designDoc
        Map<String, Object> designDoc = new HashMap<>();
        designDoc.put("systemName", systemName);
        designDoc.put("systemCaption", systemCaption);
        designDoc.put("systemType", systemType);
        String existingBuildLevel = context.getBuildLevel();
        if (existingBuildLevel == null || existingBuildLevel.isEmpty()) {
            existingBuildLevel = "NAV_BASED".equals(systemType) ? "FULL" : "STANDARD";
        }
        designDoc.put("buildLevel", existingBuildLevel);

        if ("NAV_BASED".equals(systemType)) {
            // 3a. 构建 navContainer
            Map<String, Object> navContainer = new HashMap<>();
            navContainer.put("navType", navType);
            navContainer.put("caption", systemCaption + "-导航");
            navContainer.put("navButtons", Arrays.asList("新增", "删除", "刷新"));
            navContainer.put("navEvents", Arrays.asList("SELECT", "SEARCH", "GOTO"));
            navContainer.put("treeLabelField", "name");
            navContainer.put("treeIdField", "id");
            navContainer.put("treeParentField", "parentId");
            navContainer.put("dataUrl", "/api/" + systemName.toLowerCase() + "/tree");
            designDoc.put("navContainer", navContainer);

            // 3b. 构建最小 contentModules
            List<Map<String, Object>> contentModules = new ArrayList<>();

            Map<String, Object> gridModule = new HashMap<>();
            gridModule.put("componentType", "Grid");
            gridModule.put("moduleName", systemName.toLowerCase() + "List");
            gridModule.put("caption", systemCaption + "列表");
            gridModule.put("fields", Arrays.asList("名称", "编码", "状态", "创建时间"));
            gridModule.put("fieldEnglishNames", Arrays.asList("name", "code", "status", "createTime"));
            gridModule.put("fieldTypes", Arrays.asList("Input", "Input", "ComboInput", "DateInput"));
            gridModule.put("filterByNav", true);
            gridModule.put("navParam", systemName.substring(0, 1).toLowerCase() + systemName.substring(1) + "Id");
            gridModule.put("dataUrl", "/api/" + systemName.toLowerCase() + "/list");
            contentModules.add(gridModule);

            Map<String, Object> formModule = new HashMap<>();
            formModule.put("componentType", "FormLayout");
            formModule.put("moduleName", systemName.toLowerCase() + "Detail");
            formModule.put("caption", systemCaption + "详情");
            formModule.put("fields", Arrays.asList("名称", "编码", "状态", "备注"));
            formModule.put("fieldEnglishNames", Arrays.asList("name", "code", "status", "remark"));
            formModule.put("fieldTypes", Arrays.asList("Input", "Input", "ComboInput", "TextArea"));
            formModule.put("filterByNav", true);
            formModule.put("navParam", systemName.substring(0, 1).toLowerCase() + systemName.substring(1) + "Id");
            formModule.put("saveUrl", "/api/" + systemName.toLowerCase() + "/save");
            contentModules.add(formModule);

            designDoc.put("contentModules", contentModules);

            // 3c. 构建 navInteractions
            List<Map<String, Object>> navInteractions = new ArrayList<>();
            String navParam = systemName.substring(0, 1).toLowerCase() + systemName.substring(1) + "Id";

            Map<String, Object> selectToGrid = new HashMap<>();
            selectToGrid.put("source", "NavTree");
            selectToGrid.put("event", "SELECT");
            selectToGrid.put("target", gridModule.get("moduleName"));
            selectToGrid.put("action", gridModule.get("moduleName") + ".filterByNav({" + navParam + ": node.id})");
            selectToGrid.put("navParam", navParam);
            navInteractions.add(selectToGrid);

            Map<String, Object> selectToForm = new HashMap<>();
            selectToForm.put("source", "NavTree");
            selectToForm.put("event", "SELECT");
            selectToForm.put("target", formModule.get("moduleName"));
            selectToForm.put("action", formModule.get("moduleName") + ".load({" + navParam + ": node.id})");
            selectToForm.put("navParam", navParam);
            navInteractions.add(selectToForm);

            designDoc.put("navInteractions", navInteractions);

            // 3d. 构建最小 modules
            List<Map<String, Object>> modules = new ArrayList<>();

            Map<String, Object> navModule = new HashMap<>();
            navModule.put("moduleName", systemName.toLowerCase() + "Nav");
            navModule.put("caption", systemCaption + "导航");
            navModule.put("componentType", "NavTree");
            navModule.put("description", systemCaption + "的树形导航");
            navModule.put("fields", Arrays.asList("名称", "编码", "父级"));
            navModule.put("fieldEnglishNames", Arrays.asList("name", "code", "parentId"));
            navModule.put("fieldTypes", Arrays.asList("Input", "Input", "ComboInput"));
            modules.add(navModule);

            Map<String, Object> listModule = new HashMap<>();
            listModule.put("moduleName", systemName.toLowerCase() + "List");
            listModule.put("caption", systemCaption + "列表");
            listModule.put("componentType", "Grid");
            listModule.put("description", systemCaption + "数据列表");
            listModule.put("fields", gridModule.get("fields"));
            listModule.put("fieldEnglishNames", gridModule.get("fieldEnglishNames"));
            listModule.put("fieldTypes", gridModule.get("fieldTypes"));
            modules.add(listModule);

            Map<String, Object> detailModule = new HashMap<>();
            detailModule.put("moduleName", systemName.toLowerCase() + "Detail");
            detailModule.put("caption", systemCaption + "详情");
            detailModule.put("componentType", "FormLayout");
            detailModule.put("description", systemCaption + "详情编辑");
            detailModule.put("fields", formModule.get("fields"));
            detailModule.put("fieldEnglishNames", formModule.get("fieldEnglishNames"));
            detailModule.put("fieldTypes", formModule.get("fieldTypes"));
            modules.add(detailModule);

            designDoc.put("modules", modules);
        }

        // 4. 写入 previousResult（与 LLM 成功路径相同的字段）
        designResult.setSystemDesignDoc(designDoc);
        intentResult.setSystemType(systemType);
        context.setBuildLevel((String) designDoc.get("buildLevel"));
        if (designDoc.containsKey("navContainer")) {
            entityResult.setNavContainer((Map<String, Object>) designDoc.get("navContainer"));
        }
        if (designDoc.containsKey("navInteractions")) {
            entityResult.setNavInteractions((List<Map<String, Object>>) designDoc.get("navInteractions"));
        }
        if (designDoc.containsKey("contentModules")) {
            entityResult.setContentModules((List<Map<String, Object>>) designDoc.get("contentModules"));
        }
        if (designDoc.containsKey("modules")) {
            intentResult.setShouldDecompose(true);
        }
        previousResult.setSystemName(systemName);

        // 5. NAV_BASED 系统自动设置 componentType
        if ("NAV_BASED".equals(systemType) && navType != null) {
            if (previousResult.getComponentType() == null) {
                previousResult.setComponentType(navType);
            }
            designResult.setNavVariant(navType);
            intentResult.setShouldDecompose(true);
            designResult.setNeedsLayout(true);
        }

        log.info("[SystemDesignStep] 降级系统设计完成: systemName={}, systemType={}, navType={}, modules={}",
                systemName, systemType, navType,
                designDoc.get("modules") instanceof List ? ((List<?>) designDoc.get("modules")).size() : 0);
    }

    private static String chineseToPascalCase(String chinese) {
        Map<String, String> mapping = new HashMap<>();
        mapping.put("订单", "Order");
        mapping.put("用户", "User");
        mapping.put("商品", "Product");
        mapping.put("库存", "Inventory");
        mapping.put("采购", "Purchase");
        mapping.put("销售", "Sales");
        mapping.put("财务", "Finance");
        mapping.put("人事", "Hr");
        mapping.put("员工", "Employee");
        mapping.put("部门", "Department");
        mapping.put("角色", "Role");
        mapping.put("权限", "Permission");
        mapping.put("组织", "Organization");
        mapping.put("客户", "Customer");
        mapping.put("供应商", "Supplier");
        mapping.put("项目", "Project");
        mapping.put("任务", "Task");
        mapping.put("合同", "Contract");
        mapping.put("审批", "Approval");
        mapping.put("报表", "Report");
        mapping.put("仓库", "Warehouse");
        mapping.put("物流", "Logistics");
        mapping.put("生产", "Production");
        mapping.put("质量", "Quality");
        mapping.put("设备", "Equipment");
        mapping.put("工单", "WorkOrder");
        mapping.put("考勤", "Attendance");
        mapping.put("薪资", "Salary");
        mapping.put("培训", "Training");
        mapping.put("招聘", "Recruitment");

        String result = mapping.get(chinese);
        if (result != null) return result;
        return "Custom" + (chinese.length() > 0 ? chinese.substring(0, 1) : "");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseSystemDesignResponse(String llmResponse) {
        try {
            String jsonStr = llmResponse.trim();
            if (jsonStr.startsWith("```json")) {
                jsonStr = jsonStr.substring(7);
            }
            if (jsonStr.startsWith("```")) {
                jsonStr = jsonStr.substring(3);
            }
            if (jsonStr.endsWith("```")) {
                jsonStr = jsonStr.substring(0, jsonStr.length() - 3);
            }
            jsonStr = jsonStr.trim();

            Object parsed = com.alibaba.fastjson2.JSON.parse(jsonStr);
            if (parsed instanceof Map) {
                return (Map<String, Object>) parsed;
            }
        } catch (Exception e) {
            log.warn("[SystemDesignStep] JSON解析失败: {}", e.getMessage());
        }
        // ★ 2026-10-15（非 JSON 容错 ①）：响应外层含说明文字时，提取第一个**平衡**的 {...} 块
        //   （字符扫描：跟踪 inString/escape，忽略字符串内的括号），再 parse。
        try {
            String block = extractFirstJsonObject(llmResponse);
            if (block != null) {
                Object parsed = com.alibaba.fastjson2.JSON.parse(block);
                if (parsed instanceof Map) {
                    log.info("[SystemDesignStep] 宽松解析成功：从响应中提取到平衡JSON块（{} 字符）", block.length());
                    return (Map<String, Object>) parsed;
                }
            }
        } catch (Exception e) {
            log.warn("[SystemDesignStep] 平衡块提取解析失败: {}", e.getMessage());
        }
        return null;
    }

    /**
     * ★ 2026-10-15（非 JSON 容错 ①）：从混合文本中提取第一个平衡的 JSON 对象块。
     * <p>字符级扫描：跟踪是否处于字符串内（inString）与转义（escape），深度计数 {}；
     * 从首个未处于字符串内的 '{' 起，到与之配对（深度归零）的 '}' 止。</p>
     *
     * @return 平衡块文本；未找到返回 null
     */
    private static String extractFirstJsonObject(String text) {
        if (text == null) {
            return null;
        }
        int n = text.length();
        int start = -1;
        int depth = 0;
        boolean inString = false;
        boolean escape = false;
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            if (escape) {
                escape = false;
                continue;
            }
            if (c == '\\') {
                if (inString) {
                    escape = true;
                }
                continue;
            }
            if (c == '"') {
                inString = !inString;
                continue;
            }
            if (inString) {
                continue;
            }
            if (c == '{') {
                if (depth == 0) {
                    start = i;
                }
                depth++;
            } else if (c == '}') {
                if (depth > 0) {
                    depth--;
                    if (depth == 0 && start >= 0) {
                        return text.substring(start, i + 1);
                    }
                }
            }
        }
        return null;
    }

    /**
     * ★ 2026-10-15（非 JSON 容错 ②）：重试提示 —— 在原 prompt 基础上强调"只输出 JSON"，
     * 并给出失败原因，引导模型去掉解释文字/围栏。
     */
    private String buildRetryPrompt(String query) {
        return buildSystemDesignPrompt(query)
            + "\n\n## ★ 输出格式强制要求（上一次你的输出不是纯JSON，导致解析失败）\n"
            + "- 只输出**一个**JSON对象，以 { 开头、以 } 结尾；\n"
            + "- 不要任何解释文字、不要 markdown 代码围栏(```)、不要在JSON前后加说明；\n"
            + "- 字符串值内如需引号请转义，确保 JSON 语法合法。";
    }
}
