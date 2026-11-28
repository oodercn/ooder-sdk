package net.ooder.scene.action.builtin;

import net.ooder.scene.action.ActionContext;
import net.ooder.scene.action.ActionExecutor;
import net.ooder.scene.action.ActionResult;
import net.ooder.scene.skill.unit.action.UnifiedAction;
import net.ooder.scene.audit.AuditService;
import net.ooder.scene.audit.AuditStats;
import net.ooder.scene.core.AuditLog;
import net.ooder.scene.core.AuditLogFilter;
import net.ooder.scene.core.PageRequest;
import net.ooder.scene.core.PageResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.*;

/**
 * Audit查询 UnifiedAction 实现
 *
 * <p>提供工作模式下的审计日志查询和统计功能，
 * 所有角色均可访问（只读操作）。</p>
 */
// ★ S3 二期 二-2：@Lazy(false) 强制提前初始化 —— 否则 lazy-init 下 @PostConstruct 不执行，
//   ActionExecutorImpl 动作注册表恒空（同 NlpSkillRegistry 既有先例）
@Component
@Lazy(false)
public class AuditActions {

    private static final Logger log = LoggerFactory.getLogger(AuditActions.class);

    @Autowired
    private AuditService auditService;

    @Autowired
    private ActionExecutor actionExecutor;

    @PostConstruct
    public void init() {
        log.info("[AuditActions] 注册审计查询动作...");
        actionExecutor.registerAction(new QueryAuditAction(auditService));
        actionExecutor.registerAction(new AuditStatsAction(auditService));
        log.info("[AuditActions] 已注册 {} 个审计查询动作", 2);
    }

    // ========== QueryAuditAction ==========

    public static class QueryAuditAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(QueryAuditAction.class);
        private final AuditService auditService;

        public QueryAuditAction(AuditService auditService) {
            this.auditService = auditService;
        }

        @Override
        public String getActionId() {
            return "audit.query";
        }

        @Override
        public String getDescription() {
            return "查询审计日志，支持分页和条件过滤，所有角色可访问";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("page", Map.of("type", "integer", "description", "页码，默认1"));
            properties.put("pageSize", Map.of("type", "integer", "description", "每页条数，默认20"));
            properties.put("userId", Map.of("type", "string", "description", "用户ID过滤"));
            properties.put("eventType", Map.of("type", "string", "description", "事件类型过滤"));
            properties.put("severity", Map.of("type", "string", "description", "级别过滤（INFO/WARN/ERROR/CRITICAL/DEBUG，忽略大小写）"));
            properties.put("action", Map.of("type", "string", "description", "动作过滤（精确）"));
            properties.put("result", Map.of("type", "string", "description", "结果过滤（success/failure 等，忽略大小写）"));
            properties.put("keyword", Map.of("type", "string", "description", "关键字模糊匹配（logId/类型/动作/目标/结果/描述/来源/用户/traceId）"));
            properties.put("traceId", Map.of("type", "string", "description", "跨系统链路 id 精确过滤（与 console X-Trace-Id 同源）"));
            properties.put("startTime", Map.of("type", "integer", "description", "开始时间戳"));
            properties.put("endTime", Map.of("type", "integer", "description", "结束时间戳"));
            schema.put("properties", properties);
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return null;
        }

        @Override
        public String getCategory() {
            return "audit";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[QueryAuditAction] 执行查询审计日志...");
            Map<String, Object> params = context.getParams();
            try {
                int page = params.containsKey("page") ?
                    ((Number) params.get("page")).intValue() : 1;
                int pageSize = params.containsKey("pageSize") ?
                    ((Number) params.get("pageSize")).intValue() : 20;

                PageRequest pageRequest = new PageRequest(page, pageSize);

                AuditLogFilter filter = new AuditLogFilter();
                if (params.containsKey("userId")) {
                    filter.setUserId((String) params.get("userId"));
                }
                if (params.containsKey("eventType")) {
                    filter.setEventType((String) params.get("eventType"));
                }
                if (params.containsKey("severity")) {
                    filter.setSeverity((String) params.get("severity"));
                }
                if (params.containsKey("action")) {
                    filter.setAction((String) params.get("action"));
                }
                if (params.containsKey("result")) {
                    filter.setResult((String) params.get("result"));
                }
                if (params.containsKey("keyword")) {
                    filter.setKeyword((String) params.get("keyword"));
                }
                if (params.containsKey("traceId")) {
                    filter.setTraceId((String) params.get("traceId"));
                }
                if (params.containsKey("startTime")) {
                    filter.setStartTime(((Number) params.get("startTime")).longValue());
                }
                if (params.containsKey("endTime")) {
                    filter.setEndTime(((Number) params.get("endTime")).longValue());
                }

                PageResult<AuditLog> result = auditService.query(pageRequest, filter);

                List<Map<String, Object>> items = new ArrayList<>();
                if (result.getItems() != null) {
                    for (AuditLog auditLog : result.getItems()) {
                        items.add(auditLogToMap(auditLog));
                    }
                }

                Map<String, Object> data = new LinkedHashMap<>();
                data.put("logs", items);
                data.put("total", result.getTotal());
                data.put("page", result.getPageNum());
                data.put("pageSize", result.getPageSize());
                return ActionResult.success(data);
            } catch (Exception e) {
                log.error("[QueryAuditAction] 查询失败", e);
                return ActionResult.failure("查询失败: " + e.getMessage());
            }
        }
    }

    // ========== AuditStatsAction ==========

    public static class AuditStatsAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(AuditStatsAction.class);
        private final AuditService auditService;

        public AuditStatsAction(AuditService auditService) {
            this.auditService = auditService;
        }

        @Override
        public String getActionId() {
            return "audit.stats";
        }

        @Override
        public String getDescription() {
            return "获取审计统计信息，所有角色可访问";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("startTime", Map.of("type", "integer", "description", "开始时间戳，默认最近7天"));
            properties.put("endTime", Map.of("type", "integer", "description", "结束时间戳，默认当前时间"));
            schema.put("properties", properties);
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return null;
        }

        @Override
        public String getCategory() {
            return "audit";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[AuditStatsAction] 执行获取审计统计...");
            Map<String, Object> params = context.getParams();
            try {
                long endTime = params.containsKey("endTime") ?
                    ((Number) params.get("endTime")).longValue() : System.currentTimeMillis();
                long startTime = params.containsKey("startTime") ?
                    ((Number) params.get("startTime")).longValue() :
                    endTime - 7L * 24 * 60 * 60 * 1000;

                AuditStats stats = auditService.getStats(startTime, endTime);

                Map<String, Object> data = new LinkedHashMap<>();
                data.put("totalCount", stats.getTotalCount());
                data.put("successCount", stats.getSuccessCount());
                data.put("failureCount", stats.getFailureCount());
                data.put("successRate", stats.getSuccessRate());
                data.put("eventTypeCounts", stats.getEventTypeCounts());
                data.put("actionCounts", stats.getActionCounts());
                data.put("startTime", startTime);
                data.put("endTime", endTime);
                return ActionResult.success(data);
            } catch (Exception e) {
                log.error("[AuditStatsAction] 统计查询失败", e);
                return ActionResult.failure("统计查询失败: " + e.getMessage());
            }
        }
    }

    // ========== 内部辅助方法 ==========

    private static Map<String, Object> auditLogToMap(AuditLog auditLog) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("logId", auditLog.getLogId());
        map.put("userId", auditLog.getUserId());
        map.put("eventType", auditLog.getEventType());
        map.put("action", auditLog.getAction());
        map.put("target", auditLog.getTarget());
        map.put("result", auditLog.getResult());
        map.put("description", auditLog.getDescription());
        map.put("timestamp", auditLog.getTimestamp());
        map.put("severity", auditLog.getSeverity());
        return map;
    }
}
