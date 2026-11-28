package net.ooder.sdk.context;

/**
 * 上下文事件监听器（D2 契约下沉：自 scene-engine
 * {@code net.ooder.scene.core.context.event.ContextEventListener} 迁入，内容零改动，仅包名变更）。
 */
public interface ContextEventListener {

    void onContextEvent(ContextEvent event);

    default int getOrder() {
        return 0;
    }
}
