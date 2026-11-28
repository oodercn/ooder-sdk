package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.ArrayList;
import java.util.List;

/**
 * ★ O-5（2026-10-10）：**行级技能 upsert 请求 DTO** —— {@code POST /api/sc/node/skills/apply}
 * （原 Map 入参，T6.1/A7 残余）。
 *
 * <p>两种形态，与旧 {@code Map} 契约**逐字兼容**：</p>
 * <ul>
 *   <li><b>单条</b>：顶层平铺技能字段（字段同 §2.1.4 元素）—— 由继承 {@link ReportSkillsRequest.SkillDTO} 承载；</li>
 *   <li><b>批量</b>：{@code {skills:[…]}}。</li>
 * </ul>
 *
 * <p><b>批量判定</b>：{@code skills} 字段**出现即批量**（含空数组 ⇒ 空批 no-op），与旧实现
 * {@code body.get("skills") instanceof List} 分支等价；否则取顶层 {@code skillId} 单条。</p>
 */
public class ApplySkillsRequest extends ReportSkillsRequest.SkillDTO {

    @JSONField(name = "skills")
    private List<ReportSkillsRequest.SkillDTO> skills;

    public List<ReportSkillsRequest.SkillDTO> getSkills() {
        return skills;
    }

    public void setSkills(List<ReportSkillsRequest.SkillDTO> skills) {
        this.skills = skills;
    }

    /** 批量形态：{@code skills} 字段出现即为批量（空数组 ⇒ 空批 no-op，与旧 Map 契约一致）。
     * <p>{@code serialize=false}：此为**判定方法**，非协议字段，避免导出多余 {@code batch} 键。</p> */
    @JSONField(serialize = false)
    public boolean isBatch() {
        return skills != null;
    }

    /** D5：收全错误（批量 ⇒ 逐元素校验；单条 ⇒ 校验自身；两者皆缺 ⇒ 报错）。 */
    public List<String> validate() {
        List<String> errs = new ArrayList<>();
        if (skills != null) {
            for (int i = 0; i < skills.size(); i++) {
                ReportSkillsRequest.SkillDTO s = skills.get(i);
                if (s != null) {
                    errs.addAll(s.validate(i));
                }
            }
        } else if (!DtoValidators.blank(getSkillId())) {
            errs.addAll(validate(0));
        } else {
            errs.add("需提供 skills[] 或 skillId");
        }
        return errs;
    }
}
