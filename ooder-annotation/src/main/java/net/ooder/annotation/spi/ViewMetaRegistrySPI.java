package net.ooder.annotation.spi;

import net.ooder.annotation.ui.ModuleViewType;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ViewMeta 注册 SPI 管理器
 * 负责加载和管理所有的 ViewMetaRegistry 实现
 */
public class ViewMetaRegistrySPI {

    private static final Logger log = LoggerFactory.getLogger(ViewMetaRegistrySPI.class);
    
    private static final String SPI_FILE = "META-INF/services/net.ooder.annotation.spi.ViewMetaRegistry";
    
    private static volatile ViewMetaRegistrySPI instance;
    private final List<ViewMetaRegistry> registries = new ArrayList<>();
    private final Map<ModuleViewType, String> classNameCache = new ConcurrentHashMap<>();
    
    private ViewMetaRegistrySPI() {
        loadRegistries();
    }
    
    public static ViewMetaRegistrySPI getInstance() {
        if (instance == null) {
            synchronized (ViewMetaRegistrySPI.class) {
                if (instance == null) {
                    instance = new ViewMetaRegistrySPI();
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
                classLoader = ViewMetaRegistrySPI.class.getClassLoader();
            }
            
            java.util.ServiceLoader<ViewMetaRegistry> loader = java.util.ServiceLoader.load(
                ViewMetaRegistry.class, classLoader);
            
            for (ViewMetaRegistry registry : loader) {
                registries.add(registry);
            }
            
            // 按优先级排序
            registries.sort(Comparator.comparingInt(ViewMetaRegistry::getPriority));
            
            log.info("[ViewMetaRegistrySPI] Loaded {} registries", registries.size());
            
        } catch (Exception e) {
            log.error("[ViewMetaRegistrySPI] Failed to load registries: {}", e.getMessage());
            e.printStackTrace();
        }
    }
    
    /**
     * 获取指定 ModuleViewType 对应的 ViewMeta 类名
     * 
     * @param moduleViewType 模块视图类型
     * @return ViewMeta 类的完整类名，如果找不到则返回 null
     */
    public String getViewMetaClassName(ModuleViewType moduleViewType) {
        // 先从缓存获取
        String cachedClassName = classNameCache.get(moduleViewType);
        if (cachedClassName != null) {
            return cachedClassName;
        }
        
        // 遍历所有注册器
        for (ViewMetaRegistry registry : registries) {
            try {
                String className = registry.getViewMetaClassName(moduleViewType);
                if (className != null && !className.isEmpty()) {
                    // 缓存结果
                    classNameCache.put(moduleViewType, className);
                    return className;
                }
            } catch (Exception e) {
                log.error("[ViewMetaRegistrySPI] Registry {} failed for {}: {}", registry.getClass().getName(), moduleViewType, e.getMessage());
            }
        }
        
        return null;
    }
    
    /**
     * 获取指定 ModuleViewType 对应的 ViewMeta 类
     * 
     * @param moduleViewType 模块视图类型
     * @return ViewMeta 类，如果找不到则返回 null
     */
    public Class<?> getViewMetaClass(ModuleViewType moduleViewType) {
        String className = getViewMetaClassName(moduleViewType);
        if (className == null) {
            return null;
        }
        
        try {
            return Class.forName(className);
        } catch (ClassNotFoundException e) {
            log.error("[ViewMetaRegistrySPI] Class not found: {}", className);
            return null;
        }
    }
    
    /**
     * 清除缓存（用于热更新场景）
     */
    public void clearCache() {
        classNameCache.clear();
    }
    
    /**
     * 重新加载所有注册器
     */
    public void reload() {
        registries.clear();
        classNameCache.clear();
        loadRegistries();
    }
}
