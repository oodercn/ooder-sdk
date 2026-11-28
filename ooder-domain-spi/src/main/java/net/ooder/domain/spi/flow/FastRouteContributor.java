package net.ooder.domain.spi.flow;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * ★ 2026-10-07（契约迁址）：**关键词极速预路由贡献端口（SPI）** —— 原
 * {@code net.ooder.scene.spi.flow.FastRouteContributor}。
 *
 * <h3>为什么需要它</h3>
 * <p>宿主 {@code StudioChatRouter} 的"极速预路由"（零 LLM，命中即确定性直达场景）需要一张
 * <b>业务路由表</b>（正则 → 流程 id）、一张<b>场景级排除表</b>与一份<b>场景锚定名</b>。
 * 这些表原硬编码在宿主静态块里 —— 构成"宿主 → 业务数据"的硬编码耦合。</p>
 *
 * <p>评分算法、匹配循环、日志等**机制留在宿主**；本端口只提供**数据**。缺席即降级
 * （宿主只用平台自身的路由表）。</p>
 *
 * <p>本接口零依赖（仅 JDK），由 {@code ooder-domain-spi} 模块承载。</p>
 */
public interface FastRouteContributor {

    /**
     * 快速路由规则（**有序**：靠前的先参与评分；同一流程可有多条规则）。
     */
    List<RouteRule> fastRoutes();

    /**
     * 场景级排除表：{@code flowId -> 排除正则}。命中排除词的输入不参与该场景的快速路由。
     */
    Map<String, String> fastRouteExclusions();

    /**
     * 场景锚定名：{@code flowId -> 锚定名列表}（输入以锚定名开头时强加分，防串场景）。
     */
    Map<String, List<String>> sceneAnchorNames();

    /**
     * **动作+对象加权提示** —— {@code flowId -> 该流程的"动作+产出物"短语正则列表}。
     *
     * <p><b>解决什么问题</b>：评分制只看"命中了几个词"，无法区分**输入物**与**产出物**。
     * 泛词（输入物）不应压过"动作+产出物"的确定性组合。</p>
     *
     * <p><b>机制</b>：命中某流程的任一提示短语 ⇒ 该流程在当前评分上获得**强加分**
     * （宿主 {@code ooder.chat.route.action-object-weight}，默认 50）。业务短语由**业务模块自持**，
     * 宿主不硬编码任何业务身份。默认空 map ⇒ 不启用，零行为变化。</p>
     */
    default Map<String, List<String>> actionObjectHints() {
        return Collections.emptyMap();
    }

    /** 单条快速路由规则：**不区分大小写**的正则 → 目标流程 id。 */
    final class RouteRule {
        private final String regex;
        private final String flowId;

        public RouteRule(String regex, String flowId) {
            this.regex = regex;
            this.flowId = flowId;
        }

        public String regex() {
            return regex;
        }

        public String flowId() {
            return flowId;
        }
    }
}
