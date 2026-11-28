package net.ooder.scene.flow.display;

import net.ooder.bpm.enums.ActivityStatus;

/**
 * ★ 步骤状态枚举 — 通用步骤展现状态,与业务无关。
 *
 * <p>对齐前端 NlpChatInlineFlow.js 中 crudMetaMap/dbfirstMetaMap 的 status 字段值。
 * 个性化监听器通过此枚举设置事件展现状态,前端按 status 渲染步骤图标和样式。</p>
 *
 * <p>委托给 {@link ActivityStatus} 统一枚举，保留此类仅用于向后兼容。</p>
 *
 * <h3>状态语义:</h3>
 * <ul>
 *   <li>{@link #RUNNING} — 进行中(动画图标,如旋转spinner)</li>
 *   <li>{@link #DONE} — 已完成(勾选图标,绿色)</li>
 *   <li>{@link #PAUSED} — 等待用户(用户图标,黄色,面板保持展开)</li>
 *   <li>{@link #ERROR} — 失败(错误图标,红色)</li>
 *   <li>{@link #PENDING} — 待执行(灰色,未开始)</li>
 * </ul>
 *
 * @author Flow Display Abstraction v2
 * @since 2026-07-18
 */
public enum StepStatus {

    /** 进行中(动画图标,如旋转spinner) */
    RUNNING("running"),

    /** 已完成(勾选图标,绿色) */
    DONE("done"),

    /** 等待用户(用户图标,黄色,面板保持展开) */
    PAUSED("paused"),

    /** 失败(错误图标,红色) */
    ERROR("error"),

    /** 待执行(灰色,未开始) */
    PENDING("pending");

    private final String code;

    StepStatus(String code) {
        this.code = code;
    }

    public String getCode() {
        return code;
    }

    /**
     * 按code查询枚举
     *
     * @param code 状态代码(如 "running")
     * @return 对应枚举值,未匹配返回 {@link #RUNNING}
     */
    public static StepStatus fromCode(String code) {
        if (code == null || code.isEmpty()) {
            return RUNNING;
        }
        for (StepStatus s : values()) {
            if (s.code.equals(code)) {
                return s;
            }
        }
        return RUNNING;
    }

    /**
     * 是否为终态(不再变化)
     */
    public boolean isTerminal() {
        return this == DONE || this == ERROR;
    }

    /**
     * 是否需要保持面板展开(不自动折叠)
     */
    public boolean keepPanelExpanded() {
        return this == PAUSED || this == RUNNING;
    }

    /**
     * 转换为统一活动状态枚举
     */
    public ActivityStatus toActivityStatus() {
        switch (this) {
            case RUNNING: return ActivityStatus.RUNNING;
            case DONE: return ActivityStatus.COMPLETED;
            case PAUSED: return ActivityStatus.PAUSED;
            case ERROR: return ActivityStatus.FAILED;
            case PENDING: return ActivityStatus.PENDING;
            default: return ActivityStatus.PENDING;
        }
    }
}