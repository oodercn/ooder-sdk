package net.ooder.domain.spi.ledger;

import java.util.List;

/**
 * ★ 2026-10-30（finance 内核解耦 P1）：**流程附件归一账本端口（SPI）**。
 *
 * <h3>为什么需要它</h3>
 * <p>{@code 业务域实现} 的业务流水上传/转换、业务付款等场景原先直接依赖内核类
 * {@code net.ooder.studio.chat.attachment.ledger.FlowAttachmentLedger}（A 基线）。
 * 本端口把"以流程实例为归属维度登记/查询/移除附件"的能力收窄成零依赖契约，
 * 使业务包脱离内核独立装配。</p>
 *
 * <h3>口径</h3>
 * <ul>
 *   <li><b>可缺失</b>：未装配内核时取不到实现，调用方判空降级；</li>
 *   <li><b>非致命</b>：实现方吞掉异常；查询类失败返回空集合/{@code null}；</li>
 *   <li><b>归属可解析</b>：{@link #resolveProcessInstId(String, String)} 显式 pid 优先，
 *       否则按会话反查（实现方内部走注册表 → 引擎）；</li>
 *   <li>{@link Item} 为纯 POJO（public 字段），与原内核条目一一对应，实现方负责映射。</li>
 * </ul>
 *
 * <p>实现方：内核侧 {@code net.ooder.studio.chat.attachment.ledger.FlowAttachmentLedgerPortAdapter}
 * （委托原 {@code FlowAttachmentLedger}）。</p>
 *
 * @author OODER Team
 * @since 2026-10-30（finance 内核解耦 P1）
 */
public interface FlowAttachmentLedgerPort {

    /** 来源渠道：流程横幅端点上传。 */
    String SOURCE_GATE_BANNER = "GATE_BANNER";

    /** 来源渠道：对话框附件条上传。 */
    String SOURCE_CHAT_BAR = "CHAT_BAR";

    /** 账本条目（元数据；不含文件内容）。 */
    class Item {
        public String fileName;
        /** 小写、含点，如 ".xls" */
        public String ext;
        public String contentHash;
        public long size;
        /** 通用附件 VFS 路径（attachments/&lt;convId&gt;/…）；横幅渠道可能为空 */
        public String vfsPath;
        /** 解析文本 VFS 路径 */
        public String parsedTextVfsPath;
        /** 本地文件路径（横幅渠道的解析源文件） */
        public String localPath;
        /** GATE_BANNER | CHAT_BAR */
        public String source;
        public String conversationId;
        public long at;
        /** 上传者 userId；匿名上传为 null */
        public String uploaderId;
        /** user | agent | anonymous */
        public String uploaderType;
    }

    /** 归属解析：显式 pid 优先，其次按会话反查；均不可得返回 {@code null}。 */
    String resolveProcessInstId(String conversationId, String explicitPid);

    /** 登记一条附件（按 contentHash 幂等；pid 为空则尝试经会话反查）。 */
    boolean register(String processInstId, String conversationId, Item item);

    /** 读账本全部条目（最近登记在前）；无账本返回空列表。 */
    List<Item> list(String processInstId);

    /** 按"可接受扩展名"找一条符合条件且可复用的附件（最近的优先）；无命中返回 {@code null}。 */
    Item findMatch(String processInstId, String acceptTypes);

    /** 便捷重载：先按会话反查 pid 再匹配。 */
    Item findMatchForConversation(String conversationId, String explicitPid, String acceptTypes);

    /** 列出本流程账本中符合该槽位扩展名的**全部**条目（最近的在前）。 */
    List<Item> listForConversation(String conversationId, String explicitPid, String acceptTypes);

    /**
     * 从本流程账本移除条目并尽力删除落盘文件。
     *
     * @return 实际移除条数；{@code -1} 表示归属不可解析（未动账本）
     */
    int unregister(String conversationId, String explicitPid, String contentHash, String fileName);
}
