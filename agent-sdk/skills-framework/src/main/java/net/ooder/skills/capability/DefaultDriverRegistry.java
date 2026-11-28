package net.ooder.skills.capability;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

public class DefaultDriverRegistry implements DriverRegistry {

    private final ConcurrentHashMap<CapabilityAddress, AtomicCapability> drivers = new ConcurrentHashMap<>();

    @Override
    public void register(CapabilityAddress address, AtomicCapability driver) {
        AtomicCapability prev = drivers.put(address, driver);
        if (prev != null) {
            throw new IllegalStateException("CapabilityAddress " + address.getCode() +
                    " already registered with " + prev.getClass().getName() +
                    ", cannot overwrite with " + driver.getClass().getName());
        }
    }

    @Override
    public void unregister(CapabilityAddress address) {
        drivers.remove(address);
    }

    @Override
    public AtomicCapability getDriver(CapabilityAddress address) {
        return drivers.get(address);
    }

    @Override
    public boolean isRegistered(CapabilityAddress address) {
        return drivers.containsKey(address);
    }

    @Override
    public Set<CapabilityAddress> getRegisteredAddresses() {
        return drivers.keySet();
    }

    @Override
    public Map<CapabilityAddress, AtomicCapability> getDriversByCategory(CapabilityCategory category) {
        return drivers.entrySet().stream()
                .filter(e -> category.contains(e.getKey().getAddress()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }
}
