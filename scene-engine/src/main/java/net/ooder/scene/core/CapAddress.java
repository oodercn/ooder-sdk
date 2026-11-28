package net.ooder.scene.core;

/**
 * CAP 能力地址（统一版本）
 *
 * <p>封装能力地址（00-FF），提供地址解析、分类和域管理功能。</p>
 * <p>兼容 scene-engine 原有 String 构造方式，同时支持 agent-sdk 的 int + domainId 构造方式。</p>
 *
 * <h3>地址空间划分：</h3>
 * <ul>
 *   <li>00-3F (0-63) - 系统能力（SYSTEM）：框架核心功能，全局可访问</li>
 *   <li>40-9F (64-159) - 通用能力（COMMON）：业务通用功能，场景内可访问</li>
 *   <li>A0-FF (160-255) - 扩展能力（EXTENSION）：第三方扩展，同域可访问</li>
 * </ul>
 *
 * <h3>使用示例：</h3>
 * <pre>
 * // 方式1：兼容旧版 String 构造
 * CapAddress address = new CapAddress("40");
 *
 * // 方式2：int + domainId 构造
 * CapAddress address = new CapAddress(0x42, "myDomain");
 *
 * // 方式3：工厂方法
 * CapAddress address = CapAddress.of(0x42);
 * CapAddress address = CapAddress.of(0x42, "myDomain");
 * CapAddress address = CapAddress.fromHex("42");
 * CapAddress address = CapAddress.ofZone(AddressZone.COMMON, "myDomain");
 * </pre>
 *
 * @author Ooder Team
 * @version 2.4
 * @since 0.7.0
 * @see CapRouter
 */
public class CapAddress {

    /**
     * 地址区域枚举
     */
    public enum AddressZone {
        /** 系统区：00-3F (0-63)，核心系统能力，全局可访问 */
        SYSTEM(0x00, 0x3F, "系统区", "SYSTEM"),

        /** 通用区：40-9F (64-159)，通用业务能力，场景内可访问 */
        COMMON(0x40, 0x9F, "通用区", "COMMON"),

        /** 扩展区：A0-FF (160-255)，扩展能力（私有域），同域可访问 */
        EXTENSION(0xA0, 0xFF, "扩展区", "EXTENSION");

        private final int start;
        private final int end;
        private final String name;
        private final String code;

        AddressZone(int start, int end, String name, String code) {
            this.start = start;
            this.end = end;
            this.name = name;
            this.code = code;
        }

        public int getStart() {
            return start;
        }

        public int getEnd() {
            return end;
        }

        public String getName() {
            return name;
        }

        public String getCode() {
            return code;
        }

        /**
         * 根据地址值获取所属区域
         *
         * @param address 地址 (0-255)
         * @return 地址区域
         */
        public static AddressZone fromAddress(int address) {
            if (address < 0 || address > 255) {
                return null;
            }
            if (address <= SYSTEM.end) {
                return SYSTEM;
            } else if (address <= COMMON.end) {
                return COMMON;
            } else {
                return EXTENSION;
            }
        }

        /**
         * 根据分类字符串获取区域（兼容旧版 getCategory 返回值）
         *
         * @param category 分类字符串（SYSTEM/COMMON/EXTENSION）
         * @return 地址区域，未知则返回 null
         */
        public static AddressZone fromCategory(String category) {
            if (category == null) return null;
            switch (category.toUpperCase()) {
                case "SYSTEM": return SYSTEM;
                case "COMMON":
                case "GENERAL": return COMMON;
                case "EXTENSION": return EXTENSION;
                default: return null;
            }
        }
    }

    /** 地址整数值（0-255） */
    private final int addressValue;

    /** 域ID */
    private final String domainId;

    /** 地址区域 */
    private final AddressZone zone;

    /**
     * 兼容旧版构造器 - 从十六进制字符串创建地址（默认域）
     *
     * @param address 地址值（十六进制字符串，如 "40"）
     */
    public CapAddress(String address) {
        int parsed = parseHex(address);
        this.addressValue = parsed;
        this.domainId = "default";
        this.zone = AddressZone.fromAddress(parsed);
    }

    /**
     * 从整数值和域ID创建地址
     *
     * @param address 地址值（0-255）
     * @param domainId 域ID
     */
    public CapAddress(int address, String domainId) {
        if (address < 0 || address > 255) {
            throw new IllegalArgumentException("Address must be between 00 and FF (0-255)");
        }
        this.addressValue = address;
        this.domainId = domainId != null ? domainId : "default";
        this.zone = AddressZone.fromAddress(address);
    }

    /**
     * 从整数值创建地址（默认域）
     *
     * @param address 地址值（0-255）
     */
    public CapAddress(int address) {
        this(address, "default");
    }

    // ==================== 工厂方法 ====================

    /**
     * 创建CAP地址（默认域）
     *
     * @param address 地址 (0-255)
     * @return CAP地址
     */
    public static CapAddress of(int address) {
        return new CapAddress(address);
    }

    /**
     * 创建CAP地址（指定域）
     *
     * @param address 地址 (0-255)
     * @param domainId 域ID
     * @return CAP地址
     */
    public static CapAddress of(int address, String domainId) {
        return new CapAddress(address, domainId);
    }

    /**
     * 从十六进制字符串创建CAP地址（默认域）
     *
     * @param hex 十六进制字符串（如 "01"、"0x42"）
     * @return CAP地址
     */
    public static CapAddress fromHex(String hex) {
        return new CapAddress(hex);
    }

    /**
     * 从十六进制字符串创建CAP地址（指定域）
     *
     * @param hex 十六进制字符串
     * @param domainId 域ID
     * @return CAP地址
     */
    public static CapAddress fromHex(String hex, String domainId) {
        return new CapAddress(parseHex(hex), domainId);
    }

    /**
     * 在指定区域创建地址（指定域）
     *
     * @param zone 地址区域
     * @param domainId 域ID
     * @return CAP地址
     */
    public static CapAddress ofZone(AddressZone zone, String domainId) {
        if (zone == null) {
            throw new IllegalArgumentException("Zone must not be null");
        }
        int address = zone.start + (int) (Math.random() * (zone.end - zone.start + 1));
        return new CapAddress(address, domainId);
    }

    /**
     * 在指定区域创建地址（默认域）
     *
     * @param zone 地址区域
     * @return CAP地址
     */
    public static CapAddress ofZone(AddressZone zone) {
        return ofZone(zone, "default");
    }

    // ==================== 兼容旧版方法 ====================

    /**
     * 获取地址值（十六进制字符串）
     *
     * @return 地址值（如 "40"）
     */
    public String getAddress() {
        return String.format("%02X", addressValue);
    }

    /**
     * 获取地址分类（兼容旧版）
     *
     * @return 分类（SYSTEM/COMMON/EXTENSION/UNKNOWN）
     */
    public String getCategory() {
        return zone != null ? zone.code : "UNKNOWN";
    }

    /**
     * 判断是否为系统能力
     *
     * @return 是否为系统能力
     */
    public boolean isSystem() {
        return zone == AddressZone.SYSTEM;
    }

    /**
     * 判断是否为通用能力
     *
     * @return 是否为通用能力
     */
    public boolean isCommon() {
        return zone == AddressZone.COMMON;
    }

    /**
     * 判断是否为扩展能力
     *
     * @return 是否为扩展能力
     */
    public boolean isExtension() {
        return zone == AddressZone.EXTENSION;
    }

    /**
     * 验证地址是否有效
     *
     * @return 是否有效
     */
    public boolean isValid() {
        return zone != null;
    }

    /**
     * 获取地址的整数值
     *
     * @return 整数值（0-255），无效返回 -1
     */
    public int toInt() {
        return addressValue;
    }

    // ==================== 新增方法 ====================

    /**
     * 获取地址整数值
     *
     * @return 地址整数值（0-255）
     */
    public int getAddressValue() {
        return addressValue;
    }

    /**
     * 获取域ID
     *
     * @return 域ID
     */
    public String getDomainId() {
        return domainId;
    }

    /**
     * 获取地址区域
     *
     * @return 地址区域
     */
    public AddressZone getZone() {
        return zone;
    }

    /**
     * 检查地址是否在指定区域
     *
     * @param zone 区域
     * @return true表示在该区域
     */
    public boolean isInZone(AddressZone zone) {
        return this.zone == zone;
    }

    /**
     * 检查访问权限
     *
     * @param sourceDomain 源域ID
     * @return true表示有权限访问
     */
    public boolean isAccessibleFrom(String sourceDomain) {
        if (zone == null) return false;
        switch (zone) {
            case SYSTEM:
            case COMMON:
                return true;
            case EXTENSION:
                return domainId.equals(sourceDomain);
            default:
                return false;
        }
    }

    /**
     * 转换为十六进制字符串
     *
     * @return 十六进制字符串（如 "01"）
     */
    public String toHex() {
        return String.format("%02X", addressValue);
    }

    /**
     * 转换为完整字符串（域ID:地址）
     *
     * @return 完整字符串
     */
    public String toFullString() {
        return domainId + ":" + toHex();
    }

    /**
     * 转换为 scene-engine 格式的 CapAddress（返回自身，已统一）
     *
     * @return scene-engine CapAddress
     */
    public CapAddress toSceneEngineCapAddress() {
        return this;
    }

    /**
     * 验证地址字符串是否有效（静态方法，兼容 agent-sdk 调用方式）
     *
     * @param address 地址字符串
     * @return true表示有效
     */
    public static boolean isValidAddress(String address) {
        if (address == null || address.isEmpty()) {
            return false;
        }
        try {
            int addr = parseHex(address);
            return addr >= 0x00 && addr <= 0xFF;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    @Override
    public String toString() {
        if (zone != null) {
            return toFullString() + " [" + zone.getName() + "]";
        }
        return toFullString() + " [UNKNOWN]";
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (obj == null || getClass() != obj.getClass()) return false;
        CapAddress that = (CapAddress) obj;
        return addressValue == that.addressValue && domainId.equals(that.domainId);
    }

    @Override
    public int hashCode() {
        return 31 * addressValue + domainId.hashCode();
    }

    // ==================== 内部方法 ====================

    /**
     * 解析十六进制字符串（支持 "40"、"0x40" 等格式）
     */
    private static int parseHex(String hex) {
        if (hex == null || hex.isEmpty()) {
            throw new NumberFormatException("Null or empty hex string");
        }
        String normalized = hex.trim();
        if (normalized.startsWith("0x") || normalized.startsWith("0X")) {
            normalized = normalized.substring(2);
        }
        return Integer.parseInt(normalized, 16);
    }
}
