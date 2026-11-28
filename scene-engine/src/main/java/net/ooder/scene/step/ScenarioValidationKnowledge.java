package net.ooder.scene.step;

import net.ooder.scene.llm.config.skillsmd.ScenarioDefinition;
import net.ooder.scene.llm.config.skillsmd.SkillsMdDocument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

public class ScenarioValidationKnowledge {

    private static final Logger log = LoggerFactory.getLogger(ScenarioValidationKnowledge.class);

    private static final ScenarioValidationKnowledge INSTANCE = new ScenarioValidationKnowledge();

    private final Map<String, ScenarioDefinition> scenarioDefinitions = new LinkedHashMap<>();

    private ScenarioValidationKnowledge() {
        initBuiltinScenarios();
    }

    public static ScenarioValidationKnowledge getInstance() {
        return INSTANCE;
    }

    private void initBuiltinScenarios() {
        Map<String, ClsValidationStep.ScenarioChecklist> checklists = ClsValidationStep.getScenarioChecklists();

        ScenarioDefinition crudForm = new ScenarioDefinition();
        crudForm.setName("CRUD表单");
        crudForm.setDescription("包含新增、编辑、保存等操作的表单场景，需要完整的字段列表、按钮和事件");
        crudForm.setScenarioType("CRUD_FORM");
        crudForm.setTriggerCapability("create_form");
        ClsValidationStep.ScenarioChecklist formChecklist = checklists.get("CRUD_FORM");
        if (formChecklist != null) {
            crudForm.setValidationChecklist(formChecklist.getItems());
        }
        crudForm.setRequiredComponents(Arrays.asList("FormLayout", "Button", "ButtonLayout", "PAGECTX"));
        crudForm.setRequiredEvents(Arrays.asList("SAVE", "FormCallBack"));
        scenarioDefinitions.put("CRUD_FORM", crudForm);

        ScenarioDefinition crudGrid = new ScenarioDefinition();
        crudGrid.setName("CRUD列表");
        crudGrid.setDescription("包含数据展示、新增、编辑、删除等操作的列表场景，需要完整的列定义和操作按钮");
        crudGrid.setScenarioType("CRUD_GRID");
        crudGrid.setTriggerCapability("create_grid");
        ClsValidationStep.ScenarioChecklist gridChecklist = checklists.get("CRUD_GRID");
        if (gridChecklist != null) {
            crudGrid.setValidationChecklist(gridChecklist.getItems());
        }
        crudGrid.setRequiredComponents(Arrays.asList("TreeGrid", "Button", "PAGECTX"));
        crudGrid.setRequiredEvents(Arrays.asList("RELOAD", "GridCallBack"));
        scenarioDefinitions.put("CRUD_GRID", crudGrid);

        ScenarioDefinition navigation = new ScenarioDefinition();
        navigation.setName("导航");
        navigation.setDescription("包含导航树和内容区域的导航场景，需要层级结构和联动事件");
        navigation.setScenarioType("NAVIGATION");
        navigation.setTriggerCapability("create_nav");
        ClsValidationStep.ScenarioChecklist navChecklist = checklists.get("NAVIGATION");
        if (navChecklist != null) {
            navigation.setValidationChecklist(navChecklist.getItems());
        }
        navigation.setRequiredComponents(Arrays.asList("NavTree", "PAGECTX"));
        navigation.setRequiredEvents(Arrays.asList("SELECT", "NavCallBack"));
        scenarioDefinitions.put("NAVIGATION", navigation);

        ScenarioDefinition dashboard = new ScenarioDefinition();
        dashboard.setName("仪表盘");
        dashboard.setDescription("包含KPI指标、图表、数据表格的仪表盘场景，需要区域划分和多种展示组件");
        dashboard.setScenarioType("DASHBOARD");
        dashboard.setTriggerCapability("create_dashboard");
        ClsValidationStep.ScenarioChecklist dashChecklist = checklists.get("DASHBOARD");
        if (dashChecklist != null) {
            dashboard.setValidationChecklist(dashChecklist.getItems());
        }
        dashboard.setRequiredComponents(Arrays.asList("Layout", "Gallery", "ECharts", "TreeGrid", "PAGECTX"));
        dashboard.setRequiredEvents(Arrays.asList("TOGGLE", "LayoutCallBack"));
        scenarioDefinitions.put("DASHBOARD", dashboard);

        ScenarioDefinition layout = new ScenarioDefinition();
        layout.setName("布局");
        layout.setDescription("包含区域划分的布局场景，需要多区域和切换事件");
        layout.setScenarioType("LAYOUT");
        layout.setTriggerCapability("create_layout");
        ClsValidationStep.ScenarioChecklist layoutChecklist = checklists.get("LAYOUT");
        if (layoutChecklist != null) {
            layout.setValidationChecklist(layoutChecklist.getItems());
        }
        layout.setRequiredComponents(Arrays.asList("Layout", "PAGECTX"));
        layout.setRequiredEvents(Arrays.asList("TOGGLE", "LayoutCallBack"));
        scenarioDefinitions.put("LAYOUT", layout);

        log.info("[ScenarioValidationKnowledge] 内置场景知识初始化完成: {} 个场景", scenarioDefinitions.size());
    }

    public ScenarioDefinition getScenarioDefinition(String scenarioType) {
        return scenarioDefinitions.get(scenarioType);
    }

    public List<String> getValidationChecklist(String scenarioType) {
        ScenarioDefinition def = scenarioDefinitions.get(scenarioType);
        if (def != null && def.hasValidationChecklist()) {
            return def.getValidationChecklist();
        }
        return Collections.emptyList();
    }

    public List<String> getRequiredComponents(String scenarioType) {
        ScenarioDefinition def = scenarioDefinitions.get(scenarioType);
        if (def != null) {
            return def.getRequiredComponents();
        }
        return Collections.emptyList();
    }

    public List<String> getRequiredEvents(String scenarioType) {
        ScenarioDefinition def = scenarioDefinitions.get(scenarioType);
        if (def != null) {
            return def.getRequiredEvents();
        }
        return Collections.emptyList();
    }

    public Collection<ScenarioDefinition> getAllScenarioDefinitions() {
        return Collections.unmodifiableCollection(scenarioDefinitions.values());
    }

    public void registerScenarioDefinition(String scenarioType, ScenarioDefinition definition) {
        scenarioDefinitions.put(scenarioType, definition);
        log.info("[ScenarioValidationKnowledge] 注册场景知识: type={}, name={}", scenarioType, definition.getName());
    }

    public SkillsMdDocument toSkillsMdDocument() {
        SkillsMdDocument doc = new SkillsMdDocument();
        doc.setName("场景完整性检测知识库");
        doc.setVersion("1.0.0");
        doc.setOverview("内置场景完整性检测知识，包含CRUD表单、CRUD列表、导航、仪表盘、布局等场景的检测清单和必要组件/事件定义。");

        for (ScenarioDefinition def : scenarioDefinitions.values()) {
            doc.addScenario(def);
        }

        return doc;
    }

    public String toMarkdown() {
        StringBuilder sb = new StringBuilder();
        sb.append("# 场景完整性检测知识库\n\n");
        sb.append("版本: 1.0.0\n\n");
        sb.append("## 概述\n\n");
        sb.append("内置场景完整性检测知识，包含以下场景的检测清单和必要组件/事件定义。\n\n");

        sb.append("## 通用检测清单\n\n");
        for (String item : ClsValidationStep.getUniversalChecklist()) {
            sb.append("- ").append(item).append("\n");
        }
        sb.append("\n");

        sb.append("## 使用场景\n\n");
        for (ScenarioDefinition def : scenarioDefinitions.values()) {
            sb.append("### ").append(def.getName()).append("\n\n");
            sb.append("- **类型**: ").append(def.getScenarioType()).append("\n");
            sb.append("- **触发能力**: ").append(def.getTriggerCapability()).append("\n");
            sb.append("- **描述**: ").append(def.getDescription()).append("\n");
            sb.append("- **必需组件**: ").append(String.join("、", def.getRequiredComponents())).append("\n");
            sb.append("- **必需事件**: ").append(String.join("、", def.getRequiredEvents())).append("\n");
            sb.append("- **完整性检测**:\n");
            for (String check : def.getValidationChecklist()) {
                sb.append("  - ").append(check).append("\n");
            }
            sb.append("\n");
        }

        return sb.toString();
    }
}
