package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.ArrayList;
import java.util.List;

/**
 * ★ 标准北向协议 v1.0 §2.1「nodeClient · {@code PUT /api/sc/node/{id}/heartbeat}」请求 DTO。
 *
 * <p><b>硬规则</b>（契约 §3.2）：心跳是**存活信号**，不是状态断言 —— 服务端只允许
 * {@code REGISTERED/OFFLINE → ONLINE}，**不得把 {@code ACTIVE} 降级**。</p>
 *
 * <p>负载三项（{@code loadCpu/loadMem/loadActive}）缺失即不覆盖历史值（§1.4）。</p>
 */
public class HeartbeatRequest {

    /** §附A：{@code node.status} 值域。 */
    public static final List<String> NODE_STATUSES = List.of("REGISTERED", "ACTIVE", "ONLINE", "OFFLINE");

    private static final int LEN_128 = 128;

    @JSONField(name = "status")
    private String status;
    @JSONField(name = "accountId")
    private String accountId;
    @JSONField(name = "skillCount")
    private Integer skillCount;
    @JSONField(name = "loadCpu")
    private Double loadCpu;
    @JSONField(name = "loadMem")
    private Double loadMem;
    @JSONField(name = "loadActive")
    private Integer loadActive;
    /** ★ 2026-10-18：对外可达基址（可在心跳中补报/变更）。 */
    @JSONField(name = "advertiseUrl")
    private String advertiseUrl;

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getAccountId() {
        return accountId;
    }

    public void setAccountId(String accountId) {
        this.accountId = accountId;
    }

    public Integer getSkillCount() {
        return skillCount;
    }

    public void setSkillCount(Integer skillCount) {
        this.skillCount = skillCount;
    }

    public Double getLoadCpu() {
        return loadCpu;
    }

    public void setLoadCpu(Double loadCpu) {
        this.loadCpu = loadCpu;
    }

    public Double getLoadMem() {
        return loadMem;
    }

    public void setLoadMem(Double loadMem) {
        this.loadMem = loadMem;
    }

    public Integer getLoadActive() {
        return loadActive;
    }

    public void setLoadActive(Integer loadActive) {
        this.loadActive = loadActive;
    }

    public String getAdvertiseUrl() {
        return advertiseUrl;
    }

    public void setAdvertiseUrl(String advertiseUrl) {
        this.advertiseUrl = advertiseUrl;
    }

    /** D5 + D6：状态值域校验（缺省不校验）+ accountId 长度。 */
    public List<String> validate() {
        List<String> errs = new ArrayList<>();
        DtoValidators.oneOf(errs, "status", status, NODE_STATUSES);
        DtoValidators.optional(errs, "accountId", accountId, LEN_128);
        return errs;
    }
}
