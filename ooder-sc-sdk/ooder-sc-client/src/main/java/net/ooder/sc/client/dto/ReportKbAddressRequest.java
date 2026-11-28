package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.ArrayList;
import java.util.List;

/**
 * ★ 标准北向协议 v1.0 §2.1「nodeClient · 知识**地址**上报」请求 DTO
 * （{@code POST /api/sc/node/report/kb-address}）。
 *
 * <p>登记的是**地址**（在哪：{@code nodeId/endpoint/indexPath/vfsPath}），不是内容 ——
 * 内容实体在 LuceneServer，取数直达（契约 §9.2）。必填见 §附B：{@code kbId} + {@code nodeId}。</p>
 */
public class ReportKbAddressRequest {

    /** §附A：部署形态值域。 */
    public static final List<String> DEPLOYMENTS = List.of("local", "remote");

    @JSONField(name = "kbId")
    private String kbId;
    @JSONField(name = "nodeId")
    private String nodeId;
    @JSONField(name = "endpoint")
    private String endpoint;
    @JSONField(name = "indexPath")
    private String indexPath;
    @JSONField(name = "vfsPath")
    private String vfsPath;
    @JSONField(name = "deployment")
    private String deployment;
    @JSONField(name = "checksum")
    private String checksum;
    @JSONField(name = "docCount")
    private Integer docCount;
    @JSONField(name = "indexedAt")
    private Long indexedAt;
    @JSONField(name = "embeddingModel")
    private String embeddingModel;
    @JSONField(name = "origin")
    private String origin;

    public String getKbId() {
        return kbId;
    }

    public void setKbId(String kbId) {
        this.kbId = kbId;
    }

    public String getNodeId() {
        return nodeId;
    }

    public void setNodeId(String nodeId) {
        this.nodeId = nodeId;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public String getIndexPath() {
        return indexPath;
    }

    public void setIndexPath(String indexPath) {
        this.indexPath = indexPath;
    }

    public String getVfsPath() {
        return vfsPath;
    }

    public void setVfsPath(String vfsPath) {
        this.vfsPath = vfsPath;
    }

    public String getDeployment() {
        return deployment;
    }

    public void setDeployment(String deployment) {
        this.deployment = deployment;
    }

    public String getChecksum() {
        return checksum;
    }

    public void setChecksum(String checksum) {
        this.checksum = checksum;
    }

    public Integer getDocCount() {
        return docCount;
    }

    public void setDocCount(Integer docCount) {
        this.docCount = docCount;
    }

    public Long getIndexedAt() {
        return indexedAt;
    }

    public void setIndexedAt(Long indexedAt) {
        this.indexedAt = indexedAt;
    }

    public String getEmbeddingModel() {
        return embeddingModel;
    }

    public void setEmbeddingModel(String embeddingModel) {
        this.embeddingModel = embeddingModel;
    }

    public String getOrigin() {
        return origin;
    }

    public void setOrigin(String origin) {
        this.origin = origin;
    }

    /** D5：收全错误（§附B：{@code kbId}/{@code nodeId} 必填）。 */
    public List<String> validate() {
        List<String> errs = new ArrayList<>();
        DtoValidators.required(errs, "kbId", kbId, 160);
        DtoValidators.required(errs, "nodeId", nodeId, 128);
        DtoValidators.optional(errs, "endpoint", endpoint, 255);
        DtoValidators.optional(errs, "indexPath", indexPath, 512);
        DtoValidators.optional(errs, "vfsPath", vfsPath, 512);
        DtoValidators.oneOf(errs, "deployment", deployment, DEPLOYMENTS);
        DtoValidators.optional(errs, "checksum", checksum, 128);
        DtoValidators.optional(errs, "embeddingModel", embeddingModel, 128);
        DtoValidators.optional(errs, "origin", origin, 128);
        return errs;
    }
}
