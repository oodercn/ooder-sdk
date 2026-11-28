package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.List;
import java.util.Map;

/**
 * ★ T6.2（2026-10-10）：**技能查询响应 DTO**（下行强类型；替代 Map 裸传）。
 *
 * <p>字段与 {@code SkillCenterRepository.skillView} 一一对应（D2 钉名）；响应侧省略 null（§1.4）。
 * 用于 {@code GET /api/sc/app/skills} 与 {@code /skills/changes} 的 {@code skills[]/changes[]} 元素。</p>
 *
 * <p>（响应 DTO 采用**公共字段**形态：fastjson2 字段级读写，避免冗长样板；请求 DTO 仍用私有字段+getter/setter。）</p>
 */
public class SkillDTO {

    @JSONField(name = "skillId")
    public String skillId;
    /**
     * 旧版“提供者位”（= 上报节点名）；新上行默认写技能自身版本。
     * 发现面已按 skillId 去重，多提供者请读 {@link #providers} / {@link #providerCount}。
     */
    @JSONField(name = "version")
    public String version;
    /** ★ 2026-10-19：同一 skillId 的提供者数量（去重后目录口径）。 */
    @JSONField(name = "providerCount")
    public Integer providerCount;
    /** ★ 2026-10-19：提供者明细（nodeId/agentId/version/skillVersion/updatedAt）。 */
    @JSONField(name = "providers")
    public List<Map<String, Object>> providers;
    @JSONField(name = "name")
    public String name;
    @JSONField(name = "kind")
    public String kind;
    /** 提供者 agent。协议 §2.1.4 字段名为 {@code ownerAgentId}；兼容旧名 {@code agentId}（D2 钉名）。
     * <p>Java 字段名保留 {@code agentId} 以避免破坏既有引用。</p> */
    @JSONField(name = "ownerAgentId", alternateNames = {"agentId"})
    public String agentId;
    @JSONField(name = "nodeId")
    public String nodeId;
    @JSONField(name = "schema")
    public Map<String, Object> schema;
    @JSONField(name = "updatedAt")
    public Long updatedAt;
    /** 技能自身版本（与 version=提供者位 分离）。 */
    @JSONField(name = "skillVersion")
    public String skillVersion;
    @JSONField(name = "description")
    public String description;
    @JSONField(name = "sceneId")
    public String sceneId;
    @JSONField(name = "groupId")
    public String groupId;
    @JSONField(name = "timeout")
    public Integer timeout;
    @JSONField(name = "asyncSupported")
    public Boolean asyncSupported;
    @JSONField(name = "operations")
    public List<String> operations;
    /** 技能自身能力集（协议 §2.1.4 {@code capabilities}(O)）。
     * <p>★ 修复（2026-10-10）：此前响应 DTO 缺失该字段 —— 为本次校验发现的唯一实质字段缺失。</p> */
    @JSONField(name = "capabilities")
    public Map<String, Object> capabilities;
    @JSONField(name = "config")
    public Map<String, Object> config;
    @JSONField(name = "rev")
    public Long rev;
    @JSONField(name = "deleted")
    public Boolean deleted;
    @JSONField(name = "origin")
    public String origin;
}
