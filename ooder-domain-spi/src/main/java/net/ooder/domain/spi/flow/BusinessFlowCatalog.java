package net.ooder.domain.spi.flow;

import java.util.Collections;
import java.util.Set;

/**
 * ★ 2026-10-07（契约迁址）：**业务流程分类端口（SPI）** —— 原 {@code net.ooder.scene.spi.flow.BusinessFlowCatalog}。
 *
 * <h3>为什么需要它</h3>
 * <p>宿主侧 Router / Scene / SSE 推送需要判定"这条消息是否落在业务流程上"
 * （用于纯咨询拦截、启动分支分类、HUMAN CHOICE 卡等）。该集合原硬编码在
 * {@code ooder-pro} 的 {@code BaseChatScene.FINANCE_FLOW_IDS} 与 {@code StudioChatRouter}
 * （双份定义），后由本端口倒置为"业务模块自注册"。</p>
 *
 * <h3>契约口径</h3>
 * <ul>
 *   <li>宿主只依赖本接口；<b>能力缺席时降级</b>（返回空集合，调用方按缺席跳过守卫）；</li>
 *   <li>多个业务模块可各自提供实现，宿主侧解析时**取并集**；</li>
 *   <li>实现方：{@code ooder-biz-finance} 的 {@code FinanceFlowCatalog}。</li>
 * </ul>
 *
 * <p>本接口零依赖（仅 JDK），由 {@code ooder-domain-spi} 模块承载，
 * 使 A 平台基线（scene-engine / ooder-pro）不再持有业务域身份。</p>
 */
public interface BusinessFlowCatalog {

    /**
     * 需要业务级守卫的流程定义 ID 集合（本平台中 flowId == sceneId）。
     *
     * @return 流程 ID 集合；能力缺席 → 空集合（调用方按缺席降级）
     */
    Set<String> businessFlowIds();

    /** 是否业务流程（缺省按 {@link #businessFlowIds()} 判定）。 */
    default boolean isBusinessFlow(String id) {
        return id != null && businessFlowIds().contains(id);
    }

    /**
     * ★ 2026-11-10（A 层去硬编码）：**完成必须有产物**的流程集合。
     *
     * <p>由 B/C 业务侧声明，A 层只读取；缺省空集合 ⇒ 不做产物闸门（保持旧行为）。
     * 用于替换 {@code SseEventAssembler} 里硬编码的 module-build/dbfirst-build/viewfirst-build。</p>
     */
    default Set<String> artifactRequiredFlowIds() {
        return Collections.emptySet();
    }

    /**
     * ★ 2026-11-10（A 层去硬编码）：业务侧**默认流程 ID**。
     *
     * <p>供编排阶段在无明确 intent/mode 时兜底；缺省 null ⇒ 调用方回落首个业务流程。</p>
     */
    default String defaultFlowId() {
        return null;
    }
}
