package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.ArrayList;
import java.util.List;

/**
 * ★ 2026-10-18（SC 多路由调度）：`POST /api/sc/app/dispatch/plan` 请求。
 *
 * <p>SC 只做**决策与调度**：根据技能声明、节点驻留/健康/负载与调用约束，
 * 产出 primary/fallbacks + 短时 lease；实际数据调用由调用方点到点完成。</p>
 */
public class DispatchPlanRequest {

    private static final int LEN_160 = 160;
    private static final int LEN_128 = 128;
    private static final int LEN_64 = 64;

    @JSONField(name = "skillId")
    private String skillId;
    @JSONField(name = "skillVersion")
    private String skillVersion;
    @JSONField(name = "subject")
    private String subject;
    @JSONField(name = "runtimeDomain")
    private String runtimeDomain;
    @JSONField(name = "callerDomain")
    private String callerDomain;
    @JSONField(name = "dataDomain")
    private String dataDomain;
    @JSONField(name = "operation")
    private String operation;
    /** 调用方节点（用于本地优先打分；可空）。 */
    @JSONField(name = "callerNodeId")
    private String callerNodeId;
    @JSONField(name = "idempotencyKey")
    private String idempotencyKey;
    @JSONField(name = "constraints")
    private Constraints constraints;

    public static class Constraints {
        @JSONField(name = "requireOnline")
        private Boolean requireOnline;
        @JSONField(name = "preferLocal")
        private Boolean preferLocal;
        @JSONField(name = "maxLatencyMs")
        private Integer maxLatencyMs;
        @JSONField(name = "maxLoadCpu")
        private Double maxLoadCpu;
        @JSONField(name = "maxCandidates")
        private Integer maxCandidates;

        public Boolean getRequireOnline() {
            return requireOnline;
        }

        public void setRequireOnline(Boolean requireOnline) {
            this.requireOnline = requireOnline;
        }

        public Boolean getPreferLocal() {
            return preferLocal;
        }

        public void setPreferLocal(Boolean preferLocal) {
            this.preferLocal = preferLocal;
        }

        public Integer getMaxLatencyMs() {
            return maxLatencyMs;
        }

        public void setMaxLatencyMs(Integer maxLatencyMs) {
            this.maxLatencyMs = maxLatencyMs;
        }

        public Double getMaxLoadCpu() {
            return maxLoadCpu;
        }

        public void setMaxLoadCpu(Double maxLoadCpu) {
            this.maxLoadCpu = maxLoadCpu;
        }

        public Integer getMaxCandidates() {
            return maxCandidates;
        }

        public void setMaxCandidates(Integer maxCandidates) {
            this.maxCandidates = maxCandidates;
        }
    }

    /** D5：收全校验错误（不 fail-fast）。 */
    public List<String> validate() {
        List<String> errs = new ArrayList<>();
        DtoValidators.required(errs, "skillId", skillId, LEN_160);
        DtoValidators.required(errs, "subject", subject, LEN_160);
        DtoValidators.optional(errs, "skillVersion", skillVersion, LEN_64);
        DtoValidators.optional(errs, "runtimeDomain", runtimeDomain, LEN_64);
        DtoValidators.optional(errs, "callerDomain", callerDomain, LEN_64);
        DtoValidators.optional(errs, "dataDomain", dataDomain, LEN_64);
        DtoValidators.optional(errs, "operation", operation, LEN_64);
        DtoValidators.optional(errs, "callerNodeId", callerNodeId, LEN_128);
        DtoValidators.optional(errs, "idempotencyKey", idempotencyKey, LEN_160);
        if (constraints != null && constraints.getMaxCandidates() != null
                && (constraints.getMaxCandidates() < 1 || constraints.getMaxCandidates() > 5)) {
            errs.add("constraints.maxCandidates 取值范围 1..5");
        }
        return errs;
    }

    public String getSkillId() {
        return skillId;
    }

    public void setSkillId(String skillId) {
        this.skillId = skillId;
    }

    public String getSkillVersion() {
        return skillVersion;
    }

    public void setSkillVersion(String skillVersion) {
        this.skillVersion = skillVersion;
    }

    public String getSubject() {
        return subject;
    }

    public void setSubject(String subject) {
        this.subject = subject;
    }

    public String getRuntimeDomain() {
        return runtimeDomain;
    }

    public void setRuntimeDomain(String runtimeDomain) {
        this.runtimeDomain = runtimeDomain;
    }

    public String getCallerDomain() {
        return callerDomain;
    }

    public void setCallerDomain(String callerDomain) {
        this.callerDomain = callerDomain;
    }

    public String getDataDomain() {
        return dataDomain;
    }

    public void setDataDomain(String dataDomain) {
        this.dataDomain = dataDomain;
    }

    public String getOperation() {
        return operation;
    }

    public void setOperation(String operation) {
        this.operation = operation;
    }

    public String getCallerNodeId() {
        return callerNodeId;
    }

    public void setCallerNodeId(String callerNodeId) {
        this.callerNodeId = callerNodeId;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public Constraints getConstraints() {
        return constraints;
    }

    public void setConstraints(Constraints constraints) {
        this.constraints = constraints;
    }
}
