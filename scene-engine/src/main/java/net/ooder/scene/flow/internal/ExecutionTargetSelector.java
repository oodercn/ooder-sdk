package net.ooder.scene.flow.internal;

import net.ooder.scene.flow.spi.ExecutionTarget;
import net.ooder.scene.flow.spi.ExecutionTargetResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * ★ 2026-10-11（执行体选择接入中心寻址）：**执行体选择器** —— 运行层选目标的唯一决策点。
 *
 * <h3>决策优先级</h3>
 * <ol>
 *   <li><b>静态 {@code remoteAgent}</b> 非空 ⇒ 直接用（既有语义不变，记为 {@code static}）；</li>
 *   <li>否则若启用且注入了 {@link ExecutionTargetResolver} ⇒ 经**中心**解析（{@code SC_NODE}/
 *       {@code SC_AGENT} 权威），命中 → 用解析出的 agentId（记为来源）；未命中 → {@code center-miss}；</li>
 *   <li>未启用/未注入/异常 ⇒ 不解析（{@code none}/{@code center-error}），由调用方维持存量口径。</li>
 * </ol>
 *
 * <p><b>边界</b>：本选择器**只在调用方已判定"需要远端"时**被调用（见 {@code ActivityDispatcher}），
 * 因此**绝不会把本地活动改为远端** —— 只用于为已声明远端但缺目标的活动补全执行体。</p>
 */
@Component
public class ExecutionTargetSelector {

    private static final Logger log = LoggerFactory.getLogger(ExecutionTargetSelector.class);

    @Autowired(required = false)
    private ExecutionTargetResolver resolver;

    /** 中心寻址开关（缺省开；仅在注入了 resolver 的宿主生效）。 */
    @Value("${scene.flow.execution.center-resolve.enabled:true}")
    private boolean enabled;

    /**
     * 选择执行体。
     *
     * @param skillId         活动绑定的技能 ID（可空）
     * @param capability      能力/场景标识（可空）
     * @param context         活动上下文（只读线索）
     * @param staticRemoteAgent 活动显式声明的目标（非空即直接采用，不再解析）
     * @return 决策（{@code agentId} 可空；{@code source} 供审计）
     */
    public Decision select(String skillId, String capability, Map<String, Object> context,
                           String staticRemoteAgent) {
        if (hasText(staticRemoteAgent)) {
            return new Decision(staticRemoteAgent, null, null, "static");
        }
        if (!enabled || resolver == null) {
            return new Decision(null, null, null, "none");
        }
        try {
            ExecutionTarget t = resolver.resolve(skillId, capability, context);
            if (t != null && hasText(t.getAgentId())) {
                return new Decision(t.getAgentId(), t.getNodeId(), t.getNodeUrl(),
                    hasText(t.getSource()) ? t.getSource() : "center");
            }
            return new Decision(null, t != null ? t.getNodeId() : null,
                t != null ? t.getNodeUrl() : null, "center-miss");
        } catch (Exception e) {
            log.warn("[ExecTarget] 中心解析异常(回落静态口径): skillId={}, err={}", skillId, e.getMessage());
            return new Decision(null, null, null, "center-error");
        }
    }

    private static boolean hasText(String s) {
        return s != null && !s.trim().isEmpty();
    }

    /** 选择结果：目标 + 承载节点 + 节点可达基址 + 来源（供审计写入活动上下文）。 */
    public static final class Decision {
        public final String agentId;
        public final String nodeId;
        /** ★ 承载节点可达基址（可作北向 base URL）；可空。 */
        public final String nodeUrl;
        public final String source;

        public Decision(String agentId, String nodeId, String nodeUrl, String source) {
            this.agentId = agentId;
            this.nodeId = nodeId;
            this.nodeUrl = nodeUrl;
            this.source = source;
        }

        public boolean hasTarget() {
            return agentId != null && !agentId.trim().isEmpty();
        }
    }
}
