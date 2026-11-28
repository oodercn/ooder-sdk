package net.ooder.annotation.spi;

import net.ooder.annotation.ui.ComponentType;
import net.ooder.annotation.ui.ModuleViewType;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class A2uiSkillRegistrySPI {

    private static final Logger log = LoggerFactory.getLogger(A2uiSkillRegistrySPI.class);

    private static volatile A2uiSkillRegistrySPI instance;
    private final List<A2uiSkillRegistry> registries = new ArrayList<>();
    private final Map<String, String> classNameCache = new ConcurrentHashMap<>();
    private final Map<String, Class<?>> classCache = new ConcurrentHashMap<>();
    private final Map<String, String> componentTypeToSkillIdCache = new ConcurrentHashMap<>();

    private A2uiSkillRegistrySPI() {
        loadRegistries();
    }

    public static A2uiSkillRegistrySPI getInstance() {
        if (instance == null) {
            synchronized (A2uiSkillRegistrySPI.class) {
                if (instance == null) {
                    instance = new A2uiSkillRegistrySPI();
                }
            }
        }
        return instance;
    }

    private void loadRegistries() {
        try {
            ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
            if (classLoader == null) {
                classLoader = A2uiSkillRegistrySPI.class.getClassLoader();
            }

            java.util.ServiceLoader<A2uiSkillRegistry> loader = java.util.ServiceLoader.load(
                A2uiSkillRegistry.class, classLoader);

            for (A2uiSkillRegistry registry : loader) {
                registries.add(registry);
            }

            registries.sort(Comparator.comparingInt(A2uiSkillRegistry::getPriority));

        } catch (Exception e) {
            log.error("[A2uiSkillRegistrySPI] Failed to load registries: {}", e.getMessage());
        }
    }

    public String getSkillClassName(String skillId) {
        String cachedClassName = classNameCache.get(skillId);
        if (cachedClassName != null) {
            return cachedClassName;
        }

        for (A2uiSkillRegistry registry : registries) {
            try {
                String className = registry.getSkillClassName(skillId);
                if (className != null && !className.isEmpty()) {
                    classNameCache.put(skillId, className);
                    return className;
                }
            } catch (Exception e) {
                // continue
            }
        }

        return null;
    }

    public Class<?> getSkillClass(String skillId) {
        Class<?> cachedClass = classCache.get(skillId);
        if (cachedClass != null) {
            return cachedClass;
        }

        for (A2uiSkillRegistry registry : registries) {
            try {
                Class<?> clazz = registry.getSkillClass(skillId);
                if (clazz != null) {
                    classCache.put(skillId, clazz);
                    return clazz;
                }
            } catch (Exception e) {
                // continue
            }
        }

        return null;
    }

    public Set<String> getSkillIds() {
        Set<String> allIds = new LinkedHashSet<>();
        for (A2uiSkillRegistry registry : registries) {
            try {
                Set<String> ids = registry.getSkillIds();
                if (ids != null) {
                    allIds.addAll(ids);
                }
            } catch (Exception e) {
                // continue
            }
        }
        return allIds;
    }

    public String getCategory(String skillId) {
        for (A2uiSkillRegistry registry : registries) {
            try {
                String category = registry.getCategory(skillId);
                if (category != null && !category.isEmpty()) {
                    return category;
                }
            } catch (Exception e) {
                // continue
            }
        }
        return null;
    }

    public ModuleViewType getModuleViewType(String skillId) {
        for (A2uiSkillRegistry registry : registries) {
            try {
                ModuleViewType viewType = registry.getModuleViewType(skillId);
                if (viewType != null) {
                    return viewType;
                }
            } catch (Exception e) {
                // continue
            }
        }
        return null;
    }

    public ComponentType getComponentType(String skillId) {
        for (A2uiSkillRegistry registry : registries) {
            try {
                ComponentType compType = registry.getComponentType(skillId);
                if (compType != null) {
                    return compType;
                }
            } catch (Exception e) {
                // continue
            }
        }
        return null;
    }

    public String findSkillIdByComponentType(String componentType) {
        String cachedSkillId = componentTypeToSkillIdCache.get(componentType);
        if (cachedSkillId != null) {
            return cachedSkillId;
        }

        for (A2uiSkillRegistry registry : registries) {
            try {
                String skillId = registry.findSkillIdByComponentType(componentType);
                if (skillId != null && !skillId.isEmpty()) {
                    componentTypeToSkillIdCache.put(componentType, skillId);
                    return skillId;
                }
            } catch (Exception e) {
                // continue
            }
        }

        return null;
    }

    public void clearCache() {
        classNameCache.clear();
        classCache.clear();
        componentTypeToSkillIdCache.clear();
    }

    public void reload() {
        registries.clear();
        classNameCache.clear();
        classCache.clear();
        componentTypeToSkillIdCache.clear();
        loadRegistries();
    }
}
