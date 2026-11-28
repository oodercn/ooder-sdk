package net.ooder.bpm.metadata.enums.right;

import net.ooder.annotation.CTXContext;

public enum RightCtx implements CTXContext {

    CONTEXT_ACTIVITYINSTHISTORY("CONTEXT_ACTIVITYINSTHISTORY", "活动实例历史"),

    CONTEXT_CTXLIST("CONTEXT_CTXLIST", "CONTEXT_CTXLIST"),

    CONTEXT_CTX("CONTEXT_CTX", "CONTEXT_CTX"),

    CONTEXT_WAITPERFORMER("CONTEXT_WAITPERFORMER", "WAITPERFORMER"),

    CONTEXT_WAITREADER("CONTEXT_WAITREADER", "WAITREADER"),

    CONTEXT_READER("CONTEXT_READER", "READER"),

    CONTEXT_PERFORMER("CONTEXT_CONTEXT_PERFORMER", "PERFORMER"),

    CURRENT_ACTIVITYINST("CURRENT_ACTIVITYINST", "CURRENT_ACTIVITYINST"),

    CURRENT_PROCESSINST("CURRENT_PROCESSINST", "CURRENT_PROCESSINST"),

    EVENT("EVENT", "EVENT"),

    EVENTS("EVENTS", "EVENTS"),

    CURRENT_EVENT_TYPE("CURRENT_EVENT_TYPE", "CURRENT_EVENT_TYPE"),

    Http_RequestParams("Http_RequestParams", "RequestParams"),

    Http_RequestType("Http_RequestType", "Http_RequestType"),

    Http_Method("Http_Method", "Http_Method"),

    Http_ResponseType("Http_ResponseType", "Http_ResponseType"),

    Http_ResponseBody("Http_ResponseBody", "Http_ResponseBody"),

    SERVICE_URL("SERVICE_URL", "SERVICE_URL"),

    sensorieee("sensorieee", "sensorieee"),

    CURRENT_DEVICEIEEE("CURRENT_DEVICEIEEE", "CURRENT_DEVICEIEEE"),

    ENDPOINTID("ENDPOINTID", "ENDPOINTID"),

    ENDPOINTS("ENDPOINTS", "ENDPOINTS"),

    COMMANDS("COMMANDS", "COMMANDS"),

    SUSPENDORCOMBINE("SUSPENDORCOMBINE", "分裂或者合并"),

    COMBINABLEACTIVITYINSTS("COMBINABLEACTIVITYINSTS", "等待合并活动实列"),

    MODULE("MODULE", "当前模块"),

    COMBINE("COMBINE", "合并"),

    USERID("USERID", "当前用户ID"),

    USERS("USERS", "当前办理用户"),

    CONTEXT("CONTEXT", "CONTEXT"),

    PERFORMERS("PERFORMERS", "PERFORMERS"),

    ORGS("ORGS", "ORGS"),

    READERS("READERS", "READERS"),

    PERMISSION("PERMISSION", "PERMISSION"),

    PERFOMERTYPE("PERFOMERTYPE", "PERFOMERTYPE"),

    INSTANCE_CONDITION("INSTANCE_CONDITION", "CONDITION"),

    ACTIVITYINST_ID("ACTIVITYINST_ID", "ACTIVITYINST_ID"),

    PROCESSINST_ID("PROCESSINST_ID", "PROCESSINST_ID"),

    ACTIVITYINSTHISTORY_ID("ACTIVITYINSTHISTORY_ID", "ACTIVITYINSTHISTORY_ID"),

    PERFORMSEQUENCE("PERFORMSEQUENCE", "PERFORMSEQUENCE"),

    /** ★ ARCH-004: scene-engine ActivityType 跨层传递（TASK/LLM_AGENT/HUMAN/AGENT_EVENT/SUBPROCESS/CALL_ACTIVITY/START/END） */
    ACTIVITY_TYPE("ACTIVITY_TYPE", "scene-engine活动类型"),

    /** ★ ARCH-004: TASK 子模式（SKILLS/SCENE_GROUP/SERVICE/SCRIPT） */
    TASK_MODE("TASK_MODE", "TASK子模式"),

    /** ★ ARCH-004: LLM_AGENT 子模式（SINGLE/HARNESS/PROGRESSIVE） */
    LLM_MODE("LLM_MODE", "LLM_AGENT子模式"),

    /** ★ ARCH-004: HUMAN 子模式（CONFIRM/FORM/APPROVAL/DELEGATE） */
    HUMAN_MODE("HUMAN_MODE", "HUMAN子模式"),

    /** ★ P1-3: 系统级认证令牌（system+token 认证模式）
     * <p>用于 Studio → AIServer 之间的服务级调用认证，避免依赖交互式用户登录。
     * 由 ProcessDefProxyController.buildContext 注入，经 ESB 透传至 aiserver 端鉴权。</p>
     */
    TOKEN("TOKEN", "系统认证令牌"),

    /** ★ P1-3: 系统标识（标识发起方为系统级服务调用，而非具体用户）
     * <p>值通常为 "studio" / "aiserver" / "scene-engine" 等，用于审计与权限分级。</p>
     */
    SYSTEM("SYSTEM", "系统标识"),

    /** ★ BPM Ctx 标准化: 操作者ID（Human操作为userId，TASK/LLM操作为所属用户ID） */
    OPERATOR_ID("OPERATOR_ID", "操作者ID"),

    /** ★ BPM Ctx 标准化: Agent ID（TASK/LLM操作时标识执行Agent） */
    AGENT_ID("AGENT_ID", "Agent ID"),

    /** ★ P2(2026-09-13): 多用户聚合域（List&lt;String&gt;）— ALLWORK 活动面按 PERSON_ID IN(USERIDS) 聚合。
     * <p>供系统级待办扫描等管理聚合场景使用：远端 CONDITION_ALLWORK 语义 = RT_ACTIVITY_PERSON.PERSON_ID
     * = ctx 用户（单用户），system 上下文只能看到 RT 行含 system 的实例；performerList 指定的真实
     * 办理人（如 cf-sun005）的活动实例对扫描不可见 → 待办永不生成。注入 USERIDS 后远端按名单聚合查询。</p>
     */
    USERIDS("USERIDS", "多用户聚合域");


    private String type;

    private String name;

    public String getType() {
        return type;
    }

    public String getName() {
        return name;
    }

    RightCtx(String type, String name) {
        this.type = type;
        this.name = name;

    }

    @Override
    public String toString() {
        return type;
    }

    public static RightCtx fromType(String typeName) {
        for (RightCtx type : RightCtx.values()) {
            if (type.getType().equals(typeName)) {
                return type;
            }
        }
        return null;
    }

}
