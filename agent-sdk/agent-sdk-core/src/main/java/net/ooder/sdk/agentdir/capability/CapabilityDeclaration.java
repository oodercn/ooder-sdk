package net.ooder.sdk.agentdir.capability;

import java.util.List;
import java.util.Map;

/**
 * ★ L3 执行体目录层（2026-09-11 A2A 跨层重构）：只做 Agent/能力目录与注册心跳，不含消息协议（协议层见 net.ooder.a2a）。
 *
 * 能力声明接口（泛型版本）
 *
 * <p>定义Skill的能力声明规范</p>
 *
 * @param <M> 元数据类型
 * @param <D> 默认值类型
 * @author Ooder Team
 * @version 2.3
 * @since 2.3
 */
public interface CapabilityDeclaration<M, D> {

    /**
     * 获取能力ID
     *
     * @return 能力唯一标识
     */
    String getId();

    /**
     * 获取能力名称
     *
     * @return 能力名称
     */
    String getName();

    /**
     * 获取能力描述
     *
     * @return 能力描述
     */
    String getDescription();

    /**
     * 获取输入参数定义
     *
     * @return 参数定义列表
     */
    List<ParameterDefinition<D>> getInputParameters();

    /**
     * 获取输出定义
     *
     * @return 输出定义
     */
    OutputDefinition getOutput();

    /**
     * 获取能力元数据
     *
     * @return 元数据映射
     */
    Map<String, M> getMetadata();
    
    /**
     * 创建通用能力声明（向后兼容）
     */
    static CapabilityDeclaration<Object, Object> createGeneric() {
        throw new UnsupportedOperationException("Use implementation class");
    }

    /**
     * 参数定义（泛型版本）
     * @param <D> 默认值类型
     */
    class ParameterDefinition<D> {
        private String name;
        private String type;
        private String description;
        private boolean required;
        private D defaultValue;

        public ParameterDefinition() {}

        public ParameterDefinition(String name, String type, String description, boolean required) {
            this.name = name;
            this.type = type;
            this.description = description;
            this.required = required;
        }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public boolean isRequired() { return required; }
        public void setRequired(boolean required) { this.required = required; }
        public D getDefaultValue() { return defaultValue; }
        public void setDefaultValue(D defaultValue) { this.defaultValue = defaultValue; }
    }

    /**
     * 输出定义
     */
    class OutputDefinition {
        private String type;
        private String description;

        public OutputDefinition() {}

        public OutputDefinition(String type, String description) {
            this.type = type;
            this.description = description;
        }

        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
    }
}
