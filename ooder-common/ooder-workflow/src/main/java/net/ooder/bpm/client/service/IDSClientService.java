package net.ooder.bpm.client.service;

import net.ooder.annotation.MethodChinaName;
import net.ooder.bpm.client.*;
import net.ooder.common.ReturnType;
import net.ooder.config.ResultModel;

/**
 * 流程服务入口（IDS）。
 *
 * <p>★ 2026-11-11（BPM 拆分收口）：<b>本接口禁止声明 {@code @EsbBeanAnnotation}</b>。
 * ESB 的 Server 型代理由 {@code RemoteFunction}/{@code RemoteClientFunction} 用 javassist
 * {@code ct.getInterfaces()[0]} 决定代理接口 —— 接口本身没有父接口，注册它会在
 * 运行时抛 {@code ArrayIndexOutOfBoundsException: Index 0 out of bounds for length 0}；
 * 并且它与实现门面 {@code IDSClientServiceAPI} 共用同一 id，会形成"同 id 双声明"。</p>
 *
 * <p>正确口径：服务端注册 {@code IDSClientServiceImpl}（Action），客户端注册
 * {@code IDSClientServiceAPI}（Server + tokenType=user + @RequestMapping 路由元数据）。</p>
 */
public interface IDSClientService {


    /**
     * 按照活动实例的ID取得活动实例对象
     *
     * @param activityInstID 活动实例ID
     * @return 指定活动实例ID的ActivityInst对象
     */
    @MethodChinaName(cname = "按照活动实例的ID取得活动实例对象", returnStr = "getActivityInst($R('activityInstId'))")
    public ResultModel<ActivityInst> getActivityInst(String activityInstID);


    /**
     * 获得指定流程定义ID的流程定义
     *
     * @param processDefID 流程定义ID
     * @return 流程定义
     */
    @MethodChinaName(cname = "获得指定流程定义ID的流程定义", returnStr = "getProcessDef($R('processDefId'))")
    public ResultModel<ProcessDef> getProcessDef(String processDefID);


    /**
     * 获得指定活动定义ID的活动定义
     *
     * @param activityDefID 活动定义ID
     * @return 活动定义
     */
    @MethodChinaName(cname = "获得指定活动定义ID的活动定义", returnStr = "getActivityDef($R('activityDefId'))")
    public ResultModel<ActivityDef> getActivityDef(String activityDefID);

    /**
     * 获得指定路由定义ID的路由定义
     *
     * @param routeDefId 路由定义ID
     * @return 路由定义
     */
    @MethodChinaName(cname = "获得指定路由定义ID的路由定义", returnStr = "getRouteDef($R('routeDefId'))")
    public ResultModel<RouteDef> getRouteDef(String routeDefId);

    /**
     * 开始一个流程
     *
     * @param processDefId    要创建的流程定义ID
     * @param processInstName 流程实例名称
     * @return 创建的流程实例
     */
    @MethodChinaName(cname = "开始一个流程", returnStr = "newProcess($R('processDefId'),$R('processInstName'),$R('urgency'),$R('initType'),$CTX)", display = false)
    public ResultModel<ActivityInst> newProcess(String processDefId, String processInstName);

    /**
     * ★ U4/R-G(2026-09-07 三版/CCE 修复): 开始一个流程（JSON 字符串携带权限上下文）。
     *
     * <p><b>修正(2026-09-07 三版)</b>：原 <code>Map&lt;RightCtx,Object&gt; ctx</code> 方法参数
     * 在 Spring MVC 被绑成<b>空 BindingAwareModelMap</b>（裸 Map 非简单类型 → ModelAttribute 绑定），
     * 内容恒空（"ESB Map ctx 不可靠"实证根因）；且框架对 String 键 typed map 插入 RightCtx 枚举键
     * 抛 <code>ClassCastException</code>。现改经<b>显式 String ctxJson</b>（ESB 客户端本就按
     * JSON 字符串发送 Map 参数，wire 格式不变），服务端 JSON.parseObject 还原后由引擎 fillInUserID
     * 归一化 RightCtx 键。ctx 中 USERID 作为发起人透传 → RT_ACTIVITY_PERSON 写 SPONSOR/PERFORMER=发起人；
     * SYSTEM/TOKEN 供 R5 主体鉴权（BpmSystemSecurity.verify）。新调用方建议直接用
     * {@link #newProcess(String, String, String)} 显式发起人重载。</p>
     *
     * @param processDefId    要创建的流程定义ID
     * @param processInstName 流程实例名称
     * @param ctx             ctx JSON 字符串（键=RightCtx.type，如 {"USERID":"...","SYSTEM":"studio","TOKEN":"..."}）
     * @return 创建的流程实例
     */
    @MethodChinaName(cname = "开始一个流程(带ctx)", returnStr = "newProcessWithCtx($R('processDefId'),$R('processInstName'),$R('ctx'))", display = false)
    public ResultModel<ActivityInst> newProcessWithCtx(String processDefId, String processInstName, String ctx);

    /**
     * ★ U4/R-G(2026-09-07) 空洞修复: 开始一个流程（显式发起人）。
     *
     * <p><b>修正(2026-09-07 二版)</b>：发起人改经<b>显式 String 参数</b>传递——审计实证
     * ESB 传输对 <code>Map&lt;RightCtx,Object&gt; ctx</code> 方法参数<b>不可靠</b>（本地引擎实测
     * SPONSOR 仍落 JDS 会话用户 org_admin，而非 ctx.USERID，与历史"ESB 参数不可靠"注释吻合）。
     * String 参数经 ESB 可靠到达，引擎侧本地组装 ctx（USERID=startUserId）→ RT_ACTIVITY_PERSON
     * 写 SPONSOR/PERFORMER=发起人，修复"我的工作"(MYWORK/ALLWORK)空洞。</p>
     *
     * @param processDefId    要创建的流程定义ID
     * @param processInstName 流程实例名称
     * @param startUserId     发起人（空=引擎兜底 JDS 会话用户）
     * @return 创建的流程实例
     */
    @MethodChinaName(cname = "开始一个流程(带发起人)", returnStr = "newProcessWithUser($R('processDefId'),$R('processInstName'),$R('startUserId'))", display = false)
    public ResultModel<ActivityInst> newProcessWithUser(String processDefId, String processInstName, String startUserId);


    /**
     * 更新流程实例名称（公文标题）
     *
     * @param name 新名称，长度在100字节以内
     * @return 结果标识
     */
    @MethodChinaName(cname = "更新流程实例名称（公文标题）", returnStr = "updateProcessInstName($R('processInstId'),$R('newProcessInstName'))")
    public ResultModel<ReturnType> updateProcessInstName(String processInstId, String name);

    /**
     * 获得指定流程版本定义ID的流程版本定义
     *
     * @param processDefVersionID 流程定义ID
     * @return 流程定义
     */
    @MethodChinaName(cname = "获得指定流程版本定义ID的流程版本定义", returnStr = "getProcessDefVersion($R('processDefVersionID'))")
    public ResultModel<ProcessDefVersion> getProcessDefVersion(String processDefVersionID);

    /**
     * 按照流程实例的ID取得流程实例对象
     *
     * @param processInstID 流程实例ID
     * @return 指定流程实例ID的ProcessInst对象
     */
    @MethodChinaName(cname = "按照流程实例的ID取得流程实例对象", returnStr = "getProcessInst($R('processInstId'))")
    public ResultModel<ProcessInst> getProcessInst(String processInstID);


    /**
     * 更新流程实例紧急程度
     *
     * @param urgency 新的紧急程度
     * @return 结果标识
     */
    @MethodChinaName(cname = "更新流程实例紧急程度", returnStr = "updateProcessInstUrgency($R('processInstId'),$R('urgency'))")
    public ResultModel<ReturnType> updateProcessInstUrgency(String processInstId, String urgency);

    /**
     * 将当前用户完成决策的对象转储形成新的实例，本函数完成所有提交后的处理。 ActivityInstWrapper:当前活动实例
     *
     * @param routeBean 权限相关上下文参数，由应用（包含应用客户端和引擎中权 限部分插件间的可交互参数）决定其中参数的具体含义。可能包含用户
     *                  （selectedDealer或selectedReader）的条件参数。
     * @return 结果标识
     */
    @MethodChinaName(cname = "并行发送", returnStr = "mrouteto($RouteBean),display=false")
    public ResultModel<ReturnType>  mrouteto(RouteToBean routeBean);

    @MethodChinaName(cname = "发送", returnStr = "routeto($RouteBean),display=false")
    public ResultModel<ReturnType> routeto(RouteBean routeBean);


//
//    /**
//     * 从指定活动历时实例中新增加一个从指定定义节点出发的实例（主要用于补发等需求）
//     * 1，返回的是最近分裂的主活动对应的实例节点
//     * @param activityHistoryInstId
//     * @return ActivityInst
//
//     */
//    @MethodChinaName(cname="补发",returnStr="getNextRoutes($R('activityInstId')),display=false")
//    public ResultModel<ActivityInst> copyActivityInstByHistory(String activityHistoryInstId) ;


    /**
     * 从指定活动历时实例中新增加一个从指定定义节点出发的实例（主要用于补发等需求）
     * 1，返回的是最近分裂的主活动对应的实例节点
     * 2，从主活动上拷贝实例
     * 3，重置活动状态
     *
     * @param activityHistoryInstId
     * @param isnew
     * @return ActivityInst
     */
    @MethodChinaName(cname = "补发", returnStr = "getNextRoutes($R('activityInstId'),$RL('nextActivityDefIDs'),$R('isnew'))", display = false)
    public ResultModel<ActivityInst> copyActivityInstByHistory(String activityHistoryInstId, Boolean isnew);


    /**
     * 从指定流程实例中新增加一个从指定定义节点出发的实例（主要用于补发等需求）
     *
     * @param processInstId 指定流程实例
     * @param activityDefId 定义出发节点
     * @return
     */
    @MethodChinaName(cname = "从指定流程实例中新增加一个从指定定义节点出发的实例", returnStr = "newActivityInstByActivityDefId($R('processInstId'),$R('activityDefId'))", display = false)
    public ResultModel<ActivityInst> newActivityInstByActivityDefId(String processInstId, String activityDefId);


    /**
     * 抄送处理将当前活动进行复制每人产生一个COPY
     *
     * @param activityHistoryInstId 起始活动历史实例ID
     * @param readers               抄送人员。
     * @return 结果标识
     */
    @MethodChinaName(cname = "抄送处理将当前活动进行复制每人产生一个COPY", returnStr = "copyTo($R('activityHistoryInstId'),$readers)", display = false)
    public ResultModel<ReturnType> copyTo(String activityHistoryInstId,
                                          String[] readers);

    // --------------------------------------------- 收回相关方法

    /**
     * 判断当前活动能否收回
     *
     * @param activityInstID 活动实例ID
     * @return true-可以收回；false-不能收回。
     * ;
     */
    @MethodChinaName(cname = "判断当前活动能否收回", returnStr = "canTakeBack($R('activityInstId'))")
    public ResultModel<Boolean> canTakeBack(String activityInstID);


    /**
     * 活动收回操作
     *
     * @param activityInstID 活动实例ID
     * @return 结果标识
     */
    @MethodChinaName(cname = "活动收回操作", returnStr = "takeBack($R('activityInstId'))", display = false)
    public ResultModel<ReturnType> takeBack(String activityInstID)
    ;


    //----------------------------------------阅闭操作

    /**
     * 判断当前活动能否阅闭
     *
     * @param activityInstID 活动实例ID
     * @return true-可以阅闭；false-不能阅闭。
     */
    @MethodChinaName(cname = "判断当前活动能否阅闭", returnStr = "canEndRead($R('activityInstId'))")
    public ResultModel<Boolean> canEndRead(String activityInstID)
    ;

    /**
     * 活动阅毕操作
     *
     * @param activityInstID 活动实例ID
     * @return 结果标识
     */
    @MethodChinaName(cname = "活动阅毕操作", returnStr = "endRead($R('activityInstId'))", display = false)
    public ResultModel<ReturnType> endRead(String activityInstID)
    ;


    /**
     * 活动结束操作（任务已成功完成）
     *
     * @param activityInstID 活动实例ID
     * @return 结果标识
     */
    @MethodChinaName(cname = "任务完成", returnStr = "endTask($R('activityInstId'))", display = false)
    public ResultModel<ReturnType> endTask(String activityInstID)
    ;

    /**
     * 任务失败
     *
     * @param activityInstID 活动实例ID
     * @return 结果标识
     */
    @MethodChinaName(cname = "任务失败", returnStr = "abortedTask($R('activityInstId'))", display = false)
    public ResultModel<ReturnType> abortedTask(String activityInstID);


    /**
     * 退回操作
     *
     * @param fromActivityInstID      需要执行退回操作的活动实例
     * @param toActivityInstHistoryID 要退回到达的活动实例历史
     * @return 结果标识
     */
    @MethodChinaName(cname = "退回操作", returnStr = "getRouteBackActivityHistoryInstList($R('activityInstId'),$R('activityInstHistoryId'))", display = false)
    public ResultModel<ReturnType> routeBack(String fromActivityInstID,
                                             String toActivityInstHistoryID);

    // --------------------------------------------- 签收相关方法

    /**
     * 能否banli
     *
     * @param activityInstID
     */
    @MethodChinaName(cname = "能否Perform", returnStr = "canPerform($R('activityInstId'))")
    public ResultModel<Boolean> canPerform(String activityInstID)
    ;


    /**
     * 能否签收
     *
     * @param activityInstID
     */
    @MethodChinaName(cname = "能否签收", returnStr = "canSignReceive($R('activityInstId'))")
    public ResultModel<Boolean> canSignReceive(String activityInstID);


    /**
     * 签收操作
     *
     * @param activityInstID
     * @return 结果标识
     */
    @MethodChinaName(cname = "签收操作", returnStr = "signReceive($R('activityInstId')", display = false)
    public ResultModel<ReturnType> signReceive(String activityInstID);

    /**
     * ★ 2026-11-01（P0-2b）：签收（显式办理人）。
     *
     * <p>原 {@link #signReceive(String)} 在服务端以 {@code new HashMap()} 构造 ctx，
     * 引擎只能按 BPM 会话用户（app_admin）判定办理权，代理调用人（admin）永远签收不了。
     * 与 {@link #newProcessWithUser} 同一范式：改由<b>显式 String 参数</b>携带操作者，
     * 服务端本地组 ctx（USERID/OPERATOR_ID），不依赖 ESB 的 Map 传输。</p>
     */
    @MethodChinaName(cname = "签收操作(带办理人)", returnStr = "signReceiveWithUser($R('activityInstId'),$R('actingUserId'))", display = false)
    public ResultModel<ReturnType> signReceiveWithUser(String activityInstID, String actingUserId);

    /**
     * ★ 2026-11-01（P0-2b）：阅毕（显式用户）—— 与 {@link #signReceiveWithUser} 同一身份口径。
     */
    @MethodChinaName(cname = "活动阅毕操作(带用户)", returnStr = "endReadWithUser($R('activityInstId'),$R('actingUserId'))", display = false)
    public ResultModel<ReturnType> endReadWithUser(String activityInstID, String actingUserId);

    // --------------------------------------------- 活动状态转换方法


    /**
     * 活动挂起
     *
     * @param activityInstID 活动实例ID
     * @return 结果标识
     */
    @MethodChinaName(cname = "活动挂起", returnStr = "suspendActivityInst($R('activityInstId'))", display = false)
    public ResultModel<ReturnType> suspendActivityInst(String activityInstID);

    /**
     * 继续活动实例
     *
     * @param activityInstID 活动实例ID
     * @return 结果标识
     */
    @MethodChinaName(cname = "继续活动实例", returnStr = "resumeActivityInst($R('activityInstId'))", display = false)
    public ResultModel<ReturnType> resumeActivityInst(String activityInstID);

    // --------------------------------------------- 流程状态转换方法

    /**
     * 流程实例挂起
     *
     * @param processInstID 流程实例ID
     * @return 结果标识
     */
    @MethodChinaName(cname = "流程实例挂起", returnStr = "suspendProcessInst($R('processInstId'))", display = false)
    public ResultModel<ReturnType> suspendProcessInst(String processInstID);

    /**
     * 继续流程实例
     *
     * @param processInstID 流程实例ID
     * @return 结果标识
     */
    @MethodChinaName(cname = "继续流程实例", returnStr = "resumeProcessInst($R('processInstId'))", display = false)
    public ResultModel<ReturnType> resumeProcessInst(String processInstID);

    /**
     * 中止流程实例
     *
     * @param processInstID 流程实例ID
     * @return
     */
    @MethodChinaName(cname = "中止流程实例", returnStr = "abortProcessInst($R('processInstId'))", display = false)
    public ResultModel<ReturnType> abortProcessInst(String processInstID);

    /**
     * 流程实例完成
     *
     * @param processInstID 流程实例ID
     * @return 结果标识
     */
    @MethodChinaName(cname = "流程实例完成", returnStr = "completeProcessInst($R('processInstId'))", display = false)
    public ResultModel<ReturnType> completeProcessInst(String processInstID);

    /**
     * 删除流程实例
     *
     * @param processInstID 流程实例ID
     * @return 结果标识
     */
    @MethodChinaName(cname = "删除流程实例", returnStr = "deleteProcessInst($R('processInstId'))", display = false)
    public ResultModel<ReturnType> deleteProcessInst(String processInstID);

    // --------------------------------------------- 退回相关方法

    /**
     * 开始展示活动表单
     *
     * @param activityInstId 权限相关上下文参数
     * @return
     */
    @MethodChinaName(cname = "开始展示活动表单", returnStr = "display($R('activityInstId')", display = false)
    public ResultModel<ReturnType> display(String activityInstId);


    /**
     * 按照活动实例历史的ID取得活动实例历史对象
     *
     * @param activityInstHistoryID 活动实例历史ID
     * @return 指定活动实例历史ID的ActivityInst对象
     */
    @MethodChinaName(cname = "按照活动实例历史的ID取得活动实例历史对象", returnStr = "getActivityInstHistory($R('activityInstHistoryId'))")
    public ResultModel<ActivityInstHistory> getActivityInstHistory(String activityInstHistoryID);

    ResultModel<Boolean> canRouteBack(String activityInstID);

    ResultModel<RouteInst> getRouteInst(String routeInstId);
}


