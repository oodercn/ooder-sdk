package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * ★ S5（2026-10-10）：**摘要上报**请求 DTO —— 上下文摘要 + 任务执行摘要
 * （{@code POST /api/sc/node/report/summary}）。
 *
 * <p>契约 §3.1 ⑧ / §4.2 S5 / §5.2 C4：把节点的**上下文摘要**与**任务执行摘要**如期上报中心
 * （事实上报、第三方可核）。二者均为**自由对象**（{@code O}）/ 对象数组（{@code A<O>}），
 * 具体字段由上报方与消费方约定。</p>
 *
 * <p>必填：{@code nodeId}；{@code context}/{@code tasks} 至少给其一（全缺 ⇒ 无内容可报）。</p>
 */
public class ReportSummaryRequest {

    private static final int LEN_128 = 128;

    @JSONField(name = "nodeId")
    private String nodeId;
    /** 上下文摘要（自由对象）。 */
    @JSONField(name = "context")
    private Map<String, Object> context;
    /** 任务执行摘要列表（每项为自由对象，如进程实例/活动/结果摘要）。 */
    @JSONField(name = "tasks")
    private List<Map<String, Object>> tasks;

    public String getNodeId() {
        return nodeId;
    }

    public void setNodeId(String nodeId) {
        this.nodeId = nodeId;
    }

    public Map<String, Object> getContext() {
        return context;
    }

    public void setContext(Map<String, Object> context) {
        this.context = context;
    }

    public List<Map<String, Object>> getTasks() {
        return tasks;
    }

    public void setTasks(List<Map<String, Object>> tasks) {
        this.tasks = tasks;
    }

    /** D5：收全错误。 */
    public List<String> validate() {
        List<String> errs = new ArrayList<>();
        DtoValidators.required(errs, "nodeId", nodeId, LEN_128);
        if (context == null && (tasks == null || tasks.isEmpty())) {
            errs.add("context 与 tasks 至少给其一");
        }
        return errs;
    }
}
