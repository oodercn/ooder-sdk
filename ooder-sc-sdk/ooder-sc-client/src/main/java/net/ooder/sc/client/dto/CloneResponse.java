package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.List;
import java.util.Map;

/**
 * ★ T6.2（2026-10-10）：**Clone 下行响应 DTO**（{@code GET /api/sc/app/clone}）。
 *
 * <p>顶层字段强类型；{@code node}/{@code agents}/{@code skills} 复用 {@link NodeDTO}/{@link AgentDTO}/
 * {@link SkillDTO}。**复合集合**（{@code scenes}/{@code kb}/{@code routeTargets}/{@code runtimeExcluded}/
 * {@code kbBindings}）暂以 {@code Map}/{@code List<Map>} **原样透出** —— 因其元素形状与对应"实体视图"
 * 不同（如 clone 的 {@code kb} 含 {@code addresses}、{@code scenes} 含 {@code complete/reason}），
 * 逐层 DTO 化留待后续，以免 `ProtocolJson.convert` 丢键。</p>
 */
public class CloneResponse {

    @JSONField(name = "ok")
    public Boolean ok;
    @JSONField(name = "mode")
    public String mode;
    @JSONField(name = "scope")
    public String scope;
    @JSONField(name = "peerType")
    public String peerType;
    @JSONField(name = "nodeId")
    public String nodeId;
    @JSONField(name = "nodeIds")
    public List<String> nodeIds;
    @JSONField(name = "reason")
    public String reason;
    @JSONField(name = "generatedAt")
    public Long generatedAt;
    @JSONField(name = "cursor")
    public Map<String, Object> cursor;
    @JSONField(name = "bootstrap")
    public Map<String, Object> bootstrap;
    @JSONField(name = "config")
    public Map<String, Object> config;
    @JSONField(name = "node")
    public NodeDTO node;
    @JSONField(name = "agents")
    public List<AgentDTO> agents;
    @JSONField(name = "skills")
    public List<SkillDTO> skills;
    /** 复合集合（原样透出，见类注释）。 */
    @JSONField(name = "scenes")
    public List<Map<String, Object>> scenes;
    @JSONField(name = "routeTargets")
    public List<Map<String, Object>> routeTargets;
    @JSONField(name = "runtimeExcluded")
    public List<Map<String, Object>> runtimeExcluded;
    @JSONField(name = "kb")
    public List<Map<String, Object>> kb;
    @JSONField(name = "kbBindings")
    public List<Map<String, Object>> kbBindings;
}
