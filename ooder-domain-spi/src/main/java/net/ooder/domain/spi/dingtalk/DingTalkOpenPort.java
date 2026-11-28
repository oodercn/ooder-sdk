package net.ooder.domain.spi.dingtalk;

import java.util.List;
import java.util.Map;

/**
 * ★ 2026-10-30（finance 内核解耦 P1）：**钉钉开放平台客户端端口（SPI）**。
 *
 * <h3>为什么需要它</h3>
 * <p>{@code ooder-biz-finance} 的报销/开票/集成查询等模块原先直接依赖内核类
 * {@code net.ooder.studio.chat.dingtalk.openapi.DingTalkOpenClient}（A 基线），
 * 形成「业务包 → 内核包」反向依赖，业务包无法脱离内核独立装配。本端口把业务侧真正
 * 用到的钉钉能力收窄成一条**零依赖契约**（仅 JDK 类型），实现对内核透明。</p>
 *
 * <h3>口径</h3>
 * <ul>
 *   <li><b>可缺失</b>：未装配内核时取不到实现，调用方按"能力缺席"降级（判空即可）；</li>
 *   <li><b>非致命</b>：实现方自身吞掉异常，读取类失败返回 {@code null}/空集合；</li>
 *   <li><b>类型中性</b>：原返回 {@code com.alibaba.fastjson2.JSONObject} 的方法统一改为
 *       {@code Map<String, Object>}（JSONObject 本身即 Map，适配器无需拷贝）；</li>
 *   <li><b>方法名口径</b>：尽量与原客户端一致，减少调用侧改动。</li>
 * </ul>
 *
 * <p>实现方：内核侧 {@code net.ooder.studio.chat.dingtalk.openapi.DingTalkOpenPortAdapter}
 * （委托原 {@code DingTalkOpenClient}）。</p>
 *
 * @author OODER Team
 * @since 2026-10-30（finance 内核解耦 P1）
 */
public interface DingTalkOpenPort {

    /** 是否 mock 模式（未接真实钉钉）。 */
    boolean isMock();

    /** appKey 是否已配置。 */
    boolean appKeyConfigured();

    /** processCode 是否已配置。 */
    boolean processCodeConfigured();

    /** 默认审批流唯一码（未配置返回空串）。 */
    String getProcessCode();

    /** 通讯录根部门 ID（默认 1）。 */
    long getRootDeptId();

    /** 重放运行时配置（配置管理保存后调用；空值不覆盖）。 */
    void refreshRuntimeConfig();

    /** 连接测试：真实走鉴权链，返回 {@code {success, mock, message}}。 */
    Map<String, Object> testConnection();

    // ==================== OA 审批 ====================

    /**
     * 拉审批实例 ID 列表（分页由实现方内部完成）。
     *
     * @param processCode 审批流唯一码
     * @param startMs     开始时间（毫秒）
     * @param endMs       结束时间（毫秒）
     * @param statuses    状态过滤（{@code null}=全部）
     */
    List<String> listInstanceIds(String processCode, long startMs, long endMs, List<String> statuses);

    /** 审批实例详情（{@code result} 对象）；不存在/失败返回 {@code null}。 */
    Map<String, Object> getInstanceDetail(String processInstanceId);

    /** 表单 schema 组件清单（{@code {name, componentType}} 列表）。 */
    List<Map<String, String>> getFormSchema(String processCode);

    // ==================== 通讯录 ====================

    /** 用户详情（原始响应对象）；失败返回 {@code null}。 */
    Map<String, Object> getUserDetailByUserId(String userId);

    /** 按 unionId 查用户；失败返回 {@code null}。 */
    Map<String, Object> getUserIdByUnionId(String unionId);

    /** userId → unionId（未开通/失败返回 {@code null}）。 */
    String getUnionIdByUserId(String userId);

    /** 部门成员分页；失败返回 {@code null}。 */
    Map<String, Object> listDepartmentUsers(long deptId, long cursor, int size);

    /** 部门详情；失败返回 {@code null}。 */
    Map<String, Object> getDepartmentDetail(long deptId);

    /** 子部门列表；失败返回 {@code null}。 */
    Map<String, Object> listSubDepartments(long deptId);

    /** 角色组列表；失败返回 {@code null}。 */
    Map<String, Object> listRoleGroups();

    // ==================== 工作通知 / 待办 ====================

    /** 企业工作通知；返回 {@code {success, resp, ...}}。 */
    Map<String, Object> sendWorkNotice(String agentId, List<String> userIds, String title, String markdownText);

    /**
     * 创建待办。
     *
     * @param unionId 执行者 unionId
     * @param body    {@code {sourceId, subject, creatorId, description, dueTime, executorIds[], detailUrl, ...}}
     * @return {@code {success, id, error?}}
     */
    Map<String, Object> createTodo(String unionId, Map<String, Object> body);

    /** 置为已办。 */
    boolean completeTodo(String unionId, String taskId);

    /** 删除待办。 */
    boolean deleteTodo(String unionId, String taskId);
}
