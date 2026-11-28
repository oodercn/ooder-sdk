package net.ooder.sdk.context;

/**
 * 上下文层级（L0–L4 的粗粒度视图）。
 *
 * <p>D2 契约下沉：自 scene-engine {@code net.ooder.scene.core.context.ContextLevel} 迁入，
 * 内容零改动（仅包名变更）。它是 {@link UnifiedContext#getLevel()} 的返回类型。</p>
 *
 * <p>注意与 {@link ContextLayer} 的区别：{@code ContextLayer} 是**存储/合并语义的六层模型**
 * （L0 IDENTITY … L5 KNOWLEDGE）；{@code ContextLevel} 是**运行时上下文作用域的层级视图**。
 * 二者将在 D3 统一收敛。</p>
 */
public enum ContextLevel {

    GLOBAL(0, "全局上下文"),
    SCENE(1, "场景上下文"),
    SESSION(2, "会话上下文"),
    CONVERSATION(3, "对话上下文"),
    WORKING(4, "工作上下文");

    private final int order;
    private final String description;

    ContextLevel(int order, String description) {
        this.order = order;
        this.description = description;
    }

    public int getOrder() {
        return order;
    }

    public String getDescription() {
        return description;
    }

    public boolean isHigherThan(ContextLevel other) {
        return this.order < other.order;
    }

    public boolean isLowerThan(ContextLevel other) {
        return this.order > other.order;
    }
}
