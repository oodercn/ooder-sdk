package net.ooder.scene.component;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import net.ooder.sdk.capability.model.ValidationRule;

/**
 * 组件知识注册中心 - 管理所有ComponentKnowledgeProvider实例
 * 
 * <p>职责：</p>
 * <ul>
 *   <li>注册/查找组件知识提供者</li>
 *   <li>按披露级别获取知识文档</li>
 *   <li>支持通过componentType/uiKey/alias查找</li>
 *   <li>提供校验规则聚合查询</li>
 * </ul>
 */
public class ComponentKnowledgeRegistry {
    
    private static final ComponentKnowledgeRegistry INSTANCE = new ComponentKnowledgeRegistry();
    
    private final Map<String, ComponentKnowledgeProvider> providersByType = new ConcurrentHashMap<>();
    private final Map<String, String> aliasToType = new ConcurrentHashMap<>();
    private final Map<String, String> uiKeyToType = new ConcurrentHashMap<>();
    
    private ComponentKnowledgeRegistry() {
        // 自动发现并注册SPI实现
        initFromSpi();
    }
    
    public static ComponentKnowledgeRegistry getInstance() {
        return INSTANCE;
    }
    
    /** 注册组件知识提供者 */
    public void register(ComponentKnowledgeProvider provider) {
        String type = provider.getComponentType();
        providersByType.put(type, provider);
        
        // 注册UI Key映射
        uiKeyToType.put(provider.getUiKey(), type);
        
        // 注册别名映射
        ComponentIdentity identity = provider.getIdentity();
        if (identity != null && identity.getAliases() != null) {
            for (String alias : identity.getAliases()) {
                aliasToType.put(alias, type);
            }
        }
    }
    
    /** 按componentType查找 */
    public ComponentKnowledgeProvider getProvider(String componentType) {
        if (componentType == null) return null;
        // 直接查找
        ComponentKnowledgeProvider provider = providersByType.get(componentType);
        if (provider != null) return provider;
        // 通过别名查找
        String resolvedType = aliasToType.get(componentType);
        if (resolvedType != null) return providersByType.get(resolvedType);
        // 通过UI Key查找
        resolvedType = uiKeyToType.get(componentType);
        if (resolvedType != null) return providersByType.get(resolvedType);
        return null;
    }
    
    /** 按披露级别获取知识文档 */
    public String getKnowledgeDocument(String componentType, ComponentKnowledgeProvider.DisclosureLevel level) {
        ComponentKnowledgeProvider provider = getProvider(componentType);
        if (provider == null) return null;
        return provider.getKnowledgeDocument(level);
    }
    
    /** 获取所有已注册的组件类型 */
    public Set<String> getRegisteredTypes() {
        return Collections.unmodifiableSet(providersByType.keySet());
    }
    
    /** 获取指定组件类型的校验规则 */
    public List<ValidationRule> getValidationRules(String componentType) {
        ComponentKnowledgeProvider provider = getProvider(componentType);
        if (provider == null) return Collections.emptyList();
        return provider.getValidationRules();
    }
    
    /** 获取指定组件类型的事件-动作模板 */
    public Map<String, List<String>> getEventActionTemplates(String componentType) {
        ComponentKnowledgeProvider provider = getProvider(componentType);
        if (provider == null) return Collections.emptyMap();
        return provider.getEventActionTemplates();
    }
    
    private void initFromSpi() {
        try {
            ServiceLoader<ComponentKnowledgeProvider> loader = 
                ServiceLoader.load(ComponentKnowledgeProvider.class);
            for (ComponentKnowledgeProvider provider : loader) {
                register(provider);
            }
        } catch (Exception e) {
            // SPI加载失败不阻塞启动
        }
    }
}
