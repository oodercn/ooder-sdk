package net.ooder.annotation.spi;

import net.ooder.annotation.ui.ComponentType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class WidgetMetaRegistrySPI {
    private static final Logger log = LoggerFactory.getLogger(WidgetMetaRegistrySPI.class);

    private static volatile WidgetMetaRegistrySPI instance;
    private final List<WidgetMetaRegistry> registries = new ArrayList<>();
    private final Map<ComponentType, String> classNameCache = new ConcurrentHashMap<>();
    private final Map<ComponentType, Class<?>> classCache = new ConcurrentHashMap<>();

    private WidgetMetaRegistrySPI() {
        loadRegistries();
    }

    public static WidgetMetaRegistrySPI getInstance() {
        if (instance == null) {
            synchronized (WidgetMetaRegistrySPI.class) {
                if (instance == null) {
                    instance = new WidgetMetaRegistrySPI();
                }
            }
        }
        return instance;
    }

    private void loadRegistries() {
        try {
            ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
            if (classLoader == null) {
                classLoader = WidgetMetaRegistrySPI.class.getClassLoader();
            }

            java.util.ServiceLoader<WidgetMetaRegistry> loader = java.util.ServiceLoader.load(
                WidgetMetaRegistry.class, classLoader);

            for (WidgetMetaRegistry registry : loader) {
                registries.add(registry);
            }

            registries.sort(Comparator.comparingInt(WidgetMetaRegistry::getPriority));

            log.info("[WidgetMetaRegistrySPI] Loaded {} registries", registries.size());

        } catch (Exception e) {
            log.error("[WidgetMetaRegistrySPI] Failed to load registries: {}", e.getMessage());
            e.printStackTrace();
        }
    }

    public String getWidgetMetaClassName(ComponentType componentType) {
        String cachedClassName = classNameCache.get(componentType);
        if (cachedClassName != null) {
            return cachedClassName;
        }

        for (WidgetMetaRegistry registry : registries) {
            try {
                String className = registry.getWidgetMetaClassName(componentType);
                if (className != null && !className.isEmpty()) {
                    classNameCache.put(componentType, className);
                    return className;
                }
            } catch (Exception e) {
                log.warn("[WidgetMetaRegistrySPI] Registry {} failed for {}: {}", registry.getClass().getName(), componentType, e.getMessage());
            }
        }

        return null;
    }

    public Class<?> getWidgetMetaClass(ComponentType componentType) {
        Class<?> cachedClass = classCache.get(componentType);
        if (cachedClass != null) {
            return cachedClass;
        }

        for (WidgetMetaRegistry registry : registries) {
            try {
                Class<?> clazz = registry.getWidgetMetaClass(componentType);
                if (clazz != null) {
                    classCache.put(componentType, clazz);
                    return clazz;
                }
            } catch (Exception e) {
                log.warn("[WidgetMetaRegistrySPI] Registry {} failed for {}: {}", registry.getClass().getName(), componentType, e.getMessage());
            }
        }

        return null;
    }

    public void clearCache() {
        classNameCache.clear();
        classCache.clear();
    }

    public void reload() {
        registries.clear();
        classNameCache.clear();
        classCache.clear();
        loadRegistries();
    }
}
