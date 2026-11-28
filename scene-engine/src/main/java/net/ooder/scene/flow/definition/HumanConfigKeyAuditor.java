package net.ooder.scene.flow.definition;

import net.ooder.bpm.metadata.enums.ActivityType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * ★ DEAD-CONFIG-001（2026-11-08）：流程定义 config 里「写了但无人消费」的键审计。
 *
 * <p><b>为什么需要</b>：{@code HumanBehaviorAssembler} 装配人工行为时按白名单透传 config，
 * 白名单外（尤其是 {@code timeoutSeconds} / {@code timeoutBehavior} 这类超时键）会被
 * <b>静默丢弃</b>——不报错、不告警、界面也不显示，于是"看起来设了保护其实没设"。
 * tax-burden 的 180 秒就是这么消失的（实际按会话层 30 分钟默认值处理）。</p>
 *
 * <p><b>本类只做"响"，不做"通"</b>：不建立别名让旧键生效，也不改任何 definition.json。
 * 生效与否是行为变更，须单独立项。</p>
 *
 * <p>触发点：定义加载（{@link JsonProcessDefinitionRepository#load}/{@link #listAll}），
 * 每个 definitionId 只审计一次。</p>
 */
public final class HumanConfigKeyAuditor {

    private static final Logger log = LoggerFactory.getLogger(HumanConfigKeyAuditor.class);

    /** 超时/降级类键（命中即 WARN —— 这类"保护"失效后果最重） */
    private static final Pattern TIMEOUT_LIKE = Pattern.compile("(?i).*(timeout|fallback|expire|deadline).*");

    /**
     * 已被消费的 config 键（引擎装配 + 面板/前端已知消费者）。
     * 只用于降低噪音，不是"合法键"白名单——未列入的键只会被汇总列出，不会被改。
     */
    private static final Set<String> CONSUMED = new HashSet<>(Arrays.asList(
        // 引擎装配：白名单同名键 + 别名源键 + 模式专属
        "message", "confirmType", "timeoutMs", "timeoutPolicy", "hooks", "actions",
        "knowledgeRef", "critical", "redlineWhen", "redlineReason", "formSchema",
        "fields", "requiredFields", "approvers", "approvalLevel", "approvalActions",
        "approvalTimeout", "delegateTargets", "delegateMode", "delegateOptions",
        "h2aConfig", "withdrawEnabled", "autoPass", "branchLabels", "pausedSubtitle",
        // 面板/前端/ooder-pro 已知消费者
        "options", "operations", "nextStepHints", "stage", "domainRole", "tags",
        "crudPattern", "crudTemplateRef", "confirmMessage", "description",
        "selectedBranch", "displayAnnotation", "uiType", "humanMode"
    ));

    private HumanConfigKeyAuditor() {
    }

    /** 超时/降级类键（供离线 CLI 复用，避免两套判据漂移） */
    public static boolean isTimeoutLike(String key) {
        return key != null && TIMEOUT_LIKE.matcher(key).matches();
    }

    /** 已被消费的键（供离线 CLI 复用） */
    public static boolean isConsumed(String key) {
        return key != null && CONSUMED.contains(key);
    }

    /**
     * 审计单个定义（幂等：由调用方用 {@code audited} 去重）。
     *
     * @param def     流程定义
     * @param audited 已审计的 definitionId 集合（并发安全由调用方保证）
     */
    public static void audit(ProcessDefinition def, Set<String> audited) {
        if (def == null || def.getDefinitionId() == null) {
            return;
        }
        if (audited != null && !audited.add(def.getDefinitionId())) {
            return;
        }
        try {
            List<String> deadTimeout = new ArrayList<>();
            List<String> unknown = new ArrayList<>();
            for (ActivityDefinition act : def.getAllActivities()) {
                // 只审 HUMAN 活动：其它类型的 config 由各自执行器消费，套人工行为白名单会误报
                if (act == null || act.getType() != ActivityType.HUMAN) {
                    continue;
                }
                Map<String, Object> cfg = act.getConfig();
                if (cfg == null || cfg.isEmpty()) {
                    continue;
                }
                for (Map.Entry<String, Object> e : cfg.entrySet()) {
                    String key = e.getKey();
                    if (key == null || isConsumed(key)) {
                        continue;
                    }
                    if (isTimeoutLike(key)) {
                        deadTimeout.add(act.getActivityId() + "." + key + "=" + e.getValue());
                        // 逐条 WARN：带定义名 / 活动 id / 键名 / 键值
                        log.warn("[HumanConfigKeyAudit] ★ DEAD-CONFIG 未识别超时键(按不存在处理，不会生效): "
                                + "definition={}, activity={}, key={}, value={}",
                            def.getDefinitionId(), act.getActivityId(), key, e.getValue());
                    } else {
                        unknown.add(act.getActivityId() + "." + key);
                    }
                }
            }
            if (!deadTimeout.isEmpty() || !unknown.isEmpty()) {
                log.warn("[HumanConfigKeyAudit] definition={} 存在未被消费的 config 键: "
                        + "deadTimeout={}, unknownOthers={}",
                    def.getDefinitionId(), deadTimeout, unknown);
            }
            // ★ 固定留痕：即使无死键也留一行，供离线巡检（DeadConfigAuditor --log）判定
            //   "该定义是否被加载过"——否则"没 WARN"既可能是干净、也可能是从没加载。
            log.info("[HumanConfigKeyAudit] audited definition={} deadTimeout={} unknown={}",
                def.getDefinitionId(), deadTimeout.size(), unknown.size());
        } catch (Exception e) {
            log.debug("[HumanConfigKeyAudit] 审计跳过(definition={}): {}", def.getDefinitionId(), e.getMessage());
        }
    }
}
