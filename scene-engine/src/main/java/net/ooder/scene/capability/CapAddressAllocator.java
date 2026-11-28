package net.ooder.scene.capability;

import net.ooder.scene.core.CapAddress;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * CAP 能力地址分配器
 *
 * <p>负责从地址空间中分配能力地址，跟踪已分配地址以防止冲突。</p>
 *
 * <h3>地址空间划分：</h3>
 * <ul>
 *   <li>SYSTEM (00-3F) - 系统能力，通过 allocateSystem() 分配</li>
 *   <li>COMMON (40-9F) - 通用能力，通过 allocateCommon(domainId) 分配</li>
 *   <li>EXTENSION (A0-FF) - 扩展能力，通过 allocateExtension(domainId) 分配</li>
 * </ul>
 *
 * <h3>使用示例：</h3>
 * <pre>
 * // 分配系统能力地址
 * CapAddress sysAddr = allocator.allocateSystem();
 *
 * // 分配通用能力地址
 * CapAddress commonAddr = allocator.allocateCommon("myDomain");
 *
 * // 分配扩展能力地址
 * CapAddress extAddr = allocator.allocateExtension("myDomain");
 *
 * // 释放地址
 * allocator.release(extAddr);
 * </pre>
 *
 * @author Ooder Team
 * @version 1.0
 */
@Component
public class CapAddressAllocator {

    /** 系统区计数器 (00-3F) */
    private final AtomicInteger systemCounter = new AtomicInteger(CapAddress.AddressZone.SYSTEM.getStart());

    /** 通用区计数器 (40-9F) */
    private final AtomicInteger commonCounter = new AtomicInteger(CapAddress.AddressZone.COMMON.getStart());

    /** 扩展区计数器 (A0-FF) */
    private final AtomicInteger extensionCounter = new AtomicInteger(CapAddress.AddressZone.EXTENSION.getStart());

    /** 已分配地址集合（用于防止冲突） */
    private final Set<Integer> allocatedAddresses = ConcurrentHashMap.newKeySet();

    /** 地址到域的映射（用于追踪分配信息） */
    private final Map<Integer, String> addressToDomain = new ConcurrentHashMap<>();

    /**
     * 分配系统能力地址
     *
     * @return 系统区 CapAddress
     * @throws IllegalStateException 如果系统区地址已耗尽
     */
    public CapAddress allocateSystem() {
        return allocate("system", CapAddress.AddressZone.SYSTEM);
    }

    /**
     * 分配通用能力地址
     *
     * @param domainId 域ID
     * @return 通用区 CapAddress
     * @throws IllegalStateException 如果通用区地址已耗尽
     */
    public CapAddress allocateCommon(String domainId) {
        return allocate(domainId, CapAddress.AddressZone.COMMON);
    }

    /**
     * 分配扩展能力地址
     *
     * @param domainId 域ID
     * @return 扩展区 CapAddress
     * @throws IllegalStateException 如果扩展区地址已耗尽
     */
    public CapAddress allocateExtension(String domainId) {
        return allocate(domainId, CapAddress.AddressZone.EXTENSION);
    }

    /**
     * 在指定区域分配地址
     *
     * @param domainId 域ID
     * @param zone 地址区域
     * @return CapAddress
     * @throws IllegalStateException 如果该区域地址已耗尽
     */
    public CapAddress allocate(String domainId, CapAddress.AddressZone zone) {
        if (zone == null) {
            throw new IllegalArgumentException("Zone must not be null");
        }
        if (domainId == null || domainId.isEmpty()) {
            domainId = "default";
        }

        AtomicInteger counter = getCounter(zone);
        int start = zone.getStart();
        int end = zone.getEnd();

        // 从当前计数器位置开始扫描可用地址
        int attempts = 0;
        int rangeSize = end - start + 1;

        while (attempts < rangeSize) {
            int candidate = counter.getAndIncrement();
            // 环绕检查：如果超出范围则回到起始
            if (candidate > end) {
                candidate = start + (candidate - start) % rangeSize;
            }
            if (allocatedAddresses.add(candidate)) {
                addressToDomain.put(candidate, domainId);
                return new CapAddress(candidate, domainId);
            }
            attempts++;
        }

        throw new IllegalStateException("No available addresses in zone " + zone.getName());
    }

    /**
     * 释放已分配的地址
     *
     * @param address 要释放的 CapAddress
     */
    public void release(CapAddress address) {
        if (address == null) {
            return;
        }
        int addrValue = address.getAddressValue();
        allocatedAddresses.remove(addrValue);
        addressToDomain.remove(addrValue);
    }

    /**
     * 检查地址是否已被分配
     *
     * @param address CapAddress
     * @return true 表示已分配
     */
    public boolean isAllocated(CapAddress address) {
        if (address == null) {
            return false;
        }
        return allocatedAddresses.contains(address.getAddressValue());
    }

    /**
     * 检查地址整数值是否已被分配
     *
     * @param addressValue 地址整数值
     * @return true 表示已分配
     */
    public boolean isAllocated(int addressValue) {
        return allocatedAddresses.contains(addressValue);
    }

    /**
     * 获取指定区域的可用地址数量
     *
     * @param zone 地址区域
     * @return 可用地址数量
     */
    public int getAvailableCount(CapAddress.AddressZone zone) {
        if (zone == null) {
            return 0;
        }
        int total = zone.getEnd() - zone.getStart() + 1;
        int used = 0;
        for (int addr : allocatedAddresses) {
            if (addr >= zone.getStart() && addr <= zone.getEnd()) {
                used++;
            }
        }
        return total - used;
    }

    /**
     * 获取地址所属的域
     *
     * @param addressValue 地址整数值
     * @return 域ID，未分配则返回 null
     */
    public String getDomainForAddress(int addressValue) {
        return addressToDomain.get(addressValue);
    }

    private AtomicInteger getCounter(CapAddress.AddressZone zone) {
        switch (zone) {
            case SYSTEM:
                return systemCounter;
            case COMMON:
                return commonCounter;
            case EXTENSION:
                return extensionCounter;
            default:
                throw new IllegalArgumentException("Unknown zone: " + zone);
        }
    }
}
