package net.ooder.scene.action.executor;

import java.util.Map;

/**
 * 持久层生成动作执行器接口
 *
 * <p>定义持久层代码生成的核心业务逻辑接口，由 ooder-pro 模块提供具体实现。
 * scene-engine 中的 PersistenceLayerActions 通过此接口委托实际业务逻辑。</p>
 */
public interface PersistenceLayerActionExecutor {

    /**
     * 根据描述生成持久层代码
     *
     * @param description 持久层代码描述
     * @param buildLevel  生成级别: SIMPLE/STANDARD/FULL
     * @param entityName  实体名称（可选）
     * @param fields      逗号分隔的字段定义（可选）
     * @return 生成结果
     */
    Map<String, Object> generate(String description, String buildLevel, String entityName, String fields);

    /**
     * 查询持久层模板信息
     *
     * @param templateType 模板类型: VO/DO/Service/ServiceImpl/DAO
     * @return 模板信息
     */
    Map<String, Object> getTemplate(String templateType);

    /**
     * 编译持久层代码
     *
     * @param code        待编译的代码
     * @param projectName 项目名称
     * @return 编译结果
     */
    Map<String, Object> compile(String code, String projectName);
}
