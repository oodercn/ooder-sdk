package net.ooder.scene.flow.definition;

/**
 * GuardConfig 重导出 — 向后兼容。
 *
 * <p>GuardConfig 已下沉到 ooder-common-client 的
 * {@link net.ooder.bpm.metadata.definition.GuardConfig}，
 * 此处保留包路径以兼容存量代码的 import。</p>
 */
public class GuardConfig extends net.ooder.bpm.metadata.definition.GuardConfig {

    public GuardConfig() {
        super();
    }

    /**
     * 从Map构建 — 委托到父类
     */
    public static GuardConfig fromMap(java.util.Map<String, Object> map) {
        net.ooder.bpm.metadata.definition.GuardConfig base =
            net.ooder.bpm.metadata.definition.GuardConfig.fromMap(map);
        GuardConfig config = new GuardConfig();
        config.setProcessLevel(base.getProcessLevel());
        config.setActivityLevel(base.getActivityLevel());
        return config;
    }
}
