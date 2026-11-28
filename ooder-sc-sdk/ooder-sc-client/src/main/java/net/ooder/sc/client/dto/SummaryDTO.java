package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

/**
 * ★ T6.2（2026-10-10）：**摘要查询响应 DTO**（下行强类型）。
 *
 * <p>字段与 {@code SkillCenterRepository.listSummary} 行一一对应；用于
 * {@code GET /api/sc/app/summary}（{@code kind ∈ CONTEXT|TASK}）。{@code payload} 为自由对象（原样透出）。</p>
 */
public class SummaryDTO {

    @JSONField(name = "nodeId")
    public String nodeId;
    @JSONField(name = "kind")
    public String kind;
    @JSONField(name = "payload")
    public Object payload;
    @JSONField(name = "rev")
    public Long rev;
    @JSONField(name = "updatedAt")
    public Long updatedAt;
}
