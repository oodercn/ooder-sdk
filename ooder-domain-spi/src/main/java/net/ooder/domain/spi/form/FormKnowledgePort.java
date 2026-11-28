package net.ooder.domain.spi.form;

import java.util.List;
import java.util.Map;

/**
 * ★ 2026-10-11（formAgent 泛化）：**表单知识接入端口（SPI）**。
 *
 * <p>为"知识智能接入"提供表单/字段级领域知识的检索入口：字段语义（术语/业务词典）、
 * 校验规则、流程规则。知识资源归 B 领域包（{@code knowledge/form/**}），
 * 由实现方加载并提供检索。</p>
 *
 * <h3>契约口径</h3>
 * <ul>
 *   <li>宿主/LLM 建模时按需检索；能力缺席 → 空结果（降级为无知识增强）；</li>
 *   <li>实现方：{@code ooder-biz-form} 的 {@code FormKnowledgeProvider}。</li>
 * </ul>
 *
 * <p>本接口零依赖（仅 JDK），由 {@code ooder-domain-spi} 模块承载。</p>
 */
public interface FormKnowledgePort {

    /**
     * 按关键词检索表单领域规则。
     *
     * @return 规则条目列表（每项含 {@code ruleId/scope/expression/description} 等）；缺席 → 空列表
     */
    List<Map<String, Object>> searchRules(String keyword, int limit);

    /**
     * 取字段语义（术语 / 业务含义 / 别名）。
     *
     * @return 字段语义描述；未知字段 → {@code null}
     */
    Map<String, Object> fieldSemantics(String fieldName);
}
