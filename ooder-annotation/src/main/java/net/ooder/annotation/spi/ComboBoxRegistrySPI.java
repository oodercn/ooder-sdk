package net.ooder.annotation.spi;

import net.ooder.annotation.ui.ComboInputType;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class ComboBoxRegistrySPI {

    private static final Logger log = LoggerFactory.getLogger(ComboBoxRegistrySPI.class);

    private static volatile ComboBoxRegistrySPI instance;
    private final List<ComboBoxRegistry> registries = new ArrayList<>();
    private final Map<ComboInputType, String> metaClassNameCache = new ConcurrentHashMap<>();
    private final Map<ComboInputType, Class<?>> metaClassCache = new ConcurrentHashMap<>();
    private final Map<ComboInputType, String> componentClassNameCache = new ConcurrentHashMap<>();
    private final Map<ComboInputType, Class<?>> componentClassCache = new ConcurrentHashMap<>();

    private ComboBoxRegistrySPI() {
        loadRegistries();
    }

    public static ComboBoxRegistrySPI getInstance() {
        if (instance == null) {
            synchronized (ComboBoxRegistrySPI.class) {
                if (instance == null) {
                    instance = new ComboBoxRegistrySPI();
                }
            }
        }
        return instance;
    }

    private void loadRegistries() {
        try {
            ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
            if (classLoader == null) {
                classLoader = ComboBoxRegistrySPI.class.getClassLoader();
            }

            java.util.ServiceLoader<ComboBoxRegistry> loader = java.util.ServiceLoader.load(
                ComboBoxRegistry.class, classLoader);

            for (ComboBoxRegistry registry : loader) {
                registries.add(registry);
            }

            registries.sort(Comparator.comparingInt(ComboBoxRegistry::getPriority));

            log.info("[ComboBoxRegistrySPI] Loaded {} registries", registries.size());

        } catch (Exception e) {
            System.err.println("[ComboBoxRegistrySPI] Failed to load registries: " + e.getMessage());
            e.printStackTrace();
        }
    }

    public String getComboBoxMetaClassName(ComboInputType inputType) {
        String cached = metaClassNameCache.get(inputType);
        if (cached != null) return cached;

        for (ComboBoxRegistry registry : registries) {
            try {
                String className = registry.getComboBoxMetaClassName(inputType);
                if (className != null && !className.isEmpty()) {
                    metaClassNameCache.put(inputType, className);
                    return className;
                }
            } catch (Exception e) {
                log.error("[ComboBoxRegistrySPI] Registry {} failed for {}: {}", registry.getClass().getName(), inputType, e.getMessage());
            }
        }
        return null;
    }

    public Class<?> getComboBoxMetaClass(ComboInputType inputType) {
        Class<?> cached = metaClassCache.get(inputType);
        if (cached != null) return cached;

        for (ComboBoxRegistry registry : registries) {
            try {
                Class<?> clazz = registry.getComboBoxMetaClass(inputType);
                if (clazz != null) {
                    metaClassCache.put(inputType, clazz);
                    return clazz;
                }
            } catch (Exception e) {
                log.error("[ComboBoxRegistrySPI] Registry {} failed for {}: {}", registry.getClass().getName(), inputType, e.getMessage());
            }
        }
        return null;
    }

    public String getComboBoxComponentClassName(ComboInputType inputType) {
        String cached = componentClassNameCache.get(inputType);
        if (cached != null) return cached;

        for (ComboBoxRegistry registry : registries) {
            try {
                String className = registry.getComboBoxComponentClassName(inputType);
                if (className != null && !className.isEmpty()) {
                    componentClassNameCache.put(inputType, className);
                    return className;
                }
            } catch (Exception e) {
                log.error("[ComboBoxRegistrySPI] Registry {} failed for {}: {}", registry.getClass().getName(), inputType, e.getMessage());
            }
        }
        return null;
    }

    public Class<?> getComboBoxComponentClass(ComboInputType inputType) {
        Class<?> cached = componentClassCache.get(inputType);
        if (cached != null) return cached;

        for (ComboBoxRegistry registry : registries) {
            try {
                Class<?> clazz = registry.getComboBoxComponentClass(inputType);
                if (clazz != null) {
                    componentClassCache.put(inputType, clazz);
                    return clazz;
                }
            } catch (Exception e) {
                log.error("[ComboBoxRegistrySPI] Registry {} failed for {}: {}", registry.getClass().getName(), inputType, e.getMessage());
            }
        }
        return null;
    }

    public void clearCache() {
        metaClassNameCache.clear();
        metaClassCache.clear();
        componentClassNameCache.clear();
        componentClassCache.clear();
    }

    public void reload() {
        registries.clear();
        clearCache();
        loadRegistries();
    }
}
