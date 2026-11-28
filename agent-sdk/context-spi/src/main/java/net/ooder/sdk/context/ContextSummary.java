package net.ooder.sdk.context;

import java.util.ArrayList;
import java.util.List;

/**
 * 上下文摘要（D2 契约下沉：自 scene-engine {@code net.ooder.scene.core.context.ContextSummary}
 * 迁入，内容零改动，仅包名变更）。
 */
public class ContextSummary {

    private String summaryId;
    private String contextId;
    private String content;
    private List<String> keyPoints = new ArrayList<>();
    private int originalTokenCount;
    private int summaryTokenCount;
    private double compressionRatio;
    private String compressionLevel;
    private long createdAt;
    private long originalMessageCount;

    public ContextSummary() {
        this.createdAt = System.currentTimeMillis();
    }

    public static ContextSummary empty() {
        return new ContextSummary();
    }

    public boolean isEmpty() {
        return content == null || content.isEmpty();
    }

    public double getCompressionRatio() {
        if (compressionRatio == 0 && originalTokenCount > 0 && summaryTokenCount > 0) {
            return 1.0 - (double) summaryTokenCount / originalTokenCount;
        }
        return compressionRatio;
    }

    public String getSummaryId() { return summaryId; }
    public void setSummaryId(String summaryId) { this.summaryId = summaryId; }
    public String getContextId() { return contextId; }
    public void setContextId(String contextId) { this.contextId = contextId; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public List<String> getKeyPoints() { return keyPoints; }
    public void setKeyPoints(List<String> keyPoints) { this.keyPoints = keyPoints != null ? keyPoints : new ArrayList<>(); }
    public int getOriginalTokenCount() { return originalTokenCount; }
    public void setOriginalTokenCount(int originalTokenCount) { this.originalTokenCount = originalTokenCount; }
    public int getSummaryTokenCount() { return summaryTokenCount; }
    public void setSummaryTokenCount(int summaryTokenCount) { this.summaryTokenCount = summaryTokenCount; }
    public void setCompressionRatio(double compressionRatio) { this.compressionRatio = compressionRatio; }
    public String getCompressionLevel() { return compressionLevel; }
    public void setCompressionLevel(String compressionLevel) { this.compressionLevel = compressionLevel; }
    public long getCreatedAt() { return createdAt; }
    public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }
    public long getOriginalMessageCount() { return originalMessageCount; }
    public void setOriginalMessageCount(long originalMessageCount) { this.originalMessageCount = originalMessageCount; }
}
