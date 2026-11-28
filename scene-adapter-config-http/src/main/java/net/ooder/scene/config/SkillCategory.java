package net.ooder.scene.config;

/**
 * 技能分类展示模型（配置POJO）
 * 
 * <p>注意：本类与 {@link net.ooder.scene.skill.model.SkillCategory} 枚举不同，
 * 本类仅用于配置展示场景的轻量级数据传输。</p>
 */
public class SkillCategory {
    
    private String id;
    private String name;
    private String description;
    private int count;
    private String icon;
    
    public SkillCategory() {}
    
    public SkillCategory(String id, String name, int count) {
        this.id = id;
        this.name = name;
        this.count = count;
    }
    
    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    
    public int getCount() { return count; }
    public void setCount(int count) { this.count = count; }
    
    public String getIcon() { return icon; }
    public void setIcon(String icon) { this.icon = icon; }
    
    @Override
    public String toString() {
        return "SkillCategory{id=" + id + ", name=" + name + ", count=" + count + "}";
    }
}
