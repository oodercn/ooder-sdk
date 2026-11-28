package net.ooder.annotation.spi;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class NlpComponentRegistrySPI {
    private static final Logger log = LoggerFactory.getLogger(NlpComponentRegistrySPI.class);

    private static volatile NlpComponentRegistrySPI instance;
    private final List<NlpComponentRegistry> registries = new ArrayList<>();
    private final Map<String, String> classNameCache = new ConcurrentHashMap<>();
    private final Map<String, Class<?>> classCache = new ConcurrentHashMap<>();

    private NlpComponentRegistrySPI() {
        loadRegistries();
    }

    public static NlpComponentRegistrySPI getInstance() {
        if (instance == null) {
            synchronized (NlpComponentRegistrySPI.class) {
                if (instance == null) {
                    instance = new NlpComponentRegistrySPI();
                }
            }
        }
        return instance;
    }

    private void loadRegistries() {
        try {
            ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
            if (classLoader == null) {
                classLoader = NlpComponentRegistrySPI.class.getClassLoader();
            }

            java.util.ServiceLoader<NlpComponentRegistry> loader = java.util.ServiceLoader.load(
                NlpComponentRegistry.class, classLoader);

            for (NlpComponentRegistry registry : loader) {
                registries.add(registry);
            }

            registries.sort(Comparator.comparingInt(NlpComponentRegistry::getPriority));

            log.info("[NlpComponentRegistrySPI] Loaded {} registries", registries.size());

        } catch (Exception e) {
            log.error("[NlpComponentRegistrySPI] Failed to load registries: {}", e.getMessage());
            e.printStackTrace();
        }
    }

    public String getNlpComponentClassName(String componentType) {
        String cachedClassName = classNameCache.get(componentType);
        if (cachedClassName != null) {
            return cachedClassName;
        }

        for (NlpComponentRegistry registry : registries) {
            try {
                String className = registry.getNlpComponentClassName(componentType);
                if (className != null && !className.isEmpty()) {
                    classNameCache.put(componentType, className);
                    return className;
                }
            } catch (Exception e) {
                log.warn("[NlpComponentRegistrySPI] Registry {} failed for {}: {}", registry.getClass().getName(), componentType, e.getMessage());
            }
        }

        return null;
    }

    public Class<?> getNlpComponentClass(String componentType) {
        Class<?> cachedClass = classCache.get(componentType);
        if (cachedClass != null) {
            return cachedClass;
        }

        for (NlpComponentRegistry registry : registries) {
            try {
                Class<?> clazz = registry.getNlpComponentClass(componentType);
                if (clazz != null) {
                    classCache.put(componentType, clazz);
                    return clazz;
                }
            } catch (Exception e) {
                log.warn("[NlpComponentRegistrySPI] Registry {} failed for {}: {}", registry.getClass().getName(), componentType, e.getMessage());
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
