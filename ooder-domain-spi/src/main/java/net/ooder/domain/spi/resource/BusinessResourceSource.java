package net.ooder.domain.spi.resource;

import java.util.List;
import java.util.Map;

/**
 * ★ 2026-10-07（G6 数据面外置）：**业务资源登记端口（SPI）**。
 *
 * <h3>为什么需要它</h3>
 * <p>A 平台基线（scene-engine / ooder-pro）原先在**代码与资源**里硬编码业务数据：
 * 领域注册表路径、BPM 知识卡种子里的业务卡片等 —— 使 A 在数据面持有业务身份，
 * 违反「A 零业务」（G6「数据面外置」）。</p>
 *
 * <p>本端口把"数据从哪来"倒置给 B/C：宿主只保留**解析/合并/装载机制**，
 * 业务方各自登记自己携带的 classpath 资源；宿主按类型收集并合并。</p>
 *
 * <h3>★ 为什么是"按类型登记"而不是每个用途一个端口</h3>
 * <p>G6 涉及的资源形态会持续增加（领域注册表 → 知识卡种子 → 规则集 …）。
 * 按用途各开一个端口会造成**端口增殖**（每个都只有 1 个消费点），
 * 故统一为一个"资源类型 → 路径列表"的登记面，新增资源形态只加常量、不加接口。</p>
 *
 * <h3>契约口径</h3>
 * <ul>
 *   <li><b>只提供数据</b>：返回 classpath 相对路径（或 {@code file:} / 绝对路径），
 *       解析、合并、查询等机制留在宿主；</li>
 *   <li><b>可缺失</b>：无实现 / 类型未登记 / 路径不存在 → 宿主跳过（调用方按缺席降级，不抛异常）；</li>
 *   <li><b>多实现取并集</b>：同一类型可由多个业务模块登记，宿主合并（去重、保序）；</li>
 *   <li>返回 {@code Map<String,List<String>>} 而非业务模型，保持端口**零业务类型**。</li>
 * </ul>
 *
 * <p>实现方：{@code ooder-biz-finance} / {@code ooder-biz-patent} 等；
 * 装载方：{@link BusinessResourceLoader}。本接口零依赖（仅 JDK），由 {@code ooder-domain-spi} 承载。</p>
 */
public interface BusinessResourceSource {

    /** 资源类型：领域注册表 JSON（消费方 {@code DomainRegistryServiceImpl}）。 */
    String RESOURCE_DOMAIN_REGISTRY = "domain-registry";

    /** 资源类型：BPM 知识卡种子 JSON（消费方 {@code KnowledgeCardTool} / {@code BpmKnowledgeCardStore}）。 */
    String RESOURCE_KNOWLEDGE_CARD_SEED = "knowledge-card-seed";

    /**
     * 资源类型：**意图关键词预路由组** JSON（消费方 {@code IntentDispatchScene}）。
     *
     * <p>文件形态与平台基线 {@code knowledge/intent-keyword-route-config.json} 一致
     * （{@code {"routeGroups":[{id,priority,rules:[…]}]}}），宿主按 {@code priority} 升序**合并**。</p>
     */
    String RESOURCE_ROUTE_GROUP = "intent-route-group";

    /**
     * 本业务方登记的 classpath 资源：**资源类型 → 资源路径列表**。
     *
     * @return 类型 → 路径列表；无登记 → 空 Map（不得返回 {@code null}）
     */
    Map<String, List<String>> registerResources();

    /** 来源标识（仅用于日志诊断）。 */
    default String sourceId() {
        return getClass().getName();
    }

    /**
     * 本业务包随 jar 携带的**知识分类目录名**（对应 {@code knowledge/<category>/} 的 {@code <category>}）。
     *
     * <p><b>为什么需要它</b>：RAG 索引器按"资源 URL 里的分类段"决定知识桶（kbId），
     * 原先由 A 基线的**内置兜底白名单**硬编码业务分类（如 {@code patent-examination}）。
     * 现改为业务包自行声明，A 不再持有业务分类字面量。</p>
     *
     * <p><b>口径</b>：只声明**新增业务分类**；平台自带分类（sg-* / bpm-property 等）仍由基线持有。
     * 返回空表示本包不新增分类（默认）。</p>
     *
     * @return 分类目录名列表；无 → 空列表
     */
    default List<String> knowledgeCategories() {
        return java.util.Collections.emptyList();
    }
}
