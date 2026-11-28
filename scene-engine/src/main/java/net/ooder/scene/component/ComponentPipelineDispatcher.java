package net.ooder.scene.component;

import net.ooder.scene.component.ComponentKnowledgeProvider.*;
import net.ooder.scene.validation.HierarchicalValidator;
import net.ooder.scene.validation.ValidationResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import net.ooder.scene.WorkMode;

/**
 * 组件级管线分发器
 * 
 * <p>当意图层确定组件类型后（用户选定了当前组件或意图分类命中），
 * 将管线分发到组件特定的处理路径：</p>
 * 
 * <ol>
 *   <li>从ComponentKnowledgeRegistry获取组件知识</li>
 *   <li>按披露级别加载知识文档（二次披露机制）</li>
 *   <li>执行组件特定的配置生成（使用NlpConfigGenerator）</li>
 *   <li>执行分级校验（完整性→深度分析→LLM意向触发）</li>
 * </ol>
 * 
 * <h3>分发时机：</h3>
 * <ul>
 *   <li>意图分类完成后，componentType已确定</li>
 *   <li>用户在设计器中选中组件时（inCurrentPage=true）</li>
 *   <li>Build模式下进行流程级模块构建时</li>
 * </ul>
 */
public class ComponentPipelineDispatcher {
    
    private static final Logger log = LoggerFactory.getLogger(ComponentPipelineDispatcher.class);
    
    private final ComponentKnowledgeRegistry registry;
    private final HierarchicalValidator validator;
    
    public ComponentPipelineDispatcher() {
        this.registry = ComponentKnowledgeRegistry.getInstance();
        this.validator = new HierarchicalValidator();
    }
    
    /**
     * 分发到组件级处理管线
     * 
     * @param componentType 组件类型（如 TreeGrid, FormLayout, FChart 等）
     * @param context 分发上下文（含 genJson, userQuery, sceneType, workMode 等）
     * @return 分发结果
     */
    public DispatchResult dispatch(String componentType, DispatchContext context) {
        DispatchResult result = new DispatchResult();
        result.setComponentType(componentType);
        
        // 1. 获取组件知识提供者
        ComponentKnowledgeProvider provider = registry.getProvider(componentType);
        if (provider == null) {
            log.warn("[ComponentPipeline] 未找到组件知识提供者: {}, 使用通用处理", componentType);
            result.setProviderAvailable(false);
            return result;
        }
        result.setProviderAvailable(true);
        
        // 2. 按披露级别加载知识文档（二次披露）
        // L1已由意图识别阶段消费，此处从L2开始
        DisclosureLevel level = determineDisclosureLevel(context);
        String knowledgeDoc = provider.getKnowledgeDocument(level);
        result.setKnowledgeDocument(knowledgeDoc);
        result.setDisclosureLevel(level);
        
        // 3. 获取组件特定的校验规则
        result.setValidationRules(provider.getValidationRules());
        
        // 4. 获取事件-动作映射模板
        result.setEventActionTemplates(provider.getEventActionTemplates());
        result.setCallbackMapping(provider.getCallbackMapping());
        result.setActionMapping(provider.getActionMapping());
        
        // 5. 如果有genJson，执行分级校验
        if (context.getGenJson() != null && !context.getGenJson().isEmpty()) {
            ValidationResult validation = validator.validate(
                context.getGenJson(), 
                componentType, 
                context.getSceneType(),
                context.getUserQuery(),
                context.isRequestLlmValidation()
            );
            result.setValidationResult(validation);
        }
        
        // 6. 获取JS源码关联信息（FULL级别时）
        if (level == DisclosureLevel.FULL) {
            ComponentSourceInfo sourceInfo = provider.getSourceInfo();
            result.setSourceInfo(sourceInfo);
        }
        
        log.info("[ComponentPipeline] 分发完成: componentType={}, level={}, providerAvailable={}, validationPassed={}",
            componentType, level, result.isProviderAvailable(), 
            result.getValidationResult() != null ? result.getValidationResult().isPassed() : "N/A");
        
        return result;
    }
    
    /**
     * 确定披露级别
     * - 配置生成阶段: WITH_SCHEMA
     * - 校验阶段: WITH_SCHEMA
     * - LLM兜底/深度分析: FULL
     */
    private DisclosureLevel determineDisclosureLevel(DispatchContext context) {
        if (context == null) return DisclosureLevel.WITH_SCHEMA;
        
        String phase = context.getPhase();
        if ("validation".equals(phase)) return DisclosureLevel.WITH_SCHEMA;
        if ("deep_analysis".equals(phase) || context.isRequestLlmValidation()) return DisclosureLevel.FULL;
        return DisclosureLevel.WITH_SCHEMA;
    }
    
    // ========== 内部类 ==========
    
    /** 分发上下文 */
    public static class DispatchContext {
        private String genJson;
        private String userQuery;
        private String sceneType;
        private String workMode;
        private String phase;  // generation / validation / deep_analysis
        private boolean requestLlmValidation = false;
        private boolean inCurrentPage = false;
        
        // getters/setters
        public String getGenJson() { return genJson; }
        public void setGenJson(String genJson) { this.genJson = genJson; }
        public String getUserQuery() { return userQuery; }
        public void setUserQuery(String userQuery) { this.userQuery = userQuery; }
        public String getSceneType() { return sceneType; }
        public void setSceneType(String sceneType) { this.sceneType = sceneType; }
        public String getWorkMode() { return workMode; }
        public void setWorkMode(String workMode) { this.workMode = workMode; }
        public String getPhase() { return phase; }
        public void setPhase(String phase) { this.phase = phase; }
        public boolean isRequestLlmValidation() { return requestLlmValidation; }
        public void setRequestLlmValidation(boolean v) { this.requestLlmValidation = v; }
        public boolean isInCurrentPage() { return inCurrentPage; }
        public void setInCurrentPage(boolean v) { this.inCurrentPage = v; }
    }
    
    /** 分发结果 */
    public static class DispatchResult {
        private String componentType;
        private boolean providerAvailable;
        private String knowledgeDocument;
        private DisclosureLevel disclosureLevel;
        private List<?> validationRules;
        private Map<String, List<String>> eventActionTemplates;
        private Map<String, String> callbackMapping;
        private List<String> actionMapping;
        private ValidationResult validationResult;
        private ComponentSourceInfo sourceInfo;
        
        // getters/setters
        public String getComponentType() { return componentType; }
        public void setComponentType(String componentType) { this.componentType = componentType; }
        public boolean isProviderAvailable() { return providerAvailable; }
        public void setProviderAvailable(boolean v) { this.providerAvailable = v; }
        public String getKnowledgeDocument() { return knowledgeDocument; }
        public void setKnowledgeDocument(String v) { this.knowledgeDocument = v; }
        public DisclosureLevel getDisclosureLevel() { return disclosureLevel; }
        public void setDisclosureLevel(DisclosureLevel v) { this.disclosureLevel = v; }
        public List<?> getValidationRules() { return validationRules; }
        public void setValidationRules(List<?> v) { this.validationRules = v; }
        public Map<String, List<String>> getEventActionTemplates() { return eventActionTemplates; }
        public void setEventActionTemplates(Map<String, List<String>> v) { this.eventActionTemplates = v; }
        public Map<String, String> getCallbackMapping() { return callbackMapping; }
        public void setCallbackMapping(Map<String, String> v) { this.callbackMapping = v; }
        public List<String> getActionMapping() { return actionMapping; }
        public void setActionMapping(List<String> v) { this.actionMapping = v; }
        public ValidationResult getValidationResult() { return validationResult; }
        public void setValidationResult(ValidationResult v) { this.validationResult = v; }
        public ComponentSourceInfo getSourceInfo() { return sourceInfo; }
        public void setSourceInfo(ComponentSourceInfo v) { this.sourceInfo = v; }
    }
}
