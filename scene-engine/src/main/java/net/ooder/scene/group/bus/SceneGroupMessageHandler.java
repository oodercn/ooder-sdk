package net.ooder.scene.group.bus;

/**
 * SceneGroup 消息处理器。
 */
@FunctionalInterface
public interface SceneGroupMessageHandler {

    void handle(SceneGroupMessage message);
}
