package net.ooder.bpm.client.data;

import java.io.Serializable;

/**
 * ★ 技能定义变更条目 ESB 传输 bean（P0 存储总线·下行增量）。
 *
 * <p>对应 bpm-server {@code SkillDefService.getChangelog(long since)} 的返回项。</p>
 *
 * <p><b>已知限制</b>：bpm-server 的 changelog 由时间戳推导，**无法表达 DELETE**
 * （被物理删除的行不会再出现在结果集中）；本 bean 保留 {@code operationType}
 * 以承载 CREATE/UPDATE，DELETE 的可靠传播留待后续阶段（软删/真实变更表）。</p>
 */
public class SkillChangeBean implements Serializable {

    private static final long serialVersionUID = 1L;

    private String changeId;
    private String skillId;
    private String name;
    private String operationType;
    private Long changeTime;

    public String getChangeId() {
        return changeId;
    }

    public void setChangeId(String changeId) {
        this.changeId = changeId;
    }

    public String getSkillId() {
        return skillId;
    }

    public void setSkillId(String skillId) {
        this.skillId = skillId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getOperationType() {
        return operationType;
    }

    public void setOperationType(String operationType) {
        this.operationType = operationType;
    }

    public Long getChangeTime() {
        return changeTime;
    }

    public void setChangeTime(Long changeTime) {
        this.changeTime = changeTime;
    }
}
