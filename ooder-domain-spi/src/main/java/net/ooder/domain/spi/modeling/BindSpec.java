package net.ooder.domain.spi.modeling;

import java.util.ArrayList;
import java.util.List;

/**
 * ★ 2026-11-16（formAgent × DSM 重构 M6）：**流程绑定规格**。
 *
 * <p>表单 × 流程的唯一绑定契约：<b>哪个表单</b>（{@link #formRef}）绑到 <b>哪个流程</b>
 * （{@link #processDefId}），以及每个活动上的<b>字段权限矩阵</b>。</p>
 *
 * <p>落盘口径：{@code data/form/binding/<project>/<formCode>.json}；
 * 生效口径：写入流程定义 {@code process-def/<id>/definition.json} 的
 * {@code activities[].config.{projectId,formRef,fieldPerm}}（由 A 层完成 VFS 写入）。</p>
 */
public class BindSpec {

    private String project;
    /** 表单编码（绑定文件主键，如 {@code LEAVE_APPLY_FORM}）。 */
    private String formCode;
    /** 平台表单引用（{@code view.Leave}），流程活动只认这个。 */
    private String formRef;
    private String processDefId;
    private String processName;
    private List<BindNode> nodes = new ArrayList<>();
    private long updatedAt;
    /**
     * ★ P0-C4：发布状态（设计态 → 运行态双写的一致性标记）。
     * SAVED=仅落 binding.json；PUBLISHED=已写入流程定义 fieldPerm；FAILED=写运行态失败。
     */
    private String publishStatus;
    private long publishedAt;
    private String publishError;
    /** ★ P2-C10：乐观锁版本号（每次保存 +1；保存时校验，冲突返回 conflict）。 */
    private long revision;

    public String getProject() {
        return project;
    }

    public void setProject(String project) {
        this.project = project;
    }

    public String getFormCode() {
        return formCode;
    }

    public void setFormCode(String formCode) {
        this.formCode = formCode;
    }

    public String getFormRef() {
        return formRef;
    }

    public void setFormRef(String formRef) {
        this.formRef = formRef;
    }

    public String getProcessDefId() {
        return processDefId;
    }

    public void setProcessDefId(String processDefId) {
        this.processDefId = processDefId;
    }

    public String getProcessName() {
        return processName;
    }

    public void setProcessName(String processName) {
        this.processName = processName;
    }

    public List<BindNode> getNodes() {
        return nodes;
    }

    public void setNodes(List<BindNode> nodes) {
        this.nodes = nodes == null ? new ArrayList<>() : nodes;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(long updatedAt) {
        this.updatedAt = updatedAt;
    }

    public String getPublishStatus() {
        return publishStatus;
    }

    public void setPublishStatus(String publishStatus) {
        this.publishStatus = publishStatus;
    }

    public long getPublishedAt() {
        return publishedAt;
    }

    public void setPublishedAt(long publishedAt) {
        this.publishedAt = publishedAt;
    }

    public String getPublishError() {
        return publishError;
    }

    public void setPublishError(String publishError) {
        this.publishError = publishError;
    }

    public long getRevision() {
        return revision;
    }

    public void setRevision(long revision) {
        this.revision = revision;
    }
}
