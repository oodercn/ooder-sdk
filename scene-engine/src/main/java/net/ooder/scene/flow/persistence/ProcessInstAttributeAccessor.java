package net.ooder.scene.flow.persistence;

/**
 * 流程实例扩展属性访问接口。
 * 由aiserver模块实现，通过BPM接口读写EIProcessInst的扩展属性。
 * scene-engine模块仅依赖此接口，不直接依赖BPM引擎。
 */
public interface ProcessInstAttributeAccessor {

    /**
     * 获取流程实例扩展属性值
     * @param processInstId 流程实例ID
     * @param attrName 属性名
     * @return 属性值，不存在返回null
     */
    String getAttribute(String processInstId, String attrName);

    /**
     * 设置流程实例扩展属性值
     * @param processInstId 流程实例ID
     * @param attrName 属性名
     * @param attrValue 属性值
     */
    void setAttribute(String processInstId, String attrName, String attrValue);

    /**
     * 获取流程实例所有扩展属性
     * @param processInstId 流程实例ID
     * @return 属性Map，不存在返回空Map
     */
    java.util.Map<String, String> getAllAttributes(String processInstId);
}
