package net.ooder.scene.flow.definition;

import java.util.List;

/**
 * 知识卡片来源 SPI —— KB-1/KB-2（2026-09-11）。
 *
 * <p><b>背景</b>：{@code KnowledgeCardTool} 原先内置 14 张硬编码卡片，注释自证"需与客户端
 * {@code bpm-knowledge-cards.json} 保持同步"——形成第二真源。现该工具改为通过本 SPI
 * 获取卡片：宿主进程（studio）注入 DB+VFS 权威源实现；无实现时回落 classpath 本地缓存种子。</p>
 *
 * <p>scene-engine 不依赖 studio 的存储实现，仅依赖本接口，避免引擎反向依赖应用层。</p>
 *
 * @author ooder
 */
public interface KnowledgeCardProvider {

    /**
     * 加载知识卡片（应为"权威源"，即 DB + VFS 口径的数据）。
     *
     * @return 卡片列表；失败返回 null 或空列表，由调用方回落本地缓存
     */
    List<KnowledgeCard> loadCards();
}
