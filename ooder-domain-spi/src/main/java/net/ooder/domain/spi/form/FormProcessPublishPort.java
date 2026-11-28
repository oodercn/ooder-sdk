package net.ooder.domain.spi.form;

import java.util.Map;

/**
 * ★ 2026-11-17（P1 发布链路服务端化）：**流程字段权限 / 表单发布写端口**。
 *
 * <p>为什么需要它：此前绑定页发布要由前端依次调用
 * {@code /api/studio/form/field-perm} 与 {@code /api/studio/form/publish} 两次 POST，
 * 任一步失败都会留下「设计态已保存、运行态只改了一半」的状态。
 * 现在由 C 层在同一个请求里完成「保存绑定 → 校验 → 写流程 → 登记台账」，
 * C 层不依赖 A 层实现，故以端口倒置（SPI）接入。</p>
 *
 * <p>契约口径（JDK-only）：权限值 {@code rw / r / hidden}；矩阵键为节点
 * {@code activityId} 或 {@code activityDefId}；能力缺席时调用方降级为「只保存不发布」。</p>
 */
public interface FormProcessPublishPort {

    String API_VERSION = "ooder.form-publish/v1";

    /** 写端口是否可用（VFS / 设计器服务已装配）。 */
    boolean available();

    /**
     * 写入活动字段权限（并可选把表单绑定到流程节点）。
     *
     * @param processDefId 流程定义 ID
     * @param matrix       节点 → (字段 → rw|r|hidden)
     * @param project      工程标识（与 formRef 一起写入节点 config）
     * @param formRef      表单页面 className；{@code null} 表示只写权限不绑定表单
     * @return {@code {success, written, path, activities, error?, refreshWarning?}}
     */
    Map<String, Object> publishFieldPerm(String processDefId,
                                         Map<String, Map<String, String>> matrix,
                                         String project,
                                         String formRef);

    /**
     * 登记表单发布台账（可选步骤，失败不应回滚字段权限）。
     *
     * @return {@code {success, bound, ledger, error?}}
     */
    default Map<String, Object> publishForm(String project, String formRef, String processDefId) {
        return publishForm(project, formRef, processDefId, null);
    }

    /**
     * ★ 2026-11-17（三端归一 P1）：**显式点名绑定节点**。
     *
     * <p>VFS 定义里人工节点通常是 {@code type=TASK + humanMode}，只看 activityCategory 会漏绑；
     * 调用方（绑定页/统一管线）把已选节点传下来，实现按名单绑定，不再依赖类型推断。</p>
     *
     * @param activityIds 要绑定的活动 ID（{@code activityDefId}/{@code activityId} 均可）；空/null ⇒ 实现自选（通常只绑人工节点）
     */
    Map<String, Object> publishForm(String project, String formRef, String processDefId,
                                    java.util.List<String> activityIds);

    /**
     * ★ 2026-11-21（C-1 发布写序归一）：**一次性完成「台账/绑定 → 字段权限」**。
     *
     * <p><b>为什么必须收口到这里</b>：原先由 {@code FormDefinitionPipeline} 手工按顺序调
     * {@code publishForm} 再 {@code publishFieldPerm}；而直接调用 A 层发布门面时只做台账/绑定，
     * 不写 {@code config.fieldPerm} —— 同一张表单因调用路径不同会得到不同的
     * {@code definition.json}。把顺序固化在本接口的默认实现里：任何调用方只调一次，
     * 且顺序唯一 —— 先发布/绑定，再写字段权限
     * （引擎回写定义时不会覆盖最后写入的 fieldPerm）。</p>
     *
     * @param matrix 节点 → (字段 → rw|r|hidden)；null/空 ⇒ 只发布、不写权限
     * @return {@code {success, form, fieldPerm?}}
     */
    default Map<String, Object> publishForm(String project, String formRef, String processDefId,
                                            java.util.List<String> activityIds,
                                            Map<String, Map<String, String>> matrix) {
        return publishForm(project, formRef, processDefId, activityIds, matrix, formRef);
    }

    /**
     * ★ 2026-11-21（C-1 发布写序归一，绑定开关版）：与上一个方法同序，
     * 但可单独控制「写字段权限时是否把表单绑定进节点」——{@code permFormRef=null} 表示只写权限。
     *
     * @param permFormRef 写权限时用于绑定节点的 formRef；null ⇒ 只写权限不绑定
     */
    default Map<String, Object> publishForm(String project, String formRef, String processDefId,
                                            java.util.List<String> activityIds,
                                            Map<String, Map<String, String>> matrix,
                                            String permFormRef) {
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        Map<String, Object> form = publishForm(project, formRef, processDefId, activityIds);
        out.put("form", form);
        boolean formOk = Boolean.TRUE.equals(form.get("success"));
        boolean wantPerm = formOk && matrix != null && !matrix.isEmpty()
                && processDefId != null && !processDefId.trim().isEmpty();
        boolean permOk = true;
        if (wantPerm) {
            Map<String, Object> perm = publishFieldPerm(processDefId, matrix, project, permFormRef);
            out.put("fieldPerm", perm);
            permOk = Boolean.TRUE.equals(perm.get("success"));
        }
        out.put("success", formOk && permOk);
        return out;
    }
}
