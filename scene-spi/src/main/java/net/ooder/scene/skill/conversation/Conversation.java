package net.ooder.scene.skill.conversation;

import java.util.List;
import java.util.Map;

/**
 * 对话
 *
 * @author ooder
 * @since 2.3
 */
public class Conversation {
    
    private String conversationId;
    private String userId;
    private String title;
    private String sceneId;
    private String kbId;
    private List<String> enabledTools;
    private Map<String, Object> settings;
    private long createdAt;
    private long updatedAt;
    private int messageCount;
    private String status;
    // ★ 任务状态：running/completed/failed，用于对话历史展示"任务完成 昨天12:55"
    private String taskStatus;
    // ★ 任务完成时间戳
    private long completedAt;
    // ★ 三模式：designer / build / work，对话列表按模式隔离
    //   ★ T16(2026-09-16)：语义降级为**派生兼容值**（由 entryProfile 反推），不再是权威。
    private String workMode;
    /**
     * ★ T16(2026-09-16) 会话**权威粘性键**：入口 profile（能力域）。
     *
     * <p>取值 = 前端 `RAD/chatnext/profiles/*.js` 的 `id`：
     * `dev-agent` / `bpm-workbench` / `bpmview` / `finance-agent` / `kb-agent` / `chat-agent`。
     * 取代 workMode 的原因：三模式把 6 个入口压成 3 个值，`dev-agent`/`bpm-workbench`/`bpmview`
     * 无法区分（A8 登记的局限）。归一与判定见 {@code net.ooder.studio.chat.entry.EntryProfiles}。</p>
     *
     * <p>持久化：与 workMode 同链（创建请求 → 会话 → VFS 元数据），未写入时为 null
     * → 读侧回退"由 workMode 推导"（灰度期兼容）。</p>
     */
    private String entryProfile;
    /**
     * 设计模式下关联的页面ID（className）
     * @deprecated v2双模式重构：语义从"独占绑定"弱化为"用户主动关联的页面提示"。
     * architect模式不再与单个页面硬绑定，对话可跨页面操作。
     * 保留字段用于向后兼容和用户主动"添加页面到对话"场景。
     */
    @Deprecated
    private String pageId;
    /**
     * BPM场景下关联的流程定义ID
     * @deprecated v2：语义弱化为上下文提示，非硬绑定
     */
    @Deprecated
    private String processDefId;
    /**
     * ★ v2: 设计器多维上下文快照（对话持久化）
     * 包含 currentPage, currentComponent, currentModule, currentRoute,
     * currentDatabase, currentTable, currentEntity, currentField,
     * currentProcess, currentActivity 等维度
     */
    private Map<String, String> designerContext;
    // ★ 流程实例ID — 对话历史从流程实例VFS读取的关联键
    private String processInstId;
    // ★ 最后一轮对话开始时间（用户消息的createdAt），用于对话列表排序
    // 与updatedAt不同：updatedAt在任务完成/失败时也会更新，lastMessageAt只在用户发消息时更新
    private long lastMessageAt;
    // ★ LLM任务摘要（Markdown格式），由RadChatScene在构建完成时生成，用于降级回显
    private String taskSummary;
    
    public static final String STATUS_ACTIVE = "active";
    public static final String STATUS_ARCHIVED = "archived";
    // ★ 任务状态常量
    public static final String TASK_RUNNING = "running";
    public static final String TASK_COMPLETED = "completed";
    public static final String TASK_FAILED = "failed";
    
    public Conversation() {
    }
    
    public String getConversationId() {
        return conversationId;
    }
    
    public void setConversationId(String conversationId) {
        this.conversationId = conversationId;
    }
    
    public String getUserId() {
        return userId;
    }
    
    public void setUserId(String userId) {
        this.userId = userId;
    }
    
    public String getTitle() {
        return title;
    }
    
    public void setTitle(String title) {
        this.title = title;
    }
    
    public String getSceneId() {
        return sceneId;
    }
    
    public void setSceneId(String sceneId) {
        this.sceneId = sceneId;
    }
    
    public String getKbId() {
        return kbId;
    }
    
    public void setKbId(String kbId) {
        this.kbId = kbId;
    }
    
    public List<String> getEnabledTools() {
        return enabledTools;
    }
    
    public void setEnabledTools(List<String> enabledTools) {
        this.enabledTools = enabledTools;
    }
    
    public Map<String, Object> getSettings() {
        return settings;
    }
    
    public void setSettings(Map<String, Object> settings) {
        this.settings = settings;
    }
    
    public long getCreatedAt() {
        return createdAt;
    }
    
    public void setCreatedAt(long createdAt) {
        this.createdAt = createdAt;
    }
    
    public long getUpdatedAt() {
        return updatedAt;
    }
    
    public void setUpdatedAt(long updatedAt) {
        this.updatedAt = updatedAt;
    }
    
    public int getMessageCount() {
        return messageCount;
    }
    
    public void setMessageCount(int messageCount) {
        this.messageCount = messageCount;
    }
    
    public String getStatus() {
        return status;
    }
    
    public void setStatus(String status) {
        this.status = status;
    }
    
    public void incrementMessageCount() {
        this.messageCount++;
        this.updatedAt = System.currentTimeMillis();
    }

    public String getTaskStatus() {
        return taskStatus;
    }

    public void setTaskStatus(String taskStatus) {
        this.taskStatus = taskStatus;
    }

    public long getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(long completedAt) {
        this.completedAt = completedAt;
    }

    /**
     * 标记任务完成
     */
    public void markTaskCompleted() {
        this.taskStatus = TASK_COMPLETED;
        this.completedAt = System.currentTimeMillis();
        this.updatedAt = this.completedAt;
    }

    /**
     * 标记任务失败
     */
    public void markTaskFailed() {
        this.taskStatus = TASK_FAILED;
        this.completedAt = System.currentTimeMillis();
        this.updatedAt = this.completedAt;
    }

    /**
     * 标记任务进行中
     */
    public void markTaskRunning() {
        this.taskStatus = TASK_RUNNING;
        this.updatedAt = System.currentTimeMillis();
    }

    public String getWorkMode() {
        return workMode;
    }

    public void setWorkMode(String workMode) {
        this.workMode = workMode;
    }

    /** ★ T16：入口 profile（权威粘性键）。判定请走 EntryProfiles，勿直接字符串比较。 */
    public String getEntryProfile() {
        return entryProfile;
    }

    public void setEntryProfile(String entryProfile) {
        this.entryProfile = entryProfile;
    }

    public String getPageId() {
        return pageId;
    }

    public void setPageId(String pageId) {
        this.pageId = pageId;
    }

    public String getProcessDefId() {
        return processDefId;
    }

    public void setProcessDefId(String processDefId) {
        this.processDefId = processDefId;
    }

    /**
     * 流程实例ID — 对话历史从流程实例VFS读取的关联键
     */
    public String getProcessInstId() {
        return processInstId;
    }

    public void setProcessInstId(String processInstId) {
        this.processInstId = processInstId;
    }

    public long getLastMessageAt() {
        return lastMessageAt;
    }

    public void setLastMessageAt(long lastMessageAt) {
        this.lastMessageAt = lastMessageAt;
    }

    public String getTaskSummary() {
        return taskSummary;
    }

    public void setTaskSummary(String taskSummary) {
        this.taskSummary = taskSummary;
    }
}
