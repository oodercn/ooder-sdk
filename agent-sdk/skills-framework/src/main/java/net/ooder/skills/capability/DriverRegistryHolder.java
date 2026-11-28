package net.ooder.skills.capability;

public class DriverRegistryHolder {

    private static volatile DriverRegistry registry;

    public static void setRegistry(DriverRegistry driverRegistry) {
        registry = driverRegistry;
    }

    public static DriverRegistry getRegistry() {
        return registry;
    }
}
