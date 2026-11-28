package net.ooder.bpm.client.data;

import java.io.Serializable;

/**
 * ★ 技能定义 ESB 传输 bean（P0 存储总线·下行）。
 *
 * <p>字段与 bpm-server {@code SkillDefService.convertSkillRow(...)} 产出的键一一对应，
 * 供 Studio 客户端经 ESB 读取 BPM 持久化的技能定义（{@code BPM_SKILL_DEF}）。</p>
 *
 * <p><b>为什么用具体 bean 而不是 {@code Map}</b>：ESB 客户端的返回反序列化
 * （{@code JSONGenUtil.getInnerType}）会递归取"最内层类型参数"；若声明为
 * {@code ResultModel<List<Map<String,Object>>>} 会被解析成 {@code String}，
 * 导致 data 无法还原。故与既有 {@code FDTServiceAPI.getAllActivityDataFormDef}
 * （{@code ResultModel<List<FormClassBean>>}）保持同构，使用具体 bean。</p>
 */
public class SkillDefBean implements Serializable {

    private static final long serialVersionUID = 1L;

    private String skillId;
    private String name;
    private String description;
    private String icon;
    private String version;
    private String status;
    private String form;
    private String category;
    private String provider;
    private Long createdTime;
    private Long modifiedTime;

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

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getIcon() {
        return icon;
    }

    public void setIcon(String icon) {
        this.icon = icon;
    }

    public String getVersion() {
        return version;
    }

    public void setVersion(String version) {
        this.version = version;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getForm() {
        return form;
    }

    public void setForm(String form) {
        this.form = form;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public Long getCreatedTime() {
        return createdTime;
    }

    public void setCreatedTime(Long createdTime) {
        this.createdTime = createdTime;
    }

    public Long getModifiedTime() {
        return modifiedTime;
    }

    public void setModifiedTime(Long modifiedTime) {
        this.modifiedTime = modifiedTime;
    }
}
