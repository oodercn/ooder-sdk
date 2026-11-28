package net.ooder.bpm.client.ct;

import net.ooder.agent.client.command.Command;
import net.ooder.agent.client.iot.DeviceEndPoint;
import net.ooder.annotation.EsbBeanAnnotation;
import net.ooder.bpm.client.*;
import net.ooder.bpm.client.data.DataMap;
import net.ooder.bpm.engine.BPMException;
import net.ooder.bpm.engine.DataEngine;
import net.ooder.bpm.engine.FileEngine;
import net.ooder.bpm.engine.WorkflowClientService;
import net.ooder.bpm.engine.query.BPMCondition;
import net.ooder.bpm.metadata.enums.activityinst.ActivityInstRightAtt;
import net.ooder.bpm.metadata.enums.activityinsthistory.ActivityInstHistoryAtt;
import net.ooder.bpm.metadata.enums.right.RightConditionEnums;
import net.ooder.bpm.metadata.enums.right.RightCtx;
import net.ooder.bpm.metadata.enums.right.RightPermission;
import net.ooder.common.Filter;
import net.ooder.common.JDSException;
import net.ooder.common.ReturnType;
import net.ooder.config.ListResultModel;
import net.ooder.engine.ConnectInfo;
import net.ooder.engine.JDSSessionHandle;
import net.ooder.jds.core.esb.EsbUtil;
import net.ooder.org.OrgManager;
import net.ooder.org.Person;
import net.ooder.org.PersonNotFoundException;
import net.ooder.server.JDSClientService;
import net.ooder.server.JDSServer;
import net.ooder.server.OrgManagerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;


public class CtWorkflowClientServiceImpl implements WorkflowClientService {

    private static final Logger log = LoggerFactory.getLogger(CtWorkflowClientServiceImpl.class);

    private JDSClientService jdsClient;
    private JDSServer jdsServer;
    private DataEngine dataEngine;
    private FileEngine fileEngine;
    private CtBPMCacheManager cacheManager;
    // ★ ARCH-002 Phase 3: EngineOrchestrator 统一协调 dataEngine + fileEngine
    private EngineOrchestrator engineOrchestrator;
    // ★ ARCH-005: CtWorkflowEngine — 流程状态生命周期核心（替代 cacheManager 越权承担流程状态）
    private CtWorkflowEngine workflowEngine;
    // ★ ARCH-005: LifecycleEventBus — 引擎间解耦通信的事件总线
    private LifecycleEventBus eventBus;

    /**
     * ★ ARCH-002: 引擎初始化交给BPM管理 — 通过ESB注册的skillsEngine/DataEngine和FileEngine/VFSFileEngine获取
     *
     * <p>架构声明：</p>
     * <blockquote>
     * DataEngine/FileEngine的初始化不再在构造函数中自行调用EsbUtil.parExpression，<br>
     * 而由BPM客户端工厂（BPMClientFactory）在创建WorkflowClientService后统一初始化。<br>
     * ESB bean注册由JDSInit.registerLocalVFSServices()完成，确保bean在构造函数调用前已存在。<br>
     * <b>禁止任何代码直接new DBDataEngine/VFSFileEngine()</b>
     * </blockquote>
     *
     * <p>ESB bean映射：</p>
     * <pre>
     * $skillsEngine  → DBDataEngine(@EsbBeanAnnotation id="skillsEngine" dataType=Action)
     * $vfsFileEngine → VFSFileEngine(@EsbBeanAnnotation id="vfsFileEngine" dataType=Action)
     * </pre>
     */
    private void initEngines(String systemCode) throws JDSException {
        // ★ ARCH-002: DataEngine对应skillsEngine, FileEngine对应vfsFileEngine
        // ESB bean已在JDSInit.registerLocalVFSServices()中注册
        this.dataEngine = EsbUtil.parExpression("$skillsEngine", DataEngine.class);
        dataEngine.setSystemCode(systemCode);
        dataEngine.setWorkflowClient(this);

        this.fileEngine = EsbUtil.parExpression("$vfsFileEngine", FileEngine.class);
        fileEngine.setSystemCode(systemCode);
        fileEngine.setWorkflowClient(this);

        // ★ ARCH-002 Phase 3: 创建 EngineOrchestrator 统一协调双引擎
        this.engineOrchestrator = new EngineOrchestrator(dataEngine, fileEngine, this);

        // ★ ARCH-005: 创建事件总线 + 工作流引擎（流程状态生命周期核心）
        this.eventBus = new LifecycleEventBus();
        this.workflowEngine = new CtWorkflowEngine(cacheManager, eventBus);

        // ★ ARCH-005: 引擎订阅生命周期事件
        // dataEngine 订阅 — 数据流转
        eventBus.subscribe(this::onDataEngineEvent);
        // fileEngine 订阅 — 文件流转
        eventBus.subscribe(this::onFileEngineEvent);
    }

    // ===== ARCH-005: 引擎事件订阅处理器 =====

    /**
     * dataEngine 事件处理器 — 订阅 ROUTE_TO/ROUTE_BACK/SPLIT/COMBINE/COMPLETE 等事件。
     *
     * <p>降级隔离：本方法内的异常被 LifecycleEventBus 捕获，不影响其他引擎。</p>
     */
    private void onDataEngineEvent(LifecycleEvent event) {
        if (event == null || event.getCtx() == null) return;
        try {
            switch (event.getType()) {
                case ROUTE_TO:
                    dataEngine.routeTo(event.getActivityInstId(), event.getActivityDefId(), event.getCtx());
                    break;
                case ROUTE_BACK:
                    dataEngine.routeBack(event.getActivityInstId(), event.getActivityInstHistoryId(), event.getCtx());
                    break;
                case COMPLETE:
                    if (event.getProcessInstId() != null) {
                        dataEngine.completeProcessInst(event.getProcessInstId(), event.getCtx());
                    }
                    break;
                case SPLIT:
                    // 上下文分裂
                    if (event.getProcessInstId() != null && event.getSubActivityInstIds() != null) {
                        try {
                            dataEngine.splitActivityContext(event.getProcessInstId(),
                                event.getActivityInstId(), event.getSubActivityInstIds());
                        } catch (AbstractMethodError | NoSuchMethodError ignore) {
                            // 旧版 dataEngine 可能不支持，降级
                        }
                    }
                    dataEngine.splitActivityInst(event.getActivityInstId(), event.getSubActivityInstIds(), event.getCtx());
                    break;
                case COMBINE:
                    if (event.getSubActivityInstIds() != null) {
                        dataEngine.combineActivityInsts(event.getSubActivityInstIds(), event.getCtx());
                    }
                    break;
                default:
                    // SUSPEND/RESUME 暂不触发 dataEngine
                    break;
            }
        } catch (Exception e) {
            // LifecycleEventBus 会再捕获一次，这里仅记录
            System.err.println("[CtWorkflowClient] dataEngine event failed: " + e.getMessage());
            throw new RuntimeException(e);
        }
    }

    /**
     * fileEngine 事件处理器 — 订阅 ROUTE_TO/ROUTE_BACK/SPLIT/COMBINE/COMPLETE 等事件。
     */
    private void onFileEngineEvent(LifecycleEvent event) {
        if (event == null || event.getCtx() == null) return;
        try {
            switch (event.getType()) {
                case ROUTE_TO:
                    fileEngine.routeTo(event.getActivityInstId(), event.getActivityDefId(), event.getCtx());
                    break;
                case ROUTE_BACK:
                    fileEngine.routeBack(event.getActivityInstId(), event.getActivityInstHistoryId(), event.getCtx());
                    break;
                case COMPLETE:
                    if (event.getProcessInstId() != null) {
                        fileEngine.completeProcessInst(event.getProcessInstId(), event.getCtx());
                    }
                    break;
                case SPLIT:
                    // 文件目录克隆
                    if (event.getProcessInstId() != null && event.getSubActivityInstIds() != null) {
                        for (String subId : event.getSubActivityInstIds()) {
                            try {
                                fileEngine.cloneActivityFolder(event.getProcessInstId(),
                                    event.getActivityInstId(), subId);
                            } catch (AbstractMethodError | NoSuchMethodError ignore) {
                                // 旧版 fileEngine 可能不支持
                            }
                        }
                    }
                    fileEngine.splitActivityInst(event.getActivityInstId(), event.getSubActivityInstIds(), event.getCtx());
                    break;
                case COMBINE:
                    if (event.getSubActivityInstIds() != null) {
                        fileEngine.combineActivityInsts(event.getSubActivityInstIds(), event.getCtx());
                    }
                    break;
                default:
                    break;
            }
        } catch (Exception e) {
            System.err.println("[CtWorkflowClient] fileEngine event failed: " + e.getMessage());
            throw new RuntimeException(e);
        }
    }


    /**
     * 根据Session中的JDSSessionHandle信息取得工作流系统客户 接口WorkflowClientService
     */
    CtWorkflowClientServiceImpl(JDSClientService jdsClient) throws JDSException {
        this.jdsServer = JDSServer.getInstance();
        this.jdsClient = jdsClient;

        String systemCode = jdsClient.getSystemCode();
        cacheManager = CtBPMCacheManager.getInstance();

        // ★ ARCH-002: 引擎初始化交给BPM管理，不在构造函数中自行调用
        initEngines(systemCode);
    }

    CtWorkflowClientServiceImpl(JDSSessionHandle sessionHandle, String systemCode) throws JDSException {
        this.jdsServer = JDSServer.getInstance();
        this.jdsClient = jdsServer.getJDSClientService(sessionHandle, jdsClient.getConfigCode());
        cacheManager = CtBPMCacheManager.getInstance();

        // ★ ARCH-002: 引擎初始化交给BPM管理，不在构造函数中自行调用
        initEngines(systemCode);
    }


    public String getSystemCode() {
        return this.getJdsClient().getSystemCode();
    }

    public JDSSessionHandle getSessionHandle() {
        return this.getJdsClient().getSessionHandle();
    }

    // --------------------------------------------- 登陆注销操作

    /*
     * @see net.ooder.bpm.engine.WorkflowClientService#connect(net.ooder.bpm.engine.ConnectInfo)
     */
    public void connect(ConnectInfo connInfo) throws JDSException {

        this.getJdsClient().connect(connInfo);

    }

    /*
     * @see net.ooder.bpm.engine.WorkflowClientService#disconnect()
     */
    public ReturnType disconnect() throws JDSException {
        this.getJdsClient().disconnect();

        return new ReturnType(ReturnType.MAINCODE_SUCCESS);
    }

    public JDSClientService getJdsClient() {
        return jdsClient;
    }

    public void setJdsClient(JDSClientService jdsClient) {
        this.jdsClient = jdsClient;
    }

    public ConnectInfo getConnectInfo() {
        return this.getJdsClient().getConnectInfo();
    }

    @Override
    public OrgManager getOrgManager() {
        return OrgManagerFactory.getOrgManager();
    }

    @Override
    public ListResultModel<List<ProcessDefVersion>> getProcessDefVersionList(BPMCondition condition, Filter filter, Map<RightCtx, Object> ctx) throws BPMException {
        return cacheManager.getProcessDefVersionList(condition);
    }

    @Override
    public ListResultModel<List<ProcessDef>> getProcessDefList(BPMCondition condition, Filter filter, Map<RightCtx, Object> ctx) throws BPMException {
        return cacheManager.getProcessDefList(condition, filter, this.fillInUserID(ctx));
    }

    @Override
    public ProcessDef getProcessDef(String processDefID) throws BPMException {
        ProcessDef processDef = null;
        try {
            processDef = cacheManager.getProcessDef(processDefID);
        } catch (JDSException e) {
            throw new BPMException(e);
        }
        return processDef;
    }

    @Override
    public ProcessDefVersion getProcessDefVersion(String processDefVersionID) throws BPMException {
        ProcessDefVersion processDefVersion = null;
        try {
            processDefVersion = cacheManager.getProcessDefVersion(processDefVersionID);
        } catch (JDSException e) {
            throw new BPMException(e);
        }
        return processDefVersion;
    }

    @Override
    public ActivityDef getActivityDef(String activityDefID) throws BPMException {
        ActivityDef activityDef = null;
        try {
            activityDef = cacheManager.getActivityDef(activityDefID);
        } catch (JDSException e) {
            throw new BPMException(e);
        }
        return activityDef;
    }

    @Override
    public RouteDef getRouteDef(String routeDefId) throws BPMException {
        RouteDef routeDef = null;
        try {
            routeDef = cacheManager.getRouteDef(routeDefId);
        } catch (JDSException e) {
            throw new BPMException(e);
        }
        return routeDef;
    }

    @Override
    public ListResultModel<List<ProcessInst>> getProcessInstList(BPMCondition condition, RightConditionEnums conditionEnus, Filter filter, Map<RightCtx, Object> ctx) throws BPMException {
        ctx = this.fillInUserID(ctx);

        return cacheManager.getProcessInstList(condition, conditionEnus, filter, ctx);
    }

    @Override
    public ListResultModel<List<ActivityInst>> getActivityInstList(BPMCondition condition, RightConditionEnums conditionEnus, Filter filter, Map<RightCtx, Object> ctx) throws BPMException {
        ctx = this.fillInUserID(ctx);
        return cacheManager.getActivityInstList(condition, conditionEnus, filter, ctx);
    }

    @Override
    public ListResultModel<List<ActivityInstHistory>> getActivityInstHistoryList(BPMCondition condition, RightConditionEnums conditionEnus, Filter filter, Map<RightCtx, Object> ctx) throws BPMException {
        ctx = this.fillInUserID(ctx);
        // ★ R3(2026-09-06): ctx 透传引擎端（原实现丢弃 ctx 导致历史列表不按操作者过滤）
        return cacheManager.getActivityInstHistoryList(condition, conditionEnus, ctx);
    }

    @Override
    public List<ActivityInst> getActivityInstListByOutActvityInstHistory(String activityInstHistoryId, Map<RightCtx, Object> ctx) throws BPMException {
        List<ActivityInst> activityList = null;
        try {
            activityList = cacheManager.getActivityInstListByOutActvityInstHistory(activityInstHistoryId);
        } catch (JDSException e) {
            throw new BPMException(e);
        }
        return activityList;
    }

    @Override
    public List<ActivityInstHistory> getActivityInstHistoryListByActvityInst(String actvityInstId, Map<RightCtx, Object> ctx) throws BPMException {
        List<ActivityInstHistory> activityInstHistory = null;
        try {
            activityInstHistory = cacheManager.getActivityInstHistoryListByActvityInst(actvityInstId);
        } catch (JDSException e) {
            // ★ 2026-11-09：原实现仅 printStackTrace 后返回 null，调用方（routeTo 历史快照分支）
            //   直接 .size() 触发 NPE，整条远端 routeTo 变成 mainCode=EXCEPTION。
            log.warn("[CtWorkflowClient] 读取活动历史失败(按活动实例): actInstId={}, err={}",
                    actvityInstId, e.getMessage(), e);
        }
        return activityInstHistory;
    }

    @Override
    public List<ActivityInstHistory> getLastActivityInstHistoryListByActvityInst(String actvityInstId, Map<RightCtx, Object> ctx) throws BPMException {
        ctx = this.fillInUserID(ctx);
        List<ActivityInstHistory> activityInstHistory = cacheManager.getLastActivityInstHistoryListByActvityInst(actvityInstId);
        return activityInstHistory;
    }

    @Override
    public List<ActivityInstHistory> getLastActivityInstHistoryListByActvityInst(String actvityInstId, Map<RightCtx, Object> ctx, boolean noSplit) throws BPMException {
        ctx = this.fillInUserID(ctx);
        List<ActivityInstHistory> activityInstHistory = cacheManager.getLastActivityInstHistoryListByActvityInst(actvityInstId);
        return activityInstHistory;
    }

    @Override
    public List<ActivityInstHistory> getAllOutActivityInstHistoryByActvityInstHistory(String historyHisroryId, boolean noSplit) throws BPMException {

        List<ActivityInstHistory> activityInstHistory = cacheManager.getAllOutActivityInstHistoryByActvityInstHistory(historyHisroryId, noSplit);
        return activityInstHistory;
    }

    @Override
    public ListResultModel<List<ActivityInstHistory>> getActivityInstHistoryListByProcessInst(String processInstId, Map<RightCtx, Object> ctx) throws BPMException {
        ctx = this.fillInUserID(ctx);
        return cacheManager.getActivityInstHistoryListByProcessInst(processInstId);
    }

    @Override
    public ProcessInst getProcessInst(String processInstID) throws BPMException {
        ProcessInst processInst = null;
        try {
            processInst = cacheManager.getProcessInst(processInstID);
        } catch (JDSException e) {
            throw new BPMException(e);
        }
        return processInst;
    }

    /**
     * ★ D-W21 C 批（2026-11-06）：失效本地流程实例缓存，下一次 {@link #getProcessInst(String)} 回源。
     * 非接口方法，仅由需要"绕缓存重读"的调用方（processinst/get refresh、完成后重读窗口）使用。
     */
    public void evictProcessInstCache(String processInstID) {
        if (processInstID != null) {
            cacheManager.evictProcessInstCache(processInstID);
        }
    }

    @Override
    public ReturnType updateProcessInstName(String processInstId, String name) throws BPMException {

        return cacheManager.updateProcessInstName(processInstId, name);
    }

    @Override
    public ReturnType updateProcessInstUrgency(String processInstId, String urgency) throws BPMException {
        return cacheManager.updateProcessInstUrgency(processInstId, urgency);
    }

    @Override
    public ActivityInst getActivityInst(String activityInstID) throws BPMException {
        ActivityInst activityInst = null;
        try {
            activityInst = cacheManager.getActivityInst(activityInstID);
        } catch (JDSException e) {
            throw new BPMException(e);
        }
        return activityInst;
    }

    @Override
    public RouteInst getRouteInst(String routeInstId) throws BPMException {
        try {
            return cacheManager.getRouteInst(routeInstId);
        } catch (JDSException e) {
            e.printStackTrace();
        }
        return null;
    }

    @Override
    public ActivityInstHistory getActivityInstHistory(String activityInstHistoryID) throws BPMException {
        ActivityInstHistory activityInstHistory = null;
        try {
            activityInstHistory = cacheManager.getActivityInstHistory(activityInstHistoryID);
        } catch (JDSException e) {
            throw new BPMException(e);
        }
        return activityInstHistory;
    }

    @Override
    public ProcessInst newProcess(String processDefId, String processInstName, String processUrgency, Map<RightCtx, Object> ctx) throws BPMException {
        ProcessInst processInst = null;
        try {
            // ★ U4/R-G(2026-09-07) 空洞修复: newProcess 携带发起人 ctx(USERID) → 引擎 SPONSOR/PERFORMER 落发起人
            ActivityInst inst = cacheManager.newProcess(processDefId, processInstName, this.fillInUserID(ctx));
            processInst = toCreatedProcessInst(inst);
            fileEngine.startProcessInst(inst.getProcessInstId(), inst.getActivityInstId(), ctx);
        } catch (JDSException e) {
            throw new BPMException(e);
        }
        return processInst;
    }

    @Override
    public ProcessInst newProcess(String processDefId, String processInstName, String processUrgency, String initType, Map<RightCtx, Object> ctx) throws BPMException {
        ProcessInst processInst = null;
        try {
            // ★ U4/R-G(2026-09-07) 空洞修复: newProcess 携带发起人 ctx(USERID) → 引擎 SPONSOR/PERFORMER 落发起人
            ActivityInst inst = cacheManager.newProcess(processDefId, processInstName, this.fillInUserID(ctx));
            processInst = toCreatedProcessInst(inst);
            fileEngine.startProcessInst(inst.getProcessInstId(), inst.getActivityInstId(), ctx);
        } catch (JDSException e) {
            throw new BPMException(e);
        }
        return processInst;
    }

    /**
     * ★ 2026-11-18（D1/D2）：把引擎返回的起始活动带到 ProcessInst 上，供调用方推进流程。
     *
     * <p>原实现 `new CtProcessInst(processInstId)` 丢弃了起始 {@code ActivityInst} ⇒
     * 调用方拿不到 activityInstId，`next-routes`/`route` 无从发起（审批流卡在「开始」）。</p>
     */
    private static ProcessInst toCreatedProcessInst(ActivityInst inst) {
        CtProcessInst created = new CtProcessInst(inst.getProcessInstId());
        created.setStartActivityInstId(inst.getActivityInstId());
        try {
            ActivityDef def = inst.getActivityDef();
            created.setStartActivityDefId(def == null ? null : def.getActivityDefId());
        } catch (Exception ignore) {
            // 取不到定义 id 不影响推进：activityInstId 已足够
        }
        return created;
    }

    @Override
    public List<RouteDef> getNextRoutes(String startActivityInstID, BPMCondition condition, Filter routeFilter, Map<RightCtx, Object> ctx) throws BPMException {
        ctx = this.fillInUserID(ctx);
        List<RouteDef> routeDefs = null;
        try {
            // ★ 2.2(2026-09-07) 参数透传: condition/routeFilter/ctx 不再丢弃, 全链路可达 cacheManager。
            routeDefs = cacheManager.getNextRoutes(startActivityInstID, condition, routeFilter, this.getSystemCode(), ctx);
        } catch (JDSException e) {
            throw new BPMException(e);
        }
        return routeDefs;
    }

    @Override
    //根据当前环境重新组装对象完成远程调用
    public ReturnType routeTo(String startActivityInstID, List<String> nextActivityDefIDs, List<Map<RightCtx, Object>> ctxs) throws BPMException {
        ReturnType returnType = new ReturnType(ReturnType.MAINCODE_FAIL);
        Map<RightCtx, Object> ctxMap = (ctxs != null && !ctxs.isEmpty()) ? ctxs.get(0) : new HashMap<>();
        this.fillInUserID(ctxMap);

        if (nextActivityDefIDs.size() == 1) {
            // ★ ARCH-005: 委托给 workflowEngine（流程状态生命周期核心）
            // workflowEngine 内部：1.cacheManager.routeTo 持久化 2.eventBus.publish 发布事件
            // dataEngine/fileEngine 通过订阅事件响应，无需此处命令式调用
            returnType = workflowEngine.routeTo(startActivityInstID, nextActivityDefIDs.get(0), ctxMap);
            ActivityInst activityInst = this.getActivityInst(startActivityInstID);
        } else {
            // ★ ARCH-005: 多目标路由（AND_SPLIT）也委托给 workflowEngine
            returnType = workflowEngine.multiRouteTo(startActivityInstID, nextActivityDefIDs, ctxs);
        }

        // 历史快照保存（保留原有逻辑，与事件驱动的引擎响应并行）
        // ★ 2026-11-09：判空 + 只查一次。原实现在 historyList 为 null（cacheManager 抛
        //   JDSException 时被吞并返回 null）时直接 .size() → NPE，整个 routeTo 变成
        //   mainCode=EXCEPTION，远端 HUMAN 目标 permanently 建不出来。
        List<ActivityInstHistory> historyList =
                this.getActivityInstHistoryListByActvityInst(startActivityInstID, this.fillInUserID(null));
        if (historyList != null && !historyList.isEmpty()) {
            ActivityInstHistory history = historyList.get(0);
            fileEngine.saveActivityHistoryInst(startActivityInstID, history.getActivityHistoryId(), this.fillInUserID(null));
            dataEngine.saveActivityHistoryInst(startActivityInstID, history.getActivityHistoryId(), this.fillInUserID(null));
        }

        this.cacheManager.clearActivityInstCache(startActivityInstID);
        return returnType;
    }

    @Override
    public ActivityInst copyActivityInstByHistory(String activityHistoryInstId, Map<RightCtx, Object> ctx) throws BPMException {
        ActivityInst activityInst = null;
        try {
            activityInst = cacheManager.copyActivityInstByHistory(activityHistoryInstId);
        } catch (JDSException e) {
            throw new BPMException(e);
        }
        ctx = this.fillInUserID(ctx);
        dataEngine.copyActivityInstByHistory(activityInst.getActivityInstId(), activityHistoryInstId, this.fillInUserID(ctx));
        return activityInst;

    }

    @Override
    public ActivityInst copyActivityInstByHistory(String activityHistoryInstId, Map<RightCtx, Object> ctx, boolean isnew) throws BPMException {
        ActivityInst activityInst = null;
        try {
            activityInst = cacheManager.copyActivityInstByHistory(activityHistoryInstId, isnew);
        } catch (JDSException e) {
            throw new BPMException(e);
        }
        dataEngine.copyActivityInstByHistory(activityInst.getActivityInstId(), activityHistoryInstId, this.fillInUserID(ctx));
        return activityInst;
    }

    @Override
    public ActivityInst newActivityInstByActivityDefId(String processInstId, String activityDefId, Map<RightCtx, Object> ctx) throws BPMException {
        ActivityInst activityInst = null;
        try {
            activityInst = cacheManager.newActivityInstByActivityDefId(processInstId, activityDefId);

        } catch (JDSException e) {
            throw new BPMException(e);
        }
        return activityInst;
    }

    @Override
    public ReturnType copyTo(String activityHistoryInstId, List readers) throws BPMException {
        ReturnType type = null;
        try {
            type = cacheManager.copyTo(activityHistoryInstId, readers);

        } catch (JDSException e) {
            throw new BPMException(e);
        }
        return type;
    }

    @Override
    public boolean canTakeBack(String activityInstID, Map<RightCtx, Object> ctx) throws BPMException {

        Boolean canTakeBack = null;
        try {
            canTakeBack = cacheManager.canTakeBack(activityInstID);
        } catch (JDSException e) {
            throw new BPMException(e);
        }

        return canTakeBack;
    }

    @Override
    public ReturnType takeBack(String activityInstID, Map<RightCtx, Object> ctx) throws BPMException {
        ReturnType type = cacheManager.takeBack(activityInstID);

        return type;
    }

    @Override
    public boolean canEndRead(String activityInstID, Map<RightCtx, Object> ctx) throws BPMException {

        Boolean canEndRead = null;
        try {
            canEndRead = cacheManager.canEndRead(activityInstID);
        } catch (JDSException e) {
            throw new BPMException(e);
        }

        return canEndRead;
    }

    @Override
    public ReturnType endRead(String activityInstID, Map<RightCtx, Object> ctx) throws BPMException {
        // ★ 2026-11-01（P0-2b）：阅毕同样携带显式用户，保证按"读者本人"收口。
        ctx = this.fillInUserID(ctx);
        Object uid = ctx == null ? null : ctx.get(RightCtx.USERID);
        String actingUserId = uid == null ? null : String.valueOf(uid);
        ReturnType type = cacheManager.endRead(activityInstID, actingUserId);

        return type;
    }

    @Override
    public ReturnType endTask(String activityInstID, Map<RightCtx, Object> ctx) throws BPMException {
        ReturnType type = cacheManager.endTask(activityInstID);

        return type;
    }

    @Override
    public ReturnType abortedTask(String activityInstID, Map<RightCtx, Object> ctx) throws BPMException {
        ReturnType type = cacheManager.abortedTask(activityInstID);

        return type;
    }

    @Override
    public ReturnType deleteHistory(String activityInstHistoryID, Map<RightCtx, Object> ctx) throws BPMException {
        ReturnType type = cacheManager.deleteHistory(activityInstHistoryID);

        return type;
    }

    @Override
    public ReturnType restoreHistory(String activityInstHistoryID, Map<RightCtx, Object> ctx) throws BPMException {
        ReturnType type = cacheManager.restoreHistory(activityInstHistoryID);

        return type;
    }

    @Override
    public ReturnType clearHistory(String activityInstHistoryID, Map<RightCtx, Object> ctx) throws BPMException {
        ReturnType type = cacheManager.clearHistory(activityInstHistoryID);

        return type;
    }

    @Override
    public boolean canRouteBack(String activityInstID, Map<RightCtx, Object> ctx) throws BPMException {
        Boolean canEndRead = cacheManager.canRouteBack(activityInstID);

        return canEndRead;
    }

    @Override
    public List<ActivityInstHistory> getRouteBackActivityHistoryInstList(String activityInstID, Filter routeFilter, Map<RightCtx, Object> ctx) throws BPMException {
        List<ActivityInstHistory> activityInstHistory = null;
        try {
            activityInstHistory = cacheManager.getRouteBackActivityHistoryInstList(activityInstID);
        } catch (JDSException e) {
            e.printStackTrace();
        }
        return activityInstHistory;
    }

    @Override
    public ReturnType routeBack(String fromActivityInstID, String toActivityInstHistoryID, Map<RightCtx, Object> ctx) throws BPMException {
        ctx = this.fillInUserID(ctx);
        // ★ ARCH-005: 委托给 workflowEngine（流程状态生命周期核心）
        // workflowEngine 内部：1.cacheManager.routeBack 持久化 2.eventBus.publish 发布 ROUTE_BACK 事件
        return workflowEngine.routeBack(fromActivityInstID, toActivityInstHistoryID, ctx);
    }

    @Override
    public boolean canPerform(String activityInstID, Map<RightCtx, Object> ctx) throws BPMException {
        Boolean canPerform = null;
        try {
            canPerform = cacheManager.canPerform(activityInstID);
        } catch (JDSException e) {
            throw new BPMException(e);
        }

        return canPerform;
    }

    @Override
    public boolean canSignReceive(String activityInstID, Map<RightCtx, Object> ctx) throws BPMException {

        Boolean canSignReceive = cacheManager.canSignReceive(activityInstID);
        ctx = this.fillInUserID(ctx);
        return canSignReceive;
    }

    @Override
    public ReturnType signReceive(String activityInstID, Map<RightCtx, Object> ctx) throws BPMException {
        // ★ 2026-11-01（P0-2b）：把显式操作者随 RPC 送服务端（原实现只传 activityInstId，
        //   服务端只能按 BPM 会话用户 app_admin 判定，代理调用人永远签收失败）。
        ctx = this.fillInUserID(ctx);
        Object uid = ctx == null ? null : ctx.get(RightCtx.USERID);
        String actingUserId = uid == null ? null : String.valueOf(uid);
        ReturnType type = cacheManager.signReceive(activityInstID, actingUserId);
        dataEngine.signReceive(activityInstID, ctx);
        return type;
    }

    @Override
    public ReturnType suspendActivityInst(String activityInstID, Map<RightCtx, Object> ctx) throws BPMException {
        ReturnType type = cacheManager.suspendActivityInst(activityInstID);
        ctx = this.fillInUserID(ctx);
        dataEngine.suspendActivityInst(activityInstID, ctx);
        return type;
    }

    @Override
    public ReturnType resumeActivityInst(String activityInstID, Map<RightCtx, Object> ctx) throws BPMException {
        ReturnType type = cacheManager.resumeActivityInst(activityInstID);
        ctx = this.fillInUserID(ctx);
        dataEngine.resumeActivityInst(activityInstID, ctx);
        return type;
    }

    @Override
    public ReturnType suspendProcessInst(String processInstID, Map<RightCtx, Object> ctx) throws BPMException {
        ReturnType type = cacheManager.suspendProcessInst(processInstID);
        ctx = this.fillInUserID(ctx);
        dataEngine.suspendProcessInst(processInstID, ctx);
        return type;
    }

    @Override
    public ReturnType resumeProcessInst(String processInstID, Map<RightCtx, Object> ctx) throws BPMException {
        ReturnType type = cacheManager.resumeProcessInst(processInstID);
        ctx = this.fillInUserID(ctx);
        dataEngine.resumeProcessInst(processInstID, ctx);
        return type;
    }

    @Override
    public ReturnType abortProcessInst(String processInstID, Map<RightCtx, Object> ctx) throws BPMException {
        ReturnType type = cacheManager.abortProcessInst(processInstID);
        ctx = this.fillInUserID(ctx);
        dataEngine.abortProcessInst(processInstID, ctx);
        return type;
    }

    @Override
    public ReturnType completeProcessInst(String processInstID, Map<RightCtx, Object> ctx) throws BPMException {
        ctx = this.fillInUserID(ctx);
        // ★ ARCH-005: 委托给 workflowEngine（流程状态生命周期核心）
        // workflowEngine 内部：1.cacheManager.completeProcessInst 持久化 2.eventBus.publish 发布 COMPLETE 事件
        return workflowEngine.completeProcessInst(processInstID, ctx);
    }

    @Override
    public ReturnType deleteProcessInst(String processInstID, Map<RightCtx, Object> ctx) throws BPMException {
        ReturnType type = cacheManager.deleteProcessInst(processInstID);
        ctx = this.fillInUserID(ctx);
        dataEngine.deleteProcessInst(processInstID, ctx);
        return type;
    }

    @Override
    public void beginTransaction() throws BPMException {

    }

    @Override
    public void commitTransaction() throws BPMException {

    }

    @Override
    public void rollbackTransaction() throws BPMException {

    }

    @Override
    public ActivityDefRight getActivityDefRightAttribute(String activityDefId) throws BPMException {
        try {
            return cacheManager.getActivityDefRight(activityDefId);
        } catch (JDSException e) {
            throw new BPMException(e);
        }

    }

    @Override
    public List<AttributeDef> getActivityDefAttributes(String activityDefId) throws BPMException {

        return cacheManager.getActivityDefAttributes(activityDefId);

    }

    @Override
    public ActivityDefEvent getActivityDefEventAttribute(String activityDefId) throws BPMException {

        return null;
    }


    @Override
    public ActivityDefDevice getActivityDefDeviceAttribute(String activityDefId) throws BPMException {
        return null;
    }


    @Override
    public List<Person> getActivityInstPersons(String activityInstId, ActivityInstRightAtt attName) throws BPMException {
        List<Person> personList = new ArrayList<Person>();
        try {
            List<String> personIdList = cacheManager.getActivityInstRightAttribute(activityInstId, attName);
            for (String personId : personIdList) {
                Person person = null;
                try {
                    person = OrgManagerFactory.getOrgManager().getPersonByID(personId);
                    personList.add(person);
                } catch (PersonNotFoundException e) {
                    //e.printStackTrace();
                }
            }

        } catch (JDSException e) {
            throw new BPMException(e);
        }
        return personList;
    }

    @Override
    public List<DeviceEndPoint> getActivityInstDevices(String activityInstId, ActivityInstRightAtt attName) throws BPMException {

        return null;
    }

    @Override
    public List<Command> getActivityInstCommands(String activityInstId) throws BPMException {
        return null;
    }

    @Override
    public List<Person> getActivityInstHistoryPersons(String activityInstHistoryId, ActivityInstHistoryAtt attName) throws BPMException {
        List<Person> personList = new ArrayList<Person>();
        try {
            List<String> personIdList = CtBPMCacheManager.getInstance().getActivityHistoryRightAttribute(activityInstHistoryId, attName);
            for (String personId : personIdList) {
                Person person = null;
                try {
                    person = OrgManagerFactory.getOrgManager().getPersonByID(personId);
                    personList.add(person);
                } catch (PersonNotFoundException e) {
                    //e.printStackTrace();
                }
            }

        } catch (JDSException e) {
            throw new BPMException(e);
        }
        return personList;
    }


    /**
     * @deprecated ★ 2026-11-09 正式废弃（见接口同名方法说明）。
     *
     * <p>本实现<b>刻意</b>恒返回 false：客户端不做鉴权，真实判定在服务端
     * {@code checkCanPerform} 与权限组校验中完成。任何调用方都不得以此方法的返回值作为
     * "放行/拒绝"依据，也不得因它返回 false 而在上层自造静态权限判定。</p>
     */
    @Override
    @Deprecated
    public boolean queryPermissionToActivityInst(String activityInstId, Map<RightCtx, Object> ctx) throws BPMException {
        return false;
    }

    /**
     * @deprecated ★ 2026-11-09 同 {@link #queryPermissionToActivityInst}：客户端实现返回 null，
     * 权限组查询应走服务端 {@code RightEngine#queryProcessRightGroups} /
     * {@code RightEngine#queryAllPermissionToActivityInst}。
     */
    @Override
    @Deprecated
    public List<RightPermission> queryAllPermissionToActivityInst(String activityInstId, Map<RightCtx, Object> ctx) throws BPMException {
        return null;
    }

    @Override
    public DataEngine getMapDAODataEngine() {
        return this.dataEngine;
    }

    @Override
    public DataMap getActivityInstFormValues(String activityInstID) throws BPMException {

        return dataEngine.getActivityInstFormValues(activityInstID, this.getConnectInfo().getUserID());
    }

    @Override
    public void updateActivityHistoryFormValues(String activityHistoryID, DataMap dataMap) throws BPMException {
        dataEngine.updateActivityHistoryFormValues(activityHistoryID, this.getConnectInfo().getUserID(), dataMap);
    }

    @Override
    public DataMap getActivityHistoryFormValues(String activityHistoryID) throws BPMException {
        return dataEngine.getActivityHistoryFormValues(activityHistoryID, this.getConnectInfo().getUserID());
    }

    @Override
    public void updateActivityInstFormValues(String activityInstID, DataMap dataMap) throws BPMException {
        dataEngine.updateActivityInstFormValues(activityInstID, this.getConnectInfo().getUserID(), dataMap);
    }

    @Override
    public DataMap getProcessInstFormValues(String processInstId) throws BPMException {
        return dataEngine.getProcessInstFormValues(processInstId, this.getConnectInfo().getUserID());
    }

    @Override
    public void updateProcessInstFormValues(String processInstId, DataMap dataMap) throws BPMException {
        dataEngine.updateProcessInstFormValues(processInstId, this.getConnectInfo().getUserID(), dataMap);
    }


    @Override
    public ReturnType display(String activityInstId) throws BPMException {
        try {

            return cacheManager.display(activityInstId);
        } catch (JDSException e) {
            throw new BPMException(e);
        }
    }

    @Override
    public ReturnType addPersonTagToHistory(String activityInstHistoryID, ActivityInstHistoryAtt tagName, Map<RightCtx, Object> ctx) throws BPMException {
        try {
            cacheManager.addPersonTagToHistory(activityInstHistoryID, tagName, this.fillInUserID(ctx));

        } catch (JDSException e) {
            throw new BPMException(e);
        }
        return new ReturnType(ReturnType.MAINCODE_SUCCESS);

    }

    @Override
    public ReturnType deletePersonTagToHistory(String activityInstHistoryID, ActivityInstHistoryAtt tagName, Map<RightCtx, Object> ctx) throws BPMException {
        try {
            cacheManager.deletePersonTagToHistory(activityInstHistoryID, tagName, this.fillInUserID(ctx));
        } catch (JDSException e) {
            throw new BPMException(e);
        }
        return new ReturnType(ReturnType.MAINCODE_SUCCESS);

    }

    @Override
    public ActivityDef getFirstActivityDefInProcess(String processDefVersionId) throws BPMException {
        try {
            return cacheManager.getFirstActivityDefInProcess(processDefVersionId);
        } catch (JDSException e) {
            throw new BPMException(e);
        }

    }

    @Override
    public void setOrgManager(OrgManager orgManager) {

    }

    @Override
    public FileEngine getfileEngine() {
        return this.fileEngine;
    }

    // ==================== ARCH-002 扩展方法实现 ====================

    @Override
    public ProcessDef saveProcessDef(Map<String, Object> processData, Map<RightCtx, Object> ctx) throws BPMException {
        ctx = this.fillInUserID(ctx);
        try {
            // 通过CtBPMCacheManager委托到服务端的流程定义保存
            // 客户端模式：通过ESB SDK发送到AIServer的WorkflowEngineImpl
            return cacheManager.saveProcessDef(processData);
        } catch (JDSException e) {
            throw new BPMException(e);
        }
    }

    @Override
    public net.ooder.common.ReturnType deleteProcessDef(String processDefId, Map<RightCtx, Object> ctx) throws BPMException {
        ctx = this.fillInUserID(ctx);
        try {
            // ★ 2026-11-21（D-01）：服务端删除需要操作者 personId（null 会抛“person ID:null”），
            //   从 ctx 透传当前用户，避免删除链路因缺少操作者身份而失败。
            Object uid = ctx == null ? null : ctx.get(RightCtx.USERID);
            String personId = uid == null ? null : String.valueOf(uid);
            return cacheManager.deleteProcessDef(processDefId, personId);
        } catch (JDSException e) {
            throw new BPMException(e);
        }
    }

    @Override
    public String exportProcessDefYaml(String processDefId) throws BPMException {
        try {
            return cacheManager.exportProcessDefYaml(processDefId);
        } catch (JDSException e) {
            throw new BPMException(e);
        }
    }

    @Override
    public ProcessDef importProcessDefYaml(String yaml) throws BPMException {
        // ARCH-002: YAML解析在客户端完成，然后委托cacheManager.saveProcessDef
        // 避免在CtBPMCacheManager中引入YAML库依赖
        try {
            // 解析YAML为Map，然后调用saveProcessDef
            Map<String, Object> processData = parseYamlToMap(yaml);
            return cacheManager.saveProcessDef(processData);
        } catch (JDSException e) {
            throw new BPMException(e);
        }
    }

    /**
     * ARCH-002: 将YAML字符串解析为Map
     * 使用简单的YAML解析，不引入jackson-dataformat-yaml依赖
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> parseYamlToMap(String yaml) throws JDSException {
        // 通过ESB委托给服务端ProcessDefManagerService进行YAML解析
        Object service = EsbUtil.parExpression("$ProcessDefManagerService");
        if (service != null) {
            try {
                // 先尝试调用服务端的importProcessDefYaml方法
                java.lang.reflect.Method method = service.getClass().getMethod("importProcessDefYaml", String.class);
                Object result = method.invoke(service, yaml);
                if (result instanceof ProcessDef) {
                    return null; // 直接返回ProcessDef，不需要再saveProcessDef
                }
                if (result instanceof Map) {
                    return (Map<String, Object>) result;
                }
            } catch (Exception e) {
                throw new JDSException("ARCH-002 parseYamlToMap failed: " + e.getMessage());
            }
        }
        throw new JDSException("ARCH-002: ProcessDefManagerService not available for YAML parsing");
    }

    @Override
    public List<String> getCapabilities() throws BPMException {
        try {
            return cacheManager.getCapabilities();
        } catch (JDSException e) {
            throw new BPMException(e);
        }
    }

    @Override
    public ReturnType transferActivity(String activityInstId, List<String> performers, Map<RightCtx, Object> ctx) throws BPMException {
        ctx = this.fillInUserID(ctx);
        try {
            return cacheManager.transferActivity(activityInstId, performers, ctx);
        } catch (JDSException e) {
            throw new BPMException(e);
        }
    }

    private Map<RightCtx, Object> fillInUserID(Map ctx) {
        Map result = ctx;
        if (result == null) {
            result = new HashMap();
        }

        // ★★ 多用户隔离(2026-09-02): 若调用方已显式注入真实 USERID(非空且非占位符 system),
        // 则优先保留, 使 BPM 查询/操作可按指定用户(如 org 人员 personId)执行, 而非一律被
        // 覆盖成系统连接用户(app_admin) — 这是"多用户数据隔离"的关键透传。
        // 否则按原逻辑回落: JDS 会话已建立真实 userID 时用之, 未登录则兜底 "system"。
        String callerUserId = null;
        Object existing = result.get(RightCtx.USERID);
        if (existing != null) {
            callerUserId = String.valueOf(existing);
        }
        boolean callerExplicit = callerUserId != null && !callerUserId.isEmpty() && !"system".equals(callerUserId);
        if (callerExplicit) {
            return result;
        }

        // ★ P1-3: 防御性填充 — 仅当 JDS 会话已建立真实 userID 时才覆盖,
        // 否则保留调用方(如 ProcessDefProxyController.buildContext)注入的 system 用户ID,
        // 避免 fillInUserID 把 "system" 覆盖成 null 导致认证上下文缺失。
        try {
            String sessionUserId = this.getJdsClient().getConnectInfo().getUserID();
            if (sessionUserId != null && !sessionUserId.isEmpty()) {
                result.put(RightCtx.USERID, sessionUserId);
            } else if (!result.containsKey(RightCtx.USERID)) {
                // 会话未登录且调用方未注入 USERID — 兜底为 "system"
                result.put(RightCtx.USERID, "system");
            }
        } catch (Exception e) {
            // JDS 会话未连接 — 保留调用方注入的 USERID, 兜底 "system"
            if (!result.containsKey(RightCtx.USERID)) {
                result.put(RightCtx.USERID, "system");
            }
        }
        return result;
    }

    /**
     * EngineOrchestrator — ARCH-002 Phase 3: 统一协调 dataEngine + fileEngine 的流程驱动操作。
     *
     * <p>核心职责：</p>
     * <ul>
     *   <li>封装流程生命周期事件的双引擎协调（routeTo/routeBack/completeProcessInst）</li>
     *   <li>封装上下文压缩/合并/恢复/分裂的双引擎协调</li>
     *   <li>封装文件目录克隆/合并的双引擎协调（splitActivityInst/combineActivityInsts 供未来调用方使用）</li>
     *   <li>统一异常降级，单引擎失败不影响另一引擎</li>
     * </ul>
     */
    public class EngineOrchestrator {

        private final DataEngine dataEngine;
        private final FileEngine fileEngine;
        private final WorkflowClientService workflowClient;

        public EngineOrchestrator(DataEngine dataEngine, FileEngine fileEngine,
                                  WorkflowClientService workflowClient) {
            this.dataEngine = dataEngine;
            this.fileEngine = fileEngine;
            this.workflowClient = workflowClient;
        }

        /** completeProcessInst — 双引擎同步完成 + 上下文归档 */
        public ReturnType completeProcessInst(String processInstId, Map<RightCtx, Object> ctx) throws BPMException {
            // ★ 引擎层统一处理：知识归档 + VFS 归档
            try { dataEngine.archiveKnowledge(processInstId); } catch (Exception e) { /* 降级 */ }
            try { fileEngine.archiveVfsFolder(processInstId); } catch (Exception e) { /* 降级 */ }
            // 双引擎完成
            ReturnType dataResult = dataEngine.completeProcessInst(processInstId, ctx);
            ReturnType fileResult = fileEngine.completeProcessInst(processInstId, ctx);
            return combineResult(dataResult, fileResult);
        }

        /** splitActivityInst — 双引擎分裂 + 上下文分裂 + 文件目录克隆（供未来调用方使用） */
        public ReturnType splitActivityInst(String activityInstId, String[] subActivityInstIds,
                                            Map<RightCtx, Object> ctx) throws BPMException {
            try {
                ActivityInst act = workflowClient.getActivityInst(activityInstId);
                String processInstId = act.getProcessInstId();
                String srcActivityId = activityInstId;
                // ★ 引擎层统一处理：上下文分裂
                try { dataEngine.splitActivityContext(processInstId, srcActivityId, subActivityInstIds); }
                catch (Exception e) { /* 降级 */ }
                // ★ 引擎层统一处理：文件目录克隆
                for (String subActivityId : subActivityInstIds) {
                    try { fileEngine.cloneActivityFolder(processInstId, srcActivityId, subActivityId); }
                    catch (Exception e) { /* 降级 */ }
                }
            } catch (Exception e) { /* 降级 */ }
            // 双引擎分裂
            ReturnType dataResult = dataEngine.splitActivityInst(activityInstId, subActivityInstIds, ctx);
            ReturnType fileResult = fileEngine.splitActivityInst(activityInstId, subActivityInstIds, ctx);
            return combineResult(dataResult, fileResult);
        }

        /** combineActivityInsts — 双引擎合并 + 上下文合并 + 文件目录合并（供未来调用方使用） */
        public ReturnType combineActivityInsts(String[] activityInstIds, Map<RightCtx, Object> ctx) throws BPMException {
            try {
                ActivityInst act = workflowClient.getActivityInst(activityInstIds[0]);
                String processInstId = act.getProcessInstId();
                String destActivityId = "merged_" + System.currentTimeMillis();
                // ★ 引擎层统一处理：上下文合并 + 文件目录合并
                try { dataEngine.mergeActivityContexts(processInstId, activityInstIds); } catch (Exception e) { /* 降级 */ }
                try { fileEngine.mergeActivityFolders(processInstId, activityInstIds, destActivityId); } catch (Exception e) { /* 降级 */ }
            } catch (Exception e) { /* 降级 */ }
            // 双引擎合并
            ReturnType dataResult = dataEngine.combineActivityInsts(activityInstIds, ctx);
            ReturnType fileResult = fileEngine.combineActivityInsts(activityInstIds, ctx);
            return combineResult(dataResult, fileResult);
        }

        /** routeBack — 双引擎退回 + 上下文恢复 */
        public ReturnType routeBack(String activityInstId, String activityInstHistoryId,
                                    Map<RightCtx, Object> ctx) throws BPMException {
            try {
                ActivityInst act = workflowClient.getActivityInst(activityInstId);
                String processInstId = act.getProcessInstId();
                // ★ 引擎层统一处理：上下文恢复
                try {
                    Map<String, Object> restored = dataEngine.restoreContext(processInstId, activityInstHistoryId);
                    if (restored != null && !restored.isEmpty()) {
                        dataEngine.writeSceneContext(processInstId, "activity", activityInstId, restored);
                    }
                } catch (Exception e) { /* 降级 */ }
            } catch (Exception e) { /* 降级 */ }
            // 双引擎退回
            ReturnType dataResult = dataEngine.routeBack(activityInstId, activityInstHistoryId, ctx);
            ReturnType fileResult = fileEngine.routeBack(activityInstId, activityInstHistoryId, ctx);
            return combineResult(dataResult, fileResult);
        }

        /** routeTo — 双引擎路由 + 上下文压缩 + 历史快照 */
        public ReturnType routeTo(String activityInstId, String activityDefId,
                                  Map<RightCtx, Object> ctx) throws BPMException {
            try {
                ActivityInst act = workflowClient.getActivityInst(activityInstId);
                String processInstId = act.getProcessInstId();
                // ★ 引擎层统一处理：上下文压缩 + 历史快照
                try {
                    Map<String, Object> currentContext = dataEngine.buildFullContext(processInstId, activityInstId);
                    if (currentContext != null && !currentContext.isEmpty()) {
                        dataEngine.compressActivityContext(processInstId, activityInstId, currentContext);
                        dataEngine.saveHistorySnapshot(processInstId, "hist_" + System.currentTimeMillis(), currentContext);
                    }
                } catch (Exception e) { /* 降级 */ }
            } catch (Exception e) { /* 降级 */ }
            // 双引擎路由
            ReturnType dataResult = dataEngine.routeTo(activityInstId, activityDefId, ctx);
            ReturnType fileResult = fileEngine.routeTo(activityInstId, activityDefId, ctx);
            return combineResult(dataResult, fileResult);
        }

        private ReturnType combineResult(ReturnType dataResult, ReturnType fileResult) {
            if (dataResult == null || fileResult == null) return new ReturnType(ReturnType.MAINCODE_FAIL);
            if (dataResult.getMainCode() != ReturnType.MAINCODE_SUCCESS
                || fileResult.getMainCode() != ReturnType.MAINCODE_SUCCESS) {
                return new ReturnType(ReturnType.MAINCODE_FAIL);
            }
            return new ReturnType(ReturnType.MAINCODE_SUCCESS);
        }
    }

}
