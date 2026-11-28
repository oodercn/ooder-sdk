package net.ooder.annotation.spi;

import net.ooder.annotation.ui.ComponentType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class AnnotationRegistrySPI {
    private static final Logger log = LoggerFactory.getLogger(AnnotationRegistrySPI.class);

    private static volatile AnnotationRegistrySPI instance;
    private final List<AnnotationRegistry> registries = new ArrayList<>();
    private final Map<ComponentType, String> classNameCache = new ConcurrentHashMap<>();
    private final Map<ComponentType, Class<?>> classCache = new ConcurrentHashMap<>();

    private AnnotationRegistrySPI() {
        loadRegistries();
    }

    public static AnnotationRegistrySPI getInstance() {
        if (instance == null) {
            synchronized (AnnotationRegistrySPI.class) {
                if (instance == null) {
                    instance = new AnnotationRegistrySPI();
                }
            }
        }
        return instance;
    }

    private void loadRegistries() {
        try {
            ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
            if (classLoader == null) {
                classLoader = AnnotationRegistrySPI.class.getClassLoader();
            }

            java.util.ServiceLoader<AnnotationRegistry> loader = java.util.ServiceLoader.load(
                AnnotationRegistry.class, classLoader);

            for (AnnotationRegistry registry : loader) {
                registries.add(registry);
            }

            registries.sort(Comparator.comparingInt(AnnotationRegistry::getPriority));

            log.info("[AnnotationRegistrySPI] Loaded {} registries", registries.size());

        } catch (Exception e) {
            log.error("[AnnotationRegistrySPI] Failed to load registries: {}", e.getMessage());
            e.printStackTrace();
        }
    }

    public String getAnnotationClassName(ComponentType componentType) {
        String cachedClassName = classNameCache.get(componentType);
        if (cachedClassName != null) {
            return cachedClassName;
        }

        for (AnnotationRegistry registry : registries) {
            try {
                String className = registry.getAnnotationClassName(componentType);
                if (className != null && !className.isEmpty()) {
                    classNameCache.put(componentType, className);
                    return className;
                }
            } catch (Exception e) {
                System.err.println("[AnnotationRegistrySPI] Registry " + registry.getClass().getName() +
                    " failed for " + componentType + ": " + e.getMessage());
            }
        }

        return null;
    }

    public Class<?> getAnnotationClass(ComponentType componentType) {
        Class<?> cachedClass = classCache.get(componentType);
        if (cachedClass != null) {
            return cachedClass;
        }

        for (AnnotationRegistry registry : registries) {
            try {
                Class<?> clazz = registry.getAnnotationClass(componentType);
                if (clazz != null) {
                    classCache.put(componentType, clazz);
                    return clazz;
                }
            } catch (Exception e) {
                System.err.println("[AnnotationRegistrySPI] Registry " + registry.getClass().getName() +
                    " failed for " + componentType + ": " + e.getMessage());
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
