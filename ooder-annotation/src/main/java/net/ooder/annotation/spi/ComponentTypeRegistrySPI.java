package net.ooder.annotation.spi;

import net.ooder.annotation.ui.ComponentType;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ComponentType 注册 SPI 管理器
 * 负责加载和管理所有的 ComponentTypeRegistry 实现
 */
public class ComponentTypeRegistrySPI {

    private static final Logger log = LoggerFactory.getLogger(ComponentTypeRegistrySPI.class);
    
    private static volatile ComponentTypeRegistrySPI instance;
    private final List<ComponentTypeRegistry> registries = new ArrayList<>();
    private final Map<ComponentType, String> classNameCache = new ConcurrentHashMap<>();
    private final Map<ComponentType, Class<?>> classCache = new ConcurrentHashMap<>();
    
    private ComponentTypeRegistrySPI() {
        loadRegistries();
    }
    
    public static ComponentTypeRegistrySPI getInstance() {
        if (instance == null) {
            synchronized (ComponentTypeRegistrySPI.class) {
                if (instance == null) {
                    instance = new ComponentTypeRegistrySPI();
                }
            }
        }
        return instance;
    }
    
    /**
     * 加载所有的 SPI 实现
     */
    private void loadRegistries() {
        try {
            ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
            if (classLoader == null) {
                classLoader = ComponentTypeRegistrySPI.class.getClassLoader();
            }
            
            java.util.ServiceLoader<ComponentTypeRegistry> loader = java.util.ServiceLoader.load(
                ComponentTypeRegistry.class, classLoader);
            
            for (ComponentTypeRegistry registry : loader) {
                registries.add(registry);
            }
            
            // 按优先级排序
            registries.sort(Comparator.comparingInt(ComponentTypeRegistry::getPriority));
            
            log.info("[ComponentTypeRegistrySPI] Loaded {} registries", registries.size());
            
        } catch (Exception e) {
            log.error("[ComponentTypeRegistrySPI] Failed to load registries: {}", e.getMessage());
            e.printStackTrace();
        }
    }
    
    /**
     * 获取指定 ComponentType 对应的组件类名
     * 
     * @param componentType 组件类型
     * @return 组件类的完整类名，如果找不到则返回 null
     */
    public String getComponentClassName(ComponentType componentType) {
        // 先从缓存获取
        String cachedClassName = classNameCache.get(componentType);
        if (cachedClassName != null) {
            return cachedClassName;
        }
        
        // 遍历所有注册器
        for (ComponentTypeRegistry registry : registries) {
            try {
                String className = registry.getComponentClassName(componentType);
                if (className != null && !className.isEmpty()) {
                    // 缓存结果
                    classNameCache.put(componentType, className);
                    return className;
                }
            } catch (Exception e) {
                log.error("[ComponentTypeRegistrySPI] Registry {} failed for {}: {}", registry.getClass().getName(), componentType, e.getMessage());
            }
        }
        
        return null;
    }
    
    /**
     * 获取指定 ComponentType 对应的组件类
     * 
     * @param componentType 组件类型
     * @return 组件类，如果找不到则返回 null
     */
    public Class<?> getComponentClass(ComponentType componentType) {
        // 先从缓存获取
        Class<?> cachedClass = classCache.get(componentType);
        if (cachedClass != null) {
            return cachedClass;
        }
        
        // 遍历所有注册器
        for (ComponentTypeRegistry registry : registries) {
            try {
                Class<?> clazz = registry.getComponentClass(componentType);
                if (clazz != null) {
                    // 缓存结果
                    classCache.put(componentType, clazz);
                    return clazz;
                }
            } catch (Exception e) {
                log.error("[ComponentTypeRegistrySPI] Registry {} failed for {}: {}", registry.getClass().getName(), componentType, e.getMessage());
            }
        }
        
        return null;
    }
    
    /**
     * 清除缓存（用于热更新场景）
     */
    public void clearCache() {
        classNameCache.clear();
        classCache.clear();
    }
    
    /**
     * 重新加载所有注册器
     */
    public void reload() {
        registries.clear();
        classNameCache.clear();
        classCache.clear();
        loadRegistries();
    }
}
