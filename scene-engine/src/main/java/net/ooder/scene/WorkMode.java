package net.ooder.scene;

/**
 * 工作模式枚举 — 三模式架构的编译期类型安全常量。
 *
 * <p>三模式定义（v3重构：双模式→三模式）：</p>
 * <ul>
 *   <li>{@link #ARCHITECT} — 设计师模式：数据库建模+实体设计+组件设计+流程设计+代码生成全链路，
 *       合并原 designer + build，工具覆盖 raddesigner/erwindesigner/entitydesigner/bpmdesigner，
 *       产物为 .cls + .java</li>
 *   <li>{@link #BUSINESS} — 业务模式：流程表单+知识库+任务协作，NLP全驱动，
 *       面向非IT业务人员，无菜单UI，完全对话驱动</li>
 *   <li>{@link #CHAT} — 对话模式：仅挂接知识库工具和文件读写，
 *       实现常见资料查询及方案撰写工作，面向轻量级对话场景，
 *       不涉及代码生成/流程编排/组件设计，作为降级默认值</li>
 * </ul>
 *
 * <p>兼容映射（旧值自动转换）：</p>
 * <ul>
 *   <li>"designer" → ARCHITECT</li>
 *   <li>"build" → ARCHITECT</li>
 *   <li>"work" → BUSINESS</li>
 * </ul>
 *
 * <p>使用方式：</p>
 * <pre>
 *   // 从字符串转换（自动兼容旧值）
 *   WorkMode mode = WorkMode.from(workModeStr);
 *
 *   // 直接比较（推荐）
 *   if (mode == WorkMode.ARCHITECT) { ... }
 * </pre>
 */
public enum WorkMode {

    /**
     * 设计师模式：数据库建模+实体设计+组件设计+流程设计+代码生成全链路。
     * 合并原 designer + build，涵盖所有 *designer 工具。
     * 产物：.cls + .java + 流程定义。
     */
    ARCHITECT("architect"),

    /**
     * 业务模式：流程表单+知识库+任务协作，NLP全驱动。
     * 面向非IT业务人员，无菜单UI，完全对话驱动。
     */
    BUSINESS("business"),

    /**
     * 对话模式：仅挂接知识库工具和文件读写。
     * 实现常见资料查询及方案撰写工作，面向轻量级对话场景。
     * 不涉及代码生成/流程编排/组件设计。
     * 作为降级默认值：当其他模式判断条件不满足时，fallback 到 CHAT。
     */
    CHAT("chat");

    private final String code;

    WorkMode(String code) {
        this.code = code;
    }

    /**
     * 返回 workMode 字符串值（与 {@code ChatRequest.getWorkMode()} 等接口契约一致）。
     */
    public String code() {
        return code;
    }

    /**
     * 从字符串解析为枚举值（容错：null/未知值返回 null，不抛异常）。
     * <p>兼容映射：旧值 "designer"/"build" 自动映射到 ARCHITECT，"work" 映射到 BUSINESS。</p>
     */
    public static WorkMode from(String workMode) {
        if (workMode == null) return null;
        // ★ 兼容映射：旧值 designer/build → ARCHITECT, work → BUSINESS
        switch (workMode.toLowerCase()) {
            case "designer":
            case "build":
                return ARCHITECT;
            case "work":
                return BUSINESS;
            default:
                // 新值直接匹配
                for (WorkMode m : values()) {
                    if (m.code.equalsIgnoreCase(workMode)) return m;
                }
                return null;
        }
    }

    /**
     * 判断字符串是否匹配指定模式（null 安全，含兼容映射）。
     */
    public static boolean is(String workMode, WorkMode target) {
        if (target == null || workMode == null) return false;
        WorkMode resolved = from(workMode);
        return resolved == target;
    }

    /**
     * ★ 工作模式字符串归一化：旧值映射到新值字符串 code。
     * <p>兼容映射：null/空白 → "chat"(降级默认), designer/build → "architect", work → "business", 其他 → 原值小写。</p>
     * <p>替代原 FlowDefId.normalizeWorkMode()，由 WorkMode 维护单一真相源。</p>
     * <p>v3变更：null 默认值从 "architect" 改为 "chat"，CHAT 作为降级默认值。</p>
     * <p>★ T36-④(2026-09-29)：<b>空白串（""/"  "）与 null 同等对待</b>。此前 "" 会原样透传，而下游
     * {@code FlowDefId.resolvePipelineId} 只认 {@code null} 走 chat 兜底 ⇒ "空串请求 + null 兜底"两者不一致，
     * 又是一处静默错配（同一类"面板/请求写法与引擎判据不是一套语义"）。语义上"空白 = 未指定"，
     * 故统一归一到降级默认值。</p>
     *
     * @param workMode 原始 workMode 字符串（可能为旧值或新值，可能为 null/空白）
     * @return 归一化后的 workMode code 字符串
     */
    public static String normalize(String workMode) {
        if (workMode == null || workMode.trim().isEmpty()) {
            return CHAT.code();  // v3: 降级默认值从 ARCHITECT 改为 CHAT；空白视同未指定
        }
        WorkMode m = from(workMode.trim());
        return m != null ? m.code() : workMode.trim().toLowerCase();
    }
}
