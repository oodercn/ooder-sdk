package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.List;
import java.util.Map;

/**
 * ★ T6.2（2026-10-10）：**目录层视图响应 DTO**（下行强类型；{@code GET /api/sc/app/catalog}）。
 *
 * <p>字段与 {@code SkillCenterRepository.catalog()} 行一一对应（每个 {@code skillId} 一行 + 提供者集合）。</p>
 *
 * <p>★ 2026-10-18（治理/分级发现）：补 `namespace/description/latestVersion/lifecycle/onlineCount/hasSchema`
 * 与提供者健康/负载/endpoint，供 LLM 瘦投影与控制台治理视图共用。</p>
 */
public class CatalogDTO {

    @JSONField(name = "skillId")
    public String skillId;
    @JSONField(name = "name")
    public String name;
    @JSONField(name = "namespace")
    public String namespace;
    @JSONField(name = "kind")
    public String kind;
    /** 声明者：{@code code} / {@code bpm} / {@code studio} / {@code external}。 */
    @JSONField(name = "declaredBy")
    public List<String> declaredBy;
    @JSONField(name = "description")
    public String description;
    @JSONField(name = "latestVersion")
    public String latestVersion;
    @JSONField(name = "lifecycle")
    public String lifecycle;
    @JSONField(name = "hasSchema")
    public Boolean hasSchema;
    @JSONField(name = "operations")
    public List<String> operations;
    @JSONField(name = "providerCount")
    public Integer providerCount;
    @JSONField(name = "onlineCount")
    public Integer onlineCount;
    @JSONField(name = "updatedAt")
    public Long updatedAt;
    @JSONField(name = "providers")
    public List<ProviderDTO> providers;

    /** 提供者元素：{@code {nodeId, agentId, version, rev, origin, online, endpoint, load*}}。 */
    public static class ProviderDTO {
        @JSONField(name = "nodeId")
        public String nodeId;
        @JSONField(name = "agentId")
        public String agentId;
        @JSONField(name = "version")
        public String version;
        @JSONField(name = "rev")
        public Long rev;
        @JSONField(name = "origin")
        public String origin;
        @JSONField(name = "online")
        public Boolean online;
        @JSONField(name = "endpoint")
        public String endpoint;
        @JSONField(name = "advertiseUrl")
        public String advertiseUrl;
        @JSONField(name = "loadCpu")
        public Double loadCpu;
        @JSONField(name = "loadMem")
        public Double loadMem;
        @JSONField(name = "lastHeartbeat")
        public Long lastHeartbeat;
        @JSONField(name = "schema")
        public Map<String, Object> schema;
    }
}
