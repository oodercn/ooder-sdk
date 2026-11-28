package net.ooder.domain.spi.form;

/**
 * ★ 2026-10-11（formAgent P3-1）：**DesignerFirst 建模编排端口（SPI）**。
 *
 * <p>DesignerFirst（设计优先）三建模编排器从宿主内核（A：ooder-pro）迁移到表单领域业务包
 * （C：ooder-biz-form）后，宿主仅按本端口注入调用；<b>编排语义由实现方（领域包）承载</b>，
 * 宿主不硬编码任何表单领域身份。</p>
 *
 * <h3>契约口径</h3>
 * <ul>
 *   <li>宿主只依赖本接口；实现缺席（C 未装载）→ 注入为 null，调用方降级 skip；</li>
 *   <li>实现方：{@code ooder-biz-form} 的 {@code DesignerFirstModelingPortAdapter}。</li>
 * </ul>
 *
 * <p>本接口零依赖（仅 JDK），由 {@code ooder-domain-spi} 模块承载。</p>
 */
public interface DesignerFirstModelingPort {

    /**
     * 按流程活动 ID 执行 DesignerFirst 对应阶段。
     *
     * @param callback       宿主 {@code ChatScene.StreamCallback}（以 {@code Object} 传递，避免接口依赖宿主类型）；可为 null
     * @param designIntensity 前端传入的设计强度（flash/normal/height），null 表示由用户选择
     */
    void executeStageByActivityId(String conversationId, String sessionId, String projectName,
        String userInput, String processInstId, String activityId, Object callback, String designIntensity);
}
