package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.ArrayList;
import java.util.List;

/**
 * ★ 2026-10-18：`POST /api/sc/app/leases/verify` 请求 —— 目标节点校验调度租约。
 *
 * <p>租约由 SC 签发，绑定 `planId/skillId/nodeId/subject/operation` 与短 TTL；
 * 目标节点校验后仍需**重新执行**本地 PDP 与字段策略，不信任调用方。</p>
 */
public class LeaseVerifyRequest {

    private static final int LEN_64 = 64;
    private static final int LEN_160 = 160;
    private static final int LEN_128 = 128;

    @JSONField(name = "lease")
    private String lease;
    @JSONField(name = "skillId")
    private String skillId;
    @JSONField(name = "nodeId")
    private String nodeId;
    @JSONField(name = "subject")
    private String subject;
    @JSONField(name = "operation")
    private String operation;
    /** ★ 2026-10-18：是否消费租约（默认 true；诊断可传 false）。 */
    @JSONField(name = "consume")
    private Boolean consume;

    public List<String> validate() {
        List<String> errs = new ArrayList<>();
        DtoValidators.required(errs, "lease", lease, LEN_160);
        DtoValidators.optional(errs, "skillId", skillId, LEN_160);
        DtoValidators.optional(errs, "nodeId", nodeId, LEN_128);
        DtoValidators.optional(errs, "subject", subject, LEN_160);
        DtoValidators.optional(errs, "operation", operation, LEN_64);
        return errs;
    }

    public String getLease() {
        return lease;
    }

    public void setLease(String lease) {
        this.lease = lease;
    }

    public String getSkillId() {
        return skillId;
    }

    public void setSkillId(String skillId) {
        this.skillId = skillId;
    }

    public String getNodeId() {
        return nodeId;
    }

    public void setNodeId(String nodeId) {
        this.nodeId = nodeId;
    }

    public String getSubject() {
        return subject;
    }

    public void setSubject(String subject) {
        this.subject = subject;
    }

    public String getOperation() {
        return operation;
    }

    public void setOperation(String operation) {
        this.operation = operation;
    }

    public Boolean getConsume() {
        return consume;
    }

    public void setConsume(Boolean consume) {
        this.consume = consume;
    }
}
