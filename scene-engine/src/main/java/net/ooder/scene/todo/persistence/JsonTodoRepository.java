package net.ooder.scene.todo.persistence;

import net.ooder.scene.todo.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * JSON 文件存储的 Todo Repository 实现
 *
 * @author SE Team
 * @version 2.3.1
 * @since 2.3.1
 */
public class JsonTodoRepository implements TodoRepository {

    private static final String TYPE = "json";

    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(JsonTodoRepository.class);

    /** 触发「建议归档」告警的文件数阈值 */
    private static final int BLOAT_WARN_FILES = 5000;

    private final Path storagePath;
    private final Map<String, TodoDTO> todoCache = new ConcurrentHashMap<>();

    /** 加载成功/失败计数（可观测性：原实现静默吞错，无法判断缓存实际装载量） */
    private final java.util.concurrent.atomic.AtomicInteger loadOk =
            new java.util.concurrent.atomic.AtomicInteger();
    private final java.util.concurrent.atomic.AtomicInteger loadFailed =
            new java.util.concurrent.atomic.AtomicInteger();

    public JsonTodoRepository(String basePath) {
        this.storagePath = Paths.get(basePath, "todos");
    }

    @Override
    public void initialize() {
        try {
            Files.createDirectories(storagePath);
            loadAllTodos();
        } catch (IOException e) {
            throw new RuntimeException("Failed to initialize TodoRepository", e);
        }
    }

    @Override
    public void close() {
        todoCache.clear();
    }

    @Override
    public String getStorageType() {
        return TYPE;
    }

    /**
     * 启动期全量加载。
     *
     * <p><b>★ 2026-09-19 启动阻塞修复</b>：原实现为
     * {@code Files.walk(...).forEach(this::loadTodoFromFile)} —— **串行**逐文件
     * {@code Files.readString} + JSON 解析。实测本机 {@code ~/.ooder/data/todos/todos} 存在
     * **20879 个文件**（历史上还归档过 6.5 万个），主线程串行啃完耗时 **5~7 分钟**，
     * {@code jstack} 稳定落在 {@link #loadTodoFromFile}（I/O + 杀软扫描），
     * 直接表现为「应用启动卡在 JPA 之后、端口长时间不监听」。</p>
     *
     * <p><b>并行化安全性论证</b>（已逐项核对）：
     * <ul>
     *   <li>{@code parseJsonToMap} / {@code parseTodoFromJson} 为**纯局部实现**（仅用局部变量，无 static 可变状态）；</li>
     *   <li>写入目标是 {@link ConcurrentHashMap}（{@code todoCache}）；</li>
     *   <li>每个文件独立读取（{@code Files.readString} 无共享缓冲）。</li>
     * </ul>
     * 故并行加载与串行加载**结果集完全一致**，仅缩短墙钟时间（纯 I/O-bound）。</p>
     *
     * <p>可观测性：原实现无任何日志，站内无法判断"到底载了多少、花了多久"。
     * 现输出 {@code files/loaded/threads/elapsed}，并在文件数过大时 WARN 建议归档。</p>
     */
    private void loadAllTodos() throws IOException {
        if (!Files.exists(storagePath)) {
            return;
        }

        long t0 = System.currentTimeMillis();
        List<Path> files;
        // ★ 用 try-with-resources 关闭目录流（原实现未关闭 Files.walk 的句柄）
        try (java.util.stream.Stream<Path> walk = Files.walk(storagePath)) {
            files = walk.filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".json"))
                    .collect(Collectors.toList());
        }
        if (files.isEmpty()) {
            log.info("[TodoRepo] 待办目录为空，无需加载: {}", storagePath);
            return;
        }

        int threads = Math.max(4, Math.min(32,
                Runtime.getRuntime().availableProcessors() * 4));
        java.util.concurrent.ForkJoinPool pool = new java.util.concurrent.ForkJoinPool(threads);
        try {
            pool.submit(() -> files.parallelStream().forEach(this::loadTodoFromFile)).get();
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            log.warn("[TodoRepo] 待办加载被中断(已加载 {} 条)", todoCache.size());
        } catch (Exception e) {
            log.warn("[TodoRepo] 待办并行加载异常(已加载 {} 条): {}", todoCache.size(), e.getMessage());
        } finally {
            pool.shutdown();
        }

        long ms = System.currentTimeMillis() - t0;
        log.info("[TodoRepo] 待办加载完成: files={}, loaded={}, failed={}, threads={}, elapsed={}ms",
                files.size(), todoCache.size(), loadFailed.get(), threads, ms);
        if (files.size() > BLOAT_WARN_FILES) {
            log.warn("[TodoRepo] ★ 待办文件数偏大({})，会拖慢启动与内存占用："
                    + "建议归档终态且超保留期的 todo（本机历史归档量已达 6.5 万）。dir={}",
                    files.size(), storagePath);
        }
    }

    private void loadTodoFromFile(Path path) {
        try {
            String content = Files.readString(path);
            TodoDTO todo = parseTodoFromJson(content);
            if (todo != null && todo.getId() != null) {
                todoCache.put(todo.getId(), todo);
                loadOk.incrementAndGet();
            } else {
                /* ★ 2026-09-19：原实现静默丢弃（空的 IOException catch 分支）—— 实测
                   「files=21381, loaded=0」却**无任何日志**，故障完全不可观测。
                   现按文件记失败计数并抽样留痕（最多 5 条，避免刷屏）。 */
                int n = loadFailed.incrementAndGet();
                if (n <= 5) {
                    log.warn("[TodoRepo] 解析未产出有效待办(累计跳过 {} 个): file={}, len={}",
                            n, path.getFileName(), content.length());
                }
            }
        } catch (IOException e) {
            int n = loadFailed.incrementAndGet();
            if (n <= 5) {
                log.warn("[TodoRepo] 读取失败(累计跳过 {} 个): file={}, err={}",
                        n, path.getFileName(), e.getMessage());
            }
        }
    }

    private TodoDTO parseTodoFromJson(String json) {
        try {
            Map<String, Object> map = parseJsonToMap(json);
            if (map == null) {
                return null;
            }

            TodoDTO dto = new TodoDTO();
            dto.setId((String) map.get("id"));
            dto.setType(TodoType.fromCode((String) map.get("type")));
            dto.setTitle((String) map.get("title"));
            dto.setDescription((String) map.get("description"));
            dto.setStatus(TodoStatus.fromCode((String) map.get("status")));
            dto.setPriority((String) map.get("priority"));
            dto.setSceneGroupId((String) map.get("sceneGroupId"));
            dto.setSceneGroupName((String) map.get("sceneGroupName"));
            dto.setFromUserId((String) map.get("fromUserId"));
            dto.setFromUserName((String) map.get("fromUserName"));
            dto.setToUserId((String) map.get("toUserId"));
            dto.setToUserName((String) map.get("toUserName"));
            dto.setRole((String) map.get("role"));
            dto.setInstallId((String) map.get("installId"));
            dto.setCapabilityId((String) map.get("capabilityId"));
            dto.setActionType((String) map.get("actionType"));

            if (map.get("deadline") != null) {
                dto.setDeadline(((Number) map.get("deadline")).longValue());
            }
            if (map.get("createTime") != null) {
                dto.setCreateTime(((Number) map.get("createTime")).longValue());
            }
            if (map.get("completedTime") != null) {
                dto.setCompletedTime(((Number) map.get("completedTime")).longValue());
            }

            dto.setCompletedBy((String) map.get("completedBy"));
            dto.setErrorMessage((String) map.get("errorMessage"));

            /* ★ 2026-09-19 关键修复：原为**盲转换** `(Map) map.get("extra")` —— 而手写解析器把
               `"extra":{}` 存成 **String "{}"** ⇒ 每读一个文件必抛 ClassCastException
               ⇒ 被外层 catch 吞掉、整条记录返回 null ⇒ **重启后 todoCache 恒为空**
               （实测 files=22050 / loaded=0 / failed=22050），
               进而使 BPM 待办去重索引失效、每轮重启后**重复创建**待办（文件数滚雪球）。
               改为防御式取值：非 Map 就跳过该字段，绝不让单个字段毁掉整条记录。 */
            Object extraRaw = map.get("extra");
            if (extraRaw instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> extra = (Map<String, Object>) extraRaw;
                dto.setExtra(extra);
            } else if (extraRaw instanceof String && !((String) extraRaw).isEmpty()) {
                // ★ 2026-11-05：新版把 extra 存成 JSON 字符串；解析失败按空处理，绝不丢整条记录
                Map<String, Object> extra = parseMapJson((String) extraRaw);
                if (extra != null) {
                    dto.setExtra(extra);
                }
            }
            Object metricsRaw = map.get("metrics");
            if (metricsRaw instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> metrics = (Map<String, Object>) metricsRaw;
                dto.setMetrics(metrics);
            } else if (metricsRaw instanceof String && !((String) metricsRaw).isEmpty()) {
                Map<String, Object> metrics = parseMapJson((String) metricsRaw);
                if (metrics != null) {
                    dto.setMetrics(metrics);
                }
            }

            // BPM关联字段
            dto.setProcessInstId((String) map.get("processInstId"));
            dto.setActivityInstId((String) map.get("activityInstId"));
            dto.setActivityDefId((String) map.get("activityDefId"));
            dto.setProcessDefId((String) map.get("processDefId"));
            dto.setPlanId((String) map.get("planId"));
            dto.setExecutionId((String) map.get("executionId"));
            String taskSourceStr = (String) map.get("taskSource");
            if (taskSourceStr != null) {
                try { dto.setTaskSource(TaskSource.valueOf(taskSourceStr)); } catch (Exception ignored) {}
            }
            String subStatusStr = (String) map.get("subStatus");
            if (subStatusStr != null) {
                try { dto.setSubStatus(TodoSubStatus.valueOf(subStatusStr)); } catch (Exception ignored) {}
            }

            // 统一分配字段
            String candidateUsersStr = (String) map.get("candidateUsers");
            if (candidateUsersStr != null && !candidateUsersStr.isEmpty()) {
                dto.setCandidateUsers(Arrays.asList(candidateUsersStr.split("\\|")));
            }
            String candidateGroupsStr = (String) map.get("candidateGroups");
            if (candidateGroupsStr != null && !candidateGroupsStr.isEmpty()) {
                dto.setCandidateGroups(Arrays.asList(candidateGroupsStr.split("\\|")));
            }
            dto.setClaimMode((String) map.get("claimMode"));
            dto.setDelegatedFrom((String) map.get("delegatedFrom"));

            // 统一状态字段
            Object canTakeBackVal = map.get("canTakeBack");
            if (canTakeBackVal instanceof Boolean) {
                dto.setCanTakeBack((Boolean) canTakeBackVal);
            } else if (canTakeBackVal != null) {
                dto.setCanTakeBack(Boolean.parseBoolean(canTakeBackVal.toString()));
            }
            Object progressVal = map.get("progress");
            if (progressVal instanceof Number) {
                dto.setProgress(((Number) progressVal).doubleValue());
            }
            Object retryCountVal = map.get("retryCount");
            if (retryCountVal instanceof Number) {
                dto.setRetryCount(((Number) retryCountVal).intValue());
            }
            Object startedTimeVal = map.get("startedTime");
            if (startedTimeVal instanceof Number) {
                dto.setStartedTime(((Number) startedTimeVal).longValue());
            }
            Object suspendedTimeVal = map.get("suspendedTime");
            if (suspendedTimeVal instanceof Number) {
                dto.setSuspendedTime(((Number) suspendedTimeVal).longValue());
            }
            Object alertedTimeVal = map.get("alertedTime");
            if (alertedTimeVal instanceof Number) {
                dto.setAlertedTime(((Number) alertedTimeVal).longValue());
            }

            return dto;
        } catch (Exception e) {
            return null;
        }
    }

    private Map<String, Object> parseJsonToMap(String json) {
        Map<String, Object> result = new HashMap<>();
        if (json == null || json.isEmpty()) {
            return result;
        }

        /* ★ 2026-11-05：先用 fastjson2 整体解析。
           根因：extra/metrics 现在是「JSON 字符串」，内含逗号与转义引号；本类原手写切分
         `split(",(?=...")` 会把转义引号当分隔符 ⇒ extra 字段错位/丢失（实测重启后 extra={}）。
           整体解析成功后直接返回；失败再走原有手写解析（兼容历史上的畸形文件）。 */
        try {
            String trimmed = json.trim();
            if (trimmed.startsWith("{")) {
                Map<String, Object> parsed =
                        (Map<String, Object>) com.alibaba.fastjson2.JSON.parseObject(trimmed, Map.class);
                if (parsed != null && parsed.get("id") != null) {
                    return parsed;
                }
            }
        } catch (Throwable ignore) {
            // 继续走手写解析
        }

        json = json.trim();
        if (!json.startsWith("{") || !json.endsWith("}")) {
            return result;
        }

        json = json.substring(1, json.length() - 1);
        String[] pairs = json.split(",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)");

        for (String pair : pairs) {
            int colonIndex = pair.indexOf(':');
            if (colonIndex > 0) {
                String key = pair.substring(0, colonIndex).trim().replace("\"", "");
                String value = pair.substring(colonIndex + 1).trim();

                if (value.startsWith("\"") && value.endsWith("\"")) {
                    result.put(key, value.substring(1, value.length() - 1));
                } else if ("null".equals(value)) {
                    result.put(key, null);
                } else if ("true".equals(value)) {
                    result.put(key, true);
                } else if ("false".equals(value)) {
                    result.put(key, false);
                } else if ("{}".equals(value)) {
                    /* ★ 2026-09-19：空对象必须还原为 **Map**（原实现落到下面的 String 分支 ⇒
                       读取 `"extra":{}` 时 `(Map)` 强转抛 ClassCastException，导致所有 todo 反序列化失败）。 */
                    result.put(key, new HashMap<String, Object>());
                } else if ("[]".equals(value)) {
                    /* ★ 2026-09-19：空数组还原为 **List**（同上，避免后续 List 强转失败）。 */
                    result.put(key, new ArrayList<>());
                } else {
                    try {
                        if (value.contains(".")) {
                            result.put(key, Double.parseDouble(value));
                        } else {
                            result.put(key, Long.parseLong(value));
                        }
                    } catch (NumberFormatException e) {
                        result.put(key, value);
                    }
                }
            }
        }

        return result;
    }

    /** ★ 2026-11-05：Map → JSON 字符串（extra/metrics 落盘用）；失败返回 {}，绝不阻断保存。 */
    private String mapToJson(Map<String, Object> map) {
        if (map == null || map.isEmpty()) {
            return "{}";
        }
        try {
            return com.alibaba.fastjson2.JSON.toJSONString(map);
        } catch (Exception e) {
            log.warn("[TodoRepo] extra/metrics 序列化失败(按空处理): {}", e.getMessage());
            return "{}";
        }
    }

    /** ★ 2026-11-05：JSON 字符串 → Map（读取 extra/metrics）；失败返回 null，按空处理。 */
    @SuppressWarnings("unchecked")
    private Map<String, Object> parseMapJson(String json) {
        if (json == null || json.isEmpty()) {
            return null;
        }
        try {
            return (Map<String, Object>) com.alibaba.fastjson2.JSON.parseObject(json, Map.class);
        } catch (Exception e) {
            log.warn("[TodoRepo] extra/metrics 反序列化失败(按空处理): {}", e.getMessage());
            return null;
        }
    }

    private String todoToJson(TodoDTO todo) {
        StringBuilder sb = new StringBuilder();
        sb.append("{");
        sb.append("\"id\":\"").append(escapeJson(todo.getId())).append("\",");
        sb.append("\"type\":\"").append(todo.getType() != null ? todo.getType().getCode() : "").append("\",");
        sb.append("\"title\":\"").append(escapeJson(todo.getTitle())).append("\",");
        sb.append("\"description\":\"").append(escapeJson(todo.getDescription())).append("\",");
        sb.append("\"status\":\"").append(todo.getStatus() != null ? todo.getStatus().getCode() : "").append("\",");
        sb.append("\"priority\":\"").append(escapeJson(todo.getPriority())).append("\",");
        sb.append("\"sceneGroupId\":\"").append(escapeJson(todo.getSceneGroupId())).append("\",");
        sb.append("\"sceneGroupName\":\"").append(escapeJson(todo.getSceneGroupName())).append("\",");
        sb.append("\"fromUserId\":\"").append(escapeJson(todo.getFromUserId())).append("\",");
        sb.append("\"fromUserName\":\"").append(escapeJson(todo.getFromUserName())).append("\",");
        sb.append("\"toUserId\":\"").append(escapeJson(todo.getToUserId())).append("\",");
        sb.append("\"toUserName\":\"").append(escapeJson(todo.getToUserName())).append("\",");
        sb.append("\"role\":\"").append(escapeJson(todo.getRole())).append("\",");
        sb.append("\"installId\":\"").append(escapeJson(todo.getInstallId())).append("\",");
        sb.append("\"capabilityId\":\"").append(escapeJson(todo.getCapabilityId())).append("\",");
        sb.append("\"actionType\":\"").append(escapeJson(todo.getActionType())).append("\",");
        sb.append("\"deadline\":").append(todo.getDeadline() != null ? todo.getDeadline() : "null").append(",");
        sb.append("\"createTime\":").append(todo.getCreateTime() != null ? todo.getCreateTime() : "null").append(",");
        sb.append("\"completedTime\":").append(todo.getCompletedTime() != null ? todo.getCompletedTime() : "null").append(",");
        sb.append("\"completedBy\":\"").append(escapeJson(todo.getCompletedBy())).append("\",");
        sb.append("\"errorMessage\":\"").append(escapeJson(todo.getErrorMessage())).append("\",");
        /* ★ 2026-11-05（P1，与 B08 取数口径冲突）：原实现把 extra/metrics 硬编码成 {}，
           ⇒ 审批意见/驳回原因（addExtra）只在内存里，重启即失。
           改为「JSON 字符串」字段：仍沿用本类手写解析器（不破坏顶层键值切分），
           读取侧再按 JSON 解析回 Map；旧文件 `"extra":{}` 走原有 Map 分支，向后兼容。 */
        sb.append("\"extra\":\"").append(escapeJson(mapToJson(todo.getExtra()))).append("\",");
        // BPM关联字段
        sb.append("\"processInstId\":\"").append(escapeJson(todo.getProcessInstId())).append("\",");
        sb.append("\"activityInstId\":\"").append(escapeJson(todo.getActivityInstId())).append("\",");
        sb.append("\"activityDefId\":\"").append(escapeJson(todo.getActivityDefId())).append("\",");
        sb.append("\"processDefId\":\"").append(escapeJson(todo.getProcessDefId())).append("\",");
        sb.append("\"planId\":\"").append(escapeJson(todo.getPlanId())).append("\",");
        sb.append("\"executionId\":\"").append(escapeJson(todo.getExecutionId())).append("\",");
        sb.append("\"taskSource\":").append(todo.getTaskSource() != null ? "\"" + todo.getTaskSource().name() + "\"" : "null").append(",");
        sb.append("\"subStatus\":").append(todo.getSubStatus() != null ? "\"" + todo.getSubStatus().name() + "\"" : "null").append(",");
        // 统一分配字段
        sb.append("\"candidateUsers\":\"").append(todo.getCandidateUsers() != null ? escapeJson(String.join("|", todo.getCandidateUsers())) : "").append("\",");
        sb.append("\"candidateGroups\":\"").append(todo.getCandidateGroups() != null ? escapeJson(String.join("|", todo.getCandidateGroups())) : "").append("\",");
        sb.append("\"claimMode\":\"").append(escapeJson(todo.getClaimMode())).append("\",");
        sb.append("\"delegatedFrom\":\"").append(escapeJson(todo.getDelegatedFrom())).append("\",");
        // 统一状态字段
        sb.append("\"canTakeBack\":").append(todo.isCanTakeBack()).append(",");
        sb.append("\"progress\":").append(todo.getProgress() != null ? todo.getProgress() : "null").append(",");
        sb.append("\"retryCount\":").append(todo.getRetryCount() != null ? todo.getRetryCount() : "null").append(",");
        sb.append("\"metrics\":\"").append(escapeJson(mapToJson(todo.getMetrics()))).append("\",");
        sb.append("\"startedTime\":").append(todo.getStartedTime() != null ? todo.getStartedTime() : "null").append(",");
        sb.append("\"suspendedTime\":").append(todo.getSuspendedTime() != null ? todo.getSuspendedTime() : "null").append(",");
        sb.append("\"alertedTime\":").append(todo.getAlertedTime() != null ? todo.getAlertedTime() : "null");
        sb.append("}");
        return sb.toString();
    }

    private String escapeJson(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }

    private void saveTodoToFile(TodoDTO todo) {
        try {
            String userId = todo.getToUserId();
            if (userId == null) {
                userId = "unknown";
            }

            Path userDir = storagePath.resolve(userId);
            Files.createDirectories(userDir);

            Path filePath = userDir.resolve(todo.getId() + ".json");
            String json = todoToJson(todo);
            Files.writeString(filePath, json);
        } catch (IOException e) {
            // ignore
        }
    }

    private void deleteTodoFile(TodoDTO todo) {
        try {
            String userId = todo.getToUserId();
            if (userId == null) {
                userId = "unknown";
            }

            Path filePath = storagePath.resolve(userId).resolve(todo.getId() + ".json");
            Files.deleteIfExists(filePath);
        } catch (IOException e) {
            // ignore
        }
    }

    @Override
    public void save(TodoDTO todo) {
        todoCache.put(todo.getId(), todo);
        saveTodoToFile(todo);
    }

    @Override
    public void saveAll(List<TodoDTO> todos) {
        for (TodoDTO todo : todos) {
            save(todo);
        }
    }

    @Override
    public TodoDTO findById(String todoId) {
        return todoCache.get(todoId);
    }

    @Override
    public List<TodoDTO> findByToUserId(String userId) {
        return todoCache.values().stream()
                .filter(t -> userId.equals(t.getToUserId()))
                .collect(Collectors.toList());
    }

    @Override
    public List<TodoDTO> findByToUserIdAndStatus(String userId, TodoStatus status) {
        return todoCache.values().stream()
                .filter(t -> userId.equals(t.getToUserId()))
                .filter(t -> status == t.getStatus())
                .collect(Collectors.toList());
    }

    @Override
    public List<TodoDTO> findBySceneGroupId(String sceneGroupId) {
        return todoCache.values().stream()
                .filter(t -> sceneGroupId.equals(t.getSceneGroupId()))
                .collect(Collectors.toList());
    }

    @Override
    public List<TodoDTO> findAll() {
        return new ArrayList<>(todoCache.values());
    }

    @Override
    public void deleteById(String todoId) {
        TodoDTO todo = todoCache.remove(todoId);
        if (todo != null) {
            deleteTodoFile(todo);
        }
    }

    @Override
    public void deleteAll(List<String> todoIds) {
        for (String todoId : todoIds) {
            deleteById(todoId);
        }
    }

    @Override
    public long count() {
        return todoCache.size();
    }

    @Override
    public long countByToUserIdAndStatus(String userId, TodoStatus status) {
        return todoCache.values().stream()
                .filter(t -> userId.equals(t.getToUserId()))
                .filter(t -> status == t.getStatus())
                .count();
    }

    @Override
    public Map<String, Integer> countByType(String userId) {
        Map<String, Integer> counts = new HashMap<>();

        todoCache.values().stream()
                .filter(t -> userId.equals(t.getToUserId()))
                .filter(t -> t.getStatus() == TodoStatus.CREATED)
                .forEach(t -> {
                    String type = t.getType() != null ? t.getType().getCode() : "unknown";
                    counts.merge(type, 1, Integer::sum);
                });

        return counts;
    }
}
