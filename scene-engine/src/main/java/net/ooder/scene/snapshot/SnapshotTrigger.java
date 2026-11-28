package net.ooder.scene.snapshot;

public enum SnapshotTrigger {
    MANUAL,
    SCHEDULED,
    BEFORE_UPDATE,
    BEFORE_DELETE,
    CAPABILITY_CHANGE,
    BEFORE_BUILD,
    /** 页面切换时自动快照（同一 SceneGroup 内切换 PageContext） */
    PAGE_SWITCH,
    /** 场景切换时自动快照（跨 SceneGroup 切换，如 RAD→BPM） */
    SCENE_SWITCH,
    /** NLP 对话轮次开始前快照 */
    NLP_TURN_BEFORE,
    /** NLP 对话轮次完成后快照 */
    NLP_TURN_AFTER
}
