package net.ooder.scene.skill.conversation;

import java.util.List;
import java.util.Map;

/**
 * 对话创建请求
 *
 * @author ooder
 * @since 2.3
 */
public class ConversationCreateRequest {

    private String title;
    private String kbId;
    private List<String> enabledTools;
    private Map<String, Object> settings;
    private String systemPrompt;
    // ★ 三模式：designer / build / work（★ T16 起降级为派生兼容值）
    private String workMode;
    // ★ T16(2026-09-16)：入口 profile（权威粘性键，取值见 EntryProfiles）
    private String entryProfile;
    // ★ 设计模式绑定的页面ID
    private String pageId;
    // ★ BPM场景绑定的流程定义ID
    private String processDefId;
    
    public ConversationCreateRequest() {
    }
    
    public String getTitle() {
        return title;
    }
    
    public void setTitle(String title) {
        this.title = title;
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
    
    public String getSystemPrompt() {
        return systemPrompt;
    }
    
    public void setSystemPrompt(String systemPrompt) {
        this.systemPrompt = systemPrompt;
    }

    public String getWorkMode() {
        return workMode;
    }

    public void setWorkMode(String workMode) {
        this.workMode = workMode;
    }

    /** ★ T16：入口 profile（权威粘性键） */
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
}
