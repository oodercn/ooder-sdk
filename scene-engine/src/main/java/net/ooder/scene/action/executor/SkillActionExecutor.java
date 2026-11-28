package net.ooder.scene.action.executor;

import java.util.List;
import java.util.Map;

/**
 * 技能管理动作执行器接口
 *
 * <p>定义技能管理的核心业务逻辑接口，由 ooder-pro 模块提供具体实现。
 * scene-engine 中的 SkillManagementActions 通过此接口委托实际业务逻辑。</p>
 */
public interface SkillActionExecutor {

    /**
     * 列出已安装的技能
     *
     * @param category  技能分类过滤（可选）
     * @param installed 是否仅显示已安装（可选）
     * @return 技能列表
     */
    List<Map<String, Object>> listSkills(String category, Boolean installed);

    /**
     * 获取指定技能的详细信息
     *
     * @param skillId 技能ID
     * @return 技能详情
     */
    Map<String, Object> getSkillInfo(String skillId);

    /**
     * 安装指定技能
     *
     * @param skillId 技能ID
     * @param config  安装配置（JSON字符串，可选）
     * @return 安装结果
     */
    Map<String, Object> installSkill(String skillId, String config);

    /**
     * 卸载指定技能
     *
     * @param skillId 技能ID
     * @return 卸载结果
     */
    Map<String, Object> uninstallSkill(String skillId);

    /**
     * 搜索可用的技能包
     *
     * @param query    搜索关键词
     * @param category 技能分类过滤（可选）
     * @return 搜索结果列表
     */
    List<Map<String, Object>> searchSkills(String query, String category);
}
