package net.ooder.domain.spi.artifact;

import java.util.List;

/**
 * 产出物登记端口（SPI）。
 *
 * <p>业务域把生成的交付物（审计报告、转换后的表格等）登记进宿主产出物台账，
 * 以便在会话里以「产出物横幅」呈现。台账实现
 * {@code net.ooder.studio.chat.artifact.ArtifactRegistry} 属 Studio 内核，
 * 沙箱（ooder-test）不含内核 —— 故用本端口解耦。</p>
 *
 * <p>{@link ArtifactItem} 字段与内核 {@code ArtifactRegistry.Item} 一一对应，
 * 适配器负责双向映射（不共享实现类，避免业务侧再被内核类型绑死）。</p>
 *
 * @author OODER Team
 * @since 2026-10-29（finance 内核解耦 P0-2）
 */
public interface ArtifactRegistryPort {

    /** 登记一个产出物（以会话为键）。 */
    void put(String conversationId, ArtifactItem item);

    /** 列出某会话（可按流程实例过滤）的产出物，{@code limit<=0} 表示不限制。 */
    List<ArtifactItem> list(String conversationId, String processInstId, int limit);

    /**
     * ★ 2026-11-20：**退役**命中的产出物（从横幅/清单隐去，但不删除文件，仍可追溯）。
     *
     * <p>用于「新版本取代旧版本」：如业务报表回传成功后，上一版不应继续出现在产出物横幅里，
     * 否则用户点开的仍是旧文件。</p>
     *
     * @param conversationId 会话 ID
     * @param match          命中即退役；实现方以条目 {@code name} 作退役标记
     * @return 本次新退役的条目数（已退役过的不重复计数）
     */
    default int retire(String conversationId, java.util.function.Predicate<ArtifactItem> match) {
        return 0;
    }

    /** 该条目是否已退役（供磁盘扫描等旁路来源在读取侧过滤） */
    default boolean isRetired(String conversationId, ArtifactItem item) {
        return false;
    }

    /** 产出物条目（字段语义与内核 Item 保持一致）。 */
    class ArtifactItem {
        public String id;
        public String conversationId;
        public String processInstId;
        public String activityId;
        public String name;
        public String type;
        public String url;
        public String path;
        public long at;
        public boolean editable;
    }
}
