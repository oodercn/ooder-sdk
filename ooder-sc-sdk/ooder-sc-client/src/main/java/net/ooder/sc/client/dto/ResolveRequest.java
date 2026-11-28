package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.ArrayList;
import java.util.List;

/**
 * ★ O-5（2026-10-10）：**寻址解析请求 DTO** —— {@code POST /api/sc/app/resolve}
 * （原 Map 入参，T6.1/A7 残余）。
 *
 * <p>契约 §2.2 / 权威方案 §6.1：{@code {agentId?, nodeId?, skills?[], role?}}。
 * <b>至少提供其一</b>（全缺无从寻址）—— agentId/nodeId 定向、skills/role 组播（返回在线候选集）。</p>
 */
public class ResolveRequest {

    @JSONField(name = "agentId")
    private String agentId;
    @JSONField(name = "nodeId")
    private String nodeId;
    @JSONField(name = "skills")
    private List<String> skills;
    @JSONField(name = "role")
    private String role;

    public String getAgentId() {
        return agentId;
    }

    public void setAgentId(String agentId) {
        this.agentId = agentId;
    }

    public String getNodeId() {
        return nodeId;
    }

    public void setNodeId(String nodeId) {
        this.nodeId = nodeId;
    }

    public List<String> getSkills() {
        return skills;
    }

    public void setSkills(List<String> skills) {
        this.skills = skills;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    /** D5 + D8：长度校验 + §附B「至少一」。 */
    public List<String> validate() {
        List<String> errs = new ArrayList<>();
        DtoValidators.optional(errs, "agentId", agentId, 160);
        DtoValidators.optional(errs, "nodeId", nodeId, 128);
        DtoValidators.optional(errs, "role", role, 64);
        if (skills != null) {
            for (int i = 0; i < skills.size(); i++) {
                DtoValidators.optional(errs, "skills[" + i + "]", skills.get(i), 160);
            }
        }
        if (DtoValidators.blank(agentId) && DtoValidators.blank(nodeId)
                && DtoValidators.blank(role) && (skills == null || skills.isEmpty())) {
            errs.add("resolve 需至少提供 agentId | nodeId | skills | role 之一");
        }
        return errs;
    }
}
