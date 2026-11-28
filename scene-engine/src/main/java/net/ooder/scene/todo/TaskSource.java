package net.ooder.scene.todo;

/**
 * Todo来源枚举
 */
public enum TaskSource {
    MANUAL,          // 手动创建
    BPM_WORKFLOW,    // BPM流程节点触发
    TASK,            // Agent任务产生
    SCENE_SYSTEM     // 场景系统自动产生
}
