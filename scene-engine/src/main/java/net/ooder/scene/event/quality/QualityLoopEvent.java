package net.ooder.scene.event.quality;

import net.ooder.scene.event.SceneEvent;
import net.ooder.scene.event.SceneEventType;

/**
 * 质量验证循环事件 — QualityGroup 执行 loop 回滚时发布。
 *
 * <h3>用途：</h3>
 * <ul>
 *   <li>跨模块桥接：scene-engine 发布 → ooder-pro 的 StudioChatController 监听</li>
 *   <li>SSE 推送：监听器将事件转换为 harness_step / harness_close_loop SSE 事件</li>
 *   <li>前端呈现：NlpChatInlineNetwork.js 已注册 harness_step / harness_close_loop 监听器</li>
 * </ul>
 *
 * <h3>事件类型映射：</h3>
 * <ul>
 *   <li>{@link SceneEventType#QUALITY_LOOP_RETRY} → SSE harness_step (phase=retry)</li>
 *   <li>{@link SceneEventType#QUALITY_LOOP_PASSED} → SSE harness_step (phase=passed) + harness_close_loop</li>
 *   <li>{@link SceneEventType#QUALITY_LOOP_MAX_EXCEEDED} → SSE harness_step (phase=max_exceeded) + harness_close_loop</li>
 *   <li>{@link SceneEventType#QUALITY_LOOP_COMPLETED} → SSE harness_close_loop</li>
 * </ul>
 *
 * <h3>使用示例：</h3>
 * <pre>{@code
 * QualityLoopEvent event = QualityLoopEvent.builder()
 *     .source(this)
 *     .eventType(SceneEventType.QUALITY_LOOP_RETRY)
 *     .sceneGroupId(sceneGroupId)
 *     .loopCount(loopCount)
 *     .reason(reason)
 *     .score(score)
 *     .build();
 * sceneEventPublisher.publish(event);
 * }</pre>
 *
 * @since 2.5.0
 * @see net.ooder.scene.event.SceneEventPublisher
 * <p>★ T36-③(2026-09-29)：原生产者 {@code net.ooder.scene.legacy.group.QualityGroup} 已随旧编排器整包删除
 * （该组无 Bean 生产点、运行期不可达）。本事件类型与 {@code ooder-pro} 侧消费者
 * {@code StudioChatWorkflowController#onQualityLoopEvent} 暂时保留 —— 若要在新引擎（SkillFlow）里恢复
 * "质量环 → harness_step / harness_close_loop" 的前端反馈，需在新引擎侧重新实现生产者；在此之前该事件不会发出。</p>
 */
public class QualityLoopEvent extends SceneEvent {

    /** 场景组ID（用于SSE路由：sceneGroupId → sessionId → emitter） */
    private final String sceneGroupId;
    /** 当前循环次数（从1开始） */
    private final int loopCount;
    /** 最大循环次数 */
    private final int maxLoops;
    /** 循环原因（needLlmFallback / validationFailed / clsValidationFailed） */
    private final String reason;
    /** 详细原因（如 llmFallbackReason） */
    private final String detailReason;
    /** 质量评分（0.0~1.0，可选） */
    private final Double score;
    /** 评分阈值（可选，默认0.75） */
    private final Double scoreThreshold;
    /** 阶段标识：retry / passed / max_exceeded / completed */
    private final String phase;

    private QualityLoopEvent(Builder builder) {
        super(builder.source, builder.eventType);
        this.sceneGroupId = builder.sceneGroupId;
        this.loopCount = builder.loopCount;
        this.maxLoops = builder.maxLoops;
        this.reason = builder.reason;
        this.detailReason = builder.detailReason;
        this.score = builder.score;
        this.scoreThreshold = builder.scoreThreshold;
        this.phase = builder.phase;
    }

    public String getSceneGroupId() {
        return sceneGroupId;
    }

    public int getLoopCount() {
        return loopCount;
    }

    public int getMaxLoops() {
        return maxLoops;
    }

    public String getReason() {
        return reason;
    }

    public String getDetailReason() {
        return detailReason;
    }

    public Double getScore() {
        return score;
    }

    public Double getScoreThreshold() {
        return scoreThreshold;
    }

    public String getPhase() {
        return phase;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {
        private Object source;
        private SceneEventType eventType;
        private String sceneGroupId;
        private int loopCount;
        private int maxLoops;
        private String reason;
        private String detailReason;
        private Double score;
        private Double scoreThreshold;
        private String phase;

        public Builder source(Object source) {
            this.source = source;
            return this;
        }

        public Builder eventType(SceneEventType eventType) {
            this.eventType = eventType;
            return this;
        }

        public Builder sceneGroupId(String sceneGroupId) {
            this.sceneGroupId = sceneGroupId;
            return this;
        }

        public Builder loopCount(int loopCount) {
            this.loopCount = loopCount;
            return this;
        }

        public Builder maxLoops(int maxLoops) {
            this.maxLoops = maxLoops;
            return this;
        }

        public Builder reason(String reason) {
            this.reason = reason;
            return this;
        }

        public Builder detailReason(String detailReason) {
            this.detailReason = detailReason;
            return this;
        }

        public Builder score(Double score) {
            this.score = score;
            return this;
        }

        public Builder scoreThreshold(Double scoreThreshold) {
            this.scoreThreshold = scoreThreshold;
            return this;
        }

        public Builder phase(String phase) {
            this.phase = phase;
            return this;
        }

        public QualityLoopEvent build() {
            return new QualityLoopEvent(this);
        }
    }

    @Override
    public String toString() {
        return "QualityLoopEvent{" +
            "eventType=" + getEventType() +
            ", sceneGroupId='" + sceneGroupId + '\'' +
            ", loopCount=" + loopCount + "/" + maxLoops +
            ", phase='" + phase + '\'' +
            ", reason='" + reason + '\'' +
            ", score=" + score +
            ", traceId='" + getTraceId() + '\'' +
            '}';
    }
}
