package net.ooder.domain.spi.flow;

/**
 * 流程定义只读端口（JDK-only，C 层消费者依赖它，而不是 scene-engine / bpm-web）。
 *
 * <p>实现方由 C 层提供（{@code ooder-biz-form} 的 SceneEngineProcessDefinitionPort），
 * 负责把 B 层 {@code process-def/<processId>/<version>.json} 投影成 {@link ProcessDefinitionView}。
 * 能力缺席时调用方按 null/空结果降级，不阻塞主链。</p>
 */
public interface ProcessDefinitionPort {

    String API_VERSION = "ooder.process/v1";

    /**
     * 按 processId + version 读取定义。
     *
     * @return 定义视图；不存在返回 {@code null}
     */
    ProcessDefinitionView load(String processId, String version);

    /** 定义是否存在。 */
    boolean exists(String processId, String version);
}
