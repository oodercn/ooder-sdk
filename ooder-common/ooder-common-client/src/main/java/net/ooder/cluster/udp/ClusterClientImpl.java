/**
 * $RCSfile: ClusterClientImpl.java,v $
 * $Revision: 1.0 $
 * $Date: 2025/08/25 $
 * <p>
 * Copyright (c) 2025 ooder.net
 * </p>
 * <p>
 * Company: ooder.net
 * </p>
 * <p>
 * License: MIT License
 * </p>
 */
package net.ooder.cluster.udp;

import net.ooder.common.ConfigCode;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import net.ooder.cluster.ServerBeanManager;
import net.ooder.cluster.ServerNode;
import net.ooder.cluster.ServerNodeList;
import net.ooder.cluster.registry.ServiceAddressRegistry;
import net.ooder.cluster.event.ClusterEventControl;
import net.ooder.cluster.event.ServerEvent;
import net.ooder.common.*;
import net.ooder.common.logging.Log;
import net.ooder.common.logging.LogFactory;
import net.ooder.config.AppConfig;
import net.ooder.config.CApplication;
import net.ooder.config.JDSConfig;
import net.ooder.config.UserBean;
import net.ooder.org.Person;
import net.ooder.org.PersonNotFoundException;
import net.ooder.server.JDSServer;
import net.ooder.server.OrgManagerFactory;
import net.ooder.server.ServerStatus;
import net.ooder.server.SubSystem;
import net.ooder.web.EsbHttpClients;
import net.ooder.server.ct.CtSubSystem;
import org.apache.http.client.fluent.Async;
import org.apache.http.client.fluent.Content;
import org.apache.http.client.fluent.Request;
import org.apache.http.concurrent.FutureCallback;
import org.xml.sax.InputSource;

import java.io.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Future;

public class ClusterClientImpl implements ClusterClient {

    private UDPClient udpClient;

    private static final String SYSCODE = "SYSCODE";


    private Map<String, SubSystem> systemInfoCache = new HashMap<String, SubSystem>();

    private List<String> systemIds;

    // 注册的应用和ServerBean的Map
    private static Map<ConfigCode, ServerNodeList> serverNodeListMap = new HashMap<ConfigCode, ServerNodeList>();

    public static final String APPLICATION_GETALLSYSTEMURL = "/api/sys/GetAllSystemInfo";

    public static final String APPLICATION_GETSYSTEMSTATUS = "/api/sys/getAllSystemStatus";

    public static final String APPLICATION_GETSERVERS = "/api/sys/GetAllSystemBeanList";

    public static final String APPLICATION_GETAPPCONFIG = "/api/sys/GetAppLications";

    public static final String APPLICATION_CONFIGFILE_NAME = "application_config.xml";

    public static final String APPLICATION_SERVERCONFIG_NAME = "server_config.xml";

    public static final String GetSubSystemInfoURL = "/api/sys/getSubSystemInfo";

    private Long lasterUpdateTime;

    Map<String, ServerStatus> statusMap = new HashMap<String, ServerStatus>();

    private static final Log logger = LogFactory.getLog(JDSConstants.CONFIG_KEY, ClusterClientImpl.class);

    /**
     * 安全获取Server URL，避免NPE
     */
    private static String getServerUrlSafely() {
        try {
            if (UserBean.getInstance() != null) {
                String serverUrl = UserBean.getInstance().getServerUrl();
                return (serverUrl != null && !serverUrl.isEmpty()) ? serverUrl : null;
            }
        } catch (Exception e) {
            logger.warn("[getServerUrlSafely] Failed to get server URL: " + e.getMessage());
        }
        return null;
    }

    // 注册的应用及其配置信息的Map
    private static ConcurrentMap<ConfigCode, CApplication> applicationMap = new ConcurrentHashMap<ConfigCode, CApplication>();

    private static ConcurrentMap<String, CApplication> sysCodeApplicationMap = new ConcurrentHashMap<String, CApplication>();


    public ClusterClientImpl() {
        udpClient = UDPClient.getInstance();
    }

    @Override
    public void start() {
        ConfigCode configName = UserBean.getInstance().getConfigName();
        logger.info("ClusterClientImpl.start() - configName = " + configName + ", isClient = " + (configName == ConfigCode.client));
        // ★ 自托管节点（bpm-server 等）：不加入旧版 UDP 集群注册表（节点由新版 cluster 管理面管理，
        //   且 initCluster() 依赖集群库 RO_SYS/RO_SYSORG，自托管节点不持有），但仍必须完成
        //   ClusterClient 登录认证 —— UDPClient.login() → ajaxlogin() → serverUrl + /api/sys/syslogin。
        //   登录成功后：isLogin()=true、getUser()≠null，GetJDSClient.perform() 才能为尚无 ConnectInfo
        //   的会话补全当前环境认证；JDSServer.getCurrServerBean() 也能走已注册节点分支。
        //   login(true) 为异步（延迟 2s 后发起，并在失败时按 10s 重试直到本节点端口监听就绪）。
        //   aiserver 的 configName 为 cluster，仍走原有集群初始化逻辑，不受影响。
        if (configName == null || configName.equals(ConfigCode.bpm)) {
            if (configName == null) {
                UserBean.getInstance().setConfigName(ConfigCode.bpm);
            }
            // ★ 自托管节点仍需拉取集群子系统列表（aiserver 9004 的 /api/sys/*）：
            //   - systemInfoCache 提供各子系统（含 org/vfs/bpm）的服务地址与端口；
            //   - syncSubSystemServiceUrls() 把地址注入 ServiceAddressRegistry，
            //     使 Org*API / VFS*API 等 ESB Server 型 bean 的远程代理打到对应子系统节点，
            //     而不是回退到全局 user.serverUrl。
            //   拉取失败不致命（登录仍继续，地址回退字面量）。
            logger.info("ClusterClientImpl.start() - self-hosted node (" + UserBean.getInstance().getConfigName()
                    + "): pull cluster subsystem list then activate local login");
            // ★ 地址注入先于 initCluster：syncSubSystemServiceUrls 内部自带集群兜底拉取，
            //   避免 initCluster（本地 DB 分支等）异常/卡住时地址注入缺失。
            syncSubSystemServiceUrls();
            try {
                initCluster();
            } catch (Throwable t) {
                logger.warn("[ClusterClient] initCluster failed (non-fatal): " + t.getMessage());
            }
            login(true);
            return;
        }
        if (!configName.equals(ConfigCode.client)) {
            logger.info("ClusterClientImpl.start() - NOT client mode, initializing cluster...");
            // ★ 所有节点统一对齐 cluster 返回的地址：子系统列表（含 org/vfs/bpm 及各服务地址端口）
            //   注入 ServiceAddressRegistry，使本进程内 Org*API / VFS*API / BPM*API 等
            //   ESB Server 型远程代理以 cluster 为准（而非静态 user.serverUrl 或本地实现）。
            //   先于 initCluster 执行（sync 自带集群兜底拉取）。
            syncSubSystemServiceUrls();
            try {
                initCluster();
            } catch (JDSException e) {
                e.printStackTrace();
            }
            // ★ 2026-09-03: 拆分节点（org/bpm/vfs-store/vfs-namenode/lucene/knowledge 等自托管成员）
            //   不再启动旧版 UDP 收包线程（udpClient.start()）：其 receive 循环在 Socket closed 时
            //   自动 reboot → 反复触发本 start()（5s 循环噪音），而登录/子系统地址/VFS·BPM 事件已
            //   统一走 HTTP + MQTT，旧 UDP 通道在拆分拓扑已无消费方（与 bpm 分支不再维护 UDP 收包一致）。
            //   仅集群管理面（cluster/aiserver）保留旧 UDP 收包；或显式 -Djds.udp-receive-enabled=true 开启。
            boolean legacyUdpReceive = configName.equals(ConfigCode.cluster)
                    || configName.equals(ConfigCode.aiserver)
                    || Boolean.getBoolean("jds.udp-receive-enabled");
            if (legacyUdpReceive) {
                new Thread() {
                    @Override
                    public void run() {
                        udpClient.start();
                    }
                }.start();
            }
        } else {
            logger.info("ClusterClientImpl.start() - client mode detected, skipping cluster initialization");
        }
    }

    @Override
    public UDPClient getUDPClient() {
        return UDPClient.getInstance();
    }

    synchronized void initCluster() throws JDSException {
        this.systemIds = new ArrayList<String>();
        if (!UserBean.getInstance().getConfigName().equals(ConfigCode.cluster)) {
            systemIds = this.getRemoteAllSystem();
            List<CApplication> applications = this.getRemoteAppLications();
            for (CApplication application : applications) {
                applicationMap.put(ConfigCode.fromType(application.getConfigCode()), application);
                // ★ 2026-08-30: 原实现重复拉取 getRemoteServerNodeList 两次(第2次可能失败返回空),
                //   导致 serverNodeListMap 存入空列表 → initRemoteSystemConfig 连锁 NPE。复用第一次结果。
                ServerNodeList beanList = this.getRemoteServerNodeList(ConfigCode.fromType(application.getConfigCode()));
                if (beanList != null) {
                    serverNodeListMap.put(ConfigCode.fromType(application.getConfigCode()), beanList);
                }
            }
        } else {
            List<SubSystem> eisystems = OrgManagerFactory.getInstance().getSystems();
            for (SubSystem subSystem : eisystems) {

                if (subSystem != null && subSystem.getSysId() != null) {
                    systemInfoCache.put(subSystem.getSysId(), new CtSubSystem(subSystem));
                    systemIds.add(subSystem.getSysId());
                }

            }
        }
        for (String systemId : systemIds) {
            SubSystem system = this.getRemoteSystem(systemId);
            try {
                if (system != null) {
                    logger.info("initSubSystem cluster configname[" + system.getName() + "]");
                    Map eventContext = new HashMap();
                    eventContext.put(SYSCODE, system.getSysId());
                    //如果是本地应用则总本地装载配额制
                    if (UserBean.getInstance().getConfigName().equals(ConfigCode.cluster)) {
                        CApplication application = applicationMap.get(system.getConfigname());
                        if (application == null) {
                            application = initSubSystem(system);
                            if (application != null) {
                                applicationMap.put(system.getConfigname(), application);
                            } else {
                                throw new JDSException("Application '" + system.getConfigname() + "' not found!", JDSException.ACTIVITYDEFINITIONERROR);
                            }
                        } else {
                            initSubSystem(system);
                        }
                        sysCodeApplicationMap.put(system.getSysId(), application);
                    } else {
                        // ★ 2026-08-31 loop修复: configname 可能为 null(枚举未覆盖的 CONFIGNAME
                        //   反序列化失败) → applicationMap(ConcurrentHashMap) 以 null 为 key 抛 NPE
                        //   → JDSServer 构造失败 → getInstance() 反复重建 → GetJDSClient 循环失败。
                        ConfigCode configname = system.getConfigname();
                        if (configname == null) {
                            configname = ConfigCode.fromType(system.getSysId());
                        }
                        initRemoteSystemConfig(configname, system);
                        CApplication application = (configname != null) ? applicationMap.get(configname) : null;
                        if (application != null) {
                            sysCodeApplicationMap.put(system.getSysId(), application);
                        }
                    }
                    systemInfoCache.put(system.getSysId(), system);
                } else {
                    logger.error("getRemoteSystem error systemId[" + systemId + "]");
                }

            } catch (JDSException e) {
                logger.error("initSubSystem error configname[" + system.getConfigname() + "]");
            }

        }

    }

    /**
     * 获取指定应用的配置文件字符串
     *
     * @param sysCode 应用代码
     * @return 配置文件字符串
     */
    public String getApplicationConfig(String sysCode) throws JDSException {
        File appHome = new File(JDSConfig.Config.applicationHome().getAbsolutePath() + File.separator + sysCode);
        if (appHome.exists()) {
            File appConfigFile = new File(appHome, APPLICATION_CONFIGFILE_NAME);

            if (appConfigFile.exists()) {
                BufferedReader br = null;
                try {
                    br = new BufferedReader(new InputStreamReader(new FileInputStream(appConfigFile), "utf-8"));
                    StringBuffer sb = new StringBuffer();
                    String str;
                    while ((str = br.readLine()) != null) {
                        sb.append(str);
                    }
                    String xml = sb.toString();

                    return xml;
                } catch (IOException fnfe) {
                    logger.error("Load config file for application " + sysCode + " fail.", fnfe);
                    // 获取应用的配置文件时发生错误。
                    throw new JDSException("ErrorCannotGetAppConfig");
                } finally {
                    if (br != null) {
                        try {
                            br.close();
                        } catch (IOException ioe) {
                            // ignore it
                        }
                    }
                }
            }
        }
        return null;
    }

    private List<CApplication> getRemoteAppLications() throws JDSException {
        String url = APPLICATION_GETAPPCONFIG;
        String serverUrl = getServerUrlSafely();
        if (serverUrl == null) {
            logger.warn("[getRemoteAppLications] Server URL not configured, returning empty list");
            return new ArrayList<>();
        }
        final Request request = Request.Post(serverUrl + url);
        Future<Content> future = Async.newInstance().use(EsbHttpClients.executor()).execute(request, new FutureCallback<Content>() {
            public void failed(final Exception ex) {
                ex.printStackTrace();
            }

            public void completed(final Content content) {
            }

            public void cancelled() {
            }
        });

        List<CApplication> applications = new ArrayList<CApplication>();
        String json = "";
        try {
            json = future.get().asString();
            JSONObject jsonObj = JSONObject.parseObject(json);
            Integer status = Integer.valueOf(jsonObj.get("requestStatus").toString());
            if (status == 0) {
                String data = jsonObj.getString("data");
                applications = JSONArray.parseArray(data, CApplication.class);
            } else {
                throw new JDSException("无法获取应用配置信息");
            }

        } catch (Exception e) {
            throw new JDSException("无法获取应用配置信息");
        }

        return applications;
    }


    private List<String> getRemoteAllSystem() throws JDSException {
        String url = APPLICATION_GETALLSYSTEMURL;
        String serverUrl = getServerUrlSafely();
        if (serverUrl == null) {
            logger.warn("[getRemoteAllSystem] Server URL not configured, returning empty list");
            return new ArrayList<>();
        }
        logger.info("getRemoteAllSystem:" + serverUrl + url);
        final Request request = Request.Post(serverUrl + url);
        Future<Content> future = Async.newInstance().use(EsbHttpClients.executor()).execute(request, new FutureCallback<Content>() {
            public void failed(final Exception ex) {
                ex.printStackTrace();
            }

            public void completed(final Content content) {
            }

            public void cancelled() {

            }
        });

        List<String> systems = new ArrayList<String>();
        String json = "";
        try {
            // ★ 2026-11-26（T-13）：原 future.get() 无超时。集群管理面（aiserver）不响应时
            //   该调用会永久阻塞；它发生在 JDSServer 单例构造内并持有单例锁，
            //   导致所有 HTTP 请求（含 /api/v1/auth/login）一起挂死。
            //   同类调用见本文件 627 行的 10s 超时先例，这里取 5s。
            json = future.get(5, java.util.concurrent.TimeUnit.SECONDS).asString();
            JSONObject jsonObj = JSONObject.parseObject(json);
            Integer status = Integer.valueOf(jsonObj.get("requestStatus").toString());
            if (status == 0) {
                String data = jsonObj.getString("data");
                List<CtSubSystem> eisystems = JSONArray.parseArray(data, CtSubSystem.class);
                for (SubSystem subSystem : eisystems) {
                    systemInfoCache.put(subSystem.getSysId(), subSystem);
                    systems.add(subSystem.getSysId());
                }
            } else {
                throw new JDSException("无法获取系统信息");
            }

        } catch (Exception e) {
            e.printStackTrace();
            throw new JDSException("无法获取系统信息" + serverUrl + url);
        }

        return systems;
    }

    void initRemoteSystemConfig(ConfigCode appCode, SubSystem system) throws JDSException {
        ServerNodeList serverBeanList = serverNodeListMap.get(appCode);
        if (serverBeanList == null) {
            serverBeanList = this.getRemoteServerNodeList(appCode);
            if (serverBeanList == null) {
                serverBeanList = new ServerNodeList();
            }
            serverNodeListMap.put(appCode, serverBeanList);
        }
        // ★ 2026-08-30 loop修复: esbBeanMap 可能为 null(远端响应未反序列化该字段),
        //   直接 getEsbBeanMap().keySet() 抛 NPE → JDSServer 构造失败 → instance 永空 →
        //   每次 getInstance() 重建 → GetJDSClient 拿不到 JDSServer → EmptyStackException 重试循环。
        Map<String, ServerNode> esbBeanMap = serverBeanList.getEsbBeanMap();
        if (esbBeanMap == null) {
            esbBeanMap = new ConcurrentHashMap<>();
            serverBeanList.setEsbBeanMap(esbBeanMap);
        }
        if (!esbBeanMap.containsKey(system.getSysId())) {
            esbBeanMap.put(system.getSysId(), new ServerNode(system));
        }
    }

    /**
     * ★ 将集群子系统列表（含各子系统服务地址/端口）注入 ServiceAddressRegistry，
     *   使 ESB Server 型 bean（Org*API / VFS*API）的远程代理按「子系统地址」分路，
     *   而不是回退到全局 user.serverUrl。参照 VFS 模式：VFSDiskServiceAPI/VFSClientServiceAPI
     *   此前由 aiserver 静态配置指向 5342，现改为从 subsystem 列表动态解析（vfs 子系统 URL）。
     */
    private void syncSubSystemServiceUrls() {
        try {
            if (systemInfoCache == null || systemInfoCache.isEmpty()) {
                // ★ 兜底：直接从集群管理面拉取子系统列表（不依赖 initCluster 的本地/远端分支差异）。
                //   保证所有节点（含 aiserver cluster 分支 / org-server / studio）都以
                //   cluster 返回的地址对齐，而不是各自静态配置。
                //   带重试：节点自身 Web 层可能尚未就绪（如 aiserver 启动早期自调返回 404）。
                for (int i = 0; i < 3 && (systemInfoCache == null || systemInfoCache.isEmpty()); i++) {
                    try {
                        List<String> sysIds = getRemoteAllSystem();
                        if (sysIds != null && !sysIds.isEmpty()) {
                            break;
                        }
                    } catch (Throwable t) {
                        logger.warn("[ClusterClient] syncSubSystemServiceUrls 兜底拉取子系统第" + (i + 1) + "次失败: " + t.getMessage());
                    }
                    if (i < 2) {
                        try {
                            Thread.sleep(3000);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                }
                if (systemInfoCache == null || systemInfoCache.isEmpty()) {
                    logger.warn("[ClusterClient] syncSubSystemServiceUrls skip: 集群未返回子系统列表");
                    return;
                }
            }
            for (SubSystem system : systemInfoCache.values()) {
                if (system == null || system.getUrl() == null || system.getUrl().trim().isEmpty()) {
                    continue;
                }
                String sysId = system.getSysId();
                String conf = system.getConfigname() != null ? system.getConfigname().getType() : sysId;
                String url = system.getUrl().trim();
                if (sysId == null || conf == null) {
                    continue;
                }
                if (sysId.equals("org") || conf.equals("org")) {
                    // org 子系统 → Org*API 远程代理地址（org-server 5332）
                    // ★ beanId 必须与 @EsbBeanAnnotation 的 id 完全一致（EsbFactory.par 按 bean.getId() resolve）：
                    //   OrgWebManager / OrgAdminService / UserService / UserInnerService
                    String[] orgBeans = {"OrgWebManager", "OrgAdminService", "UserService", "UserInnerService"};
                    for (String beanId : orgBeans) {
                        ServiceAddressRegistry.register(beanId, url);
                    }
                    logger.info("[ClusterClient] subsystem org -> Org*API @ " + url);
                } else if (sysId.equals("vfs") || conf.equals("vfs")) {
                    // vfs 子系统 → VFS*API 远程代理地址（vfs-namenode 5342）
                    String[] vfsBeans = {"VFSDiskServiceAPI", "VFSClientServiceAPI"};
                    for (String beanId : vfsBeans) {
                        ServiceAddressRegistry.register(beanId, url);
                    }
                    logger.info("[ClusterClient] subsystem vfs -> VFS*API @ " + url);
                } else if (sysId.equals("vfsstore") || conf.equals("vfsstore")) {
                    // vfsstore 子系统 → VFS 存储 API（vfs-store 5341）
                    ServiceAddressRegistry.register("VFSStoreServiceAPI", url);
                    logger.info("[ClusterClient] subsystem vfsstore -> VFSStoreServiceAPI @ " + url);
                } else if (sysId.equals("bpm") || conf.equals("bpm")) {
                    // bpm 子系统 → BPM 引擎 Server bean 地址（bpm-server 5340）
                    // 注：BPDWebServiceAPI（无显式 id，fillBean 默认取类简单名 "BPDWebServiceAPI"）同属 bpm。
                    String[] bpmBeans = {"IDSClientService", "ProcessDefService", "ProcessInstService",
                            "RightService", "ProcessHistoryService", "FDTService", "BPDWebServiceAPI"};
                    for (String beanId : bpmBeans) {
                        ServiceAddressRegistry.register(beanId, url);
                    }
                    logger.info("[ClusterClient] subsystem bpm -> BPM*API @ " + url);
                }
            }
        } catch (Exception e) {
            logger.warn("[ClusterClient] syncSubSystemServiceUrls failed: " + e.getMessage());
        }
    }

    public void login(final Boolean init) {
        if (init) {
            new Thread() {
                @Override
                public void run() {
                    try {
                        Thread.sleep(2000);
                    } catch (InterruptedException e) {
                        e.printStackTrace();
                    }
                    udpClient.login();
                }
            }.start();
        } else {
            udpClient.login();
        }


    }

    public void login() {
        login(true);
    }

    public void reboot() {
        udpClient.stop();
        new Thread() {
            @Override
            public void run() {
                //  reLoadServer();
                ClusterClientImpl.this.start();
                udpClient.login();
            }
        }.start();


    }


    public void reLoadConfig() {
        try {
            initCluster();
        } catch (JDSException e) {
            e.printStackTrace();
        }
    }


    public List<ServerNode> getAllServer() {
        List<ServerNode> servers = new ArrayList<ServerNode>();
        Map<String, ServerNode> besnmap = getAllServerMap();
        Set<String> keyset = besnmap.keySet();
        for (String key : keyset) {
            ServerNode severBean = besnmap.get(key);
            if (severBean != null) {
                servers.add(besnmap.get(key));
            }

        }
        return servers;
    }

    public ServerNode getServerNodeById(String nodeId) {

        ServerNode node = getAllServerMap().get(nodeId);
        if (node == null) {
            SubSystem subSystem = this.getSystem(nodeId);
            if (subSystem != null) {
                node = new ServerNode(subSystem);
                getAllServerMap().put(nodeId, node);
            }
        }

        return node;
    }

    public ServerNodeList getServerNodeListByConfigCode(ConfigCode code) {
        return serverNodeListMap.get(code);
    }


    private static ServerNodeList getRemoteServerNodeList(ConfigCode code) throws JDSException {
        String url = APPLICATION_GETSERVERS;
        String serverUrl = UserBean.getInstance() != null ? UserBean.getInstance().getServerUrl() : null;
        ServerNodeList serverBeanList = new ServerNodeList();
        if (serverUrl == null || serverUrl.isEmpty()) {
            logger.warn("[getRemoteServerNodeList] Server URL not configured, skipping remote server node list fetch");
            return new ServerNodeList();
        }
        if (code != null) {
            final Request request = Request.Post(serverUrl + url + "?code=" + code.getType());
            Future<Content> future = Async.newInstance().use(EsbHttpClients.executor()).execute(request, new FutureCallback<Content>() {
                public void failed(final Exception ex) {
                    ex.printStackTrace();
                }

                public void completed(final Content content) {
                }

                public void cancelled() {

                }
            });

            try {
                String json = future.get().asString();
                JSONObject jsonObj = JSONObject.parseObject(json);
                Integer status = Integer.valueOf(jsonObj.get("requestStatus").toString());
                if (status == 0) {
                    String data = jsonObj.getString("data");
                    serverBeanList = JSONObject.parseObject(data, ServerNodeList.class);
                } else {
                    throw new JDSException("无法获取应用配置信息");
                }

            } catch (Exception e) {
                throw new JDSException("无法获取应用配置信息");
            }
        }


        return serverBeanList;
    }

    private SubSystem loadRemoteSystem(String systemCode) throws JDSException {
        String url = GetSubSystemInfoURL;
        String serverUrl = UserBean.getInstance() != null ? UserBean.getInstance().getServerUrl() : null;
        if (serverUrl == null || serverUrl.isEmpty()) {
            logger.warn("[loadRemoteSystem] Server URL not configured, skipping remote system load for: " + systemCode);
            return null;
        }
        final Request request = Request.Post(serverUrl + url + "?systemCode=" + systemCode);
        Future<Content> future = Async.newInstance().use(EsbHttpClients.executor()).execute(request);
        SubSystem system = null;
        String json = "";
        try {
            json = future.get(10, java.util.concurrent.TimeUnit.SECONDS).asString();
            JSONObject jsonObj = JSONObject.parseObject(json);
            Integer status = Integer.valueOf(jsonObj.get("requestStatus").toString());
            if (status == 0) {
                String data = jsonObj.getString("data");
                system = JSONObject.parseObject(data, SubSystem.class);

            } else {
                throw new JDSException("无法获取系统信息");
            }

        } catch (java.util.concurrent.TimeoutException e) {
            logger.error("loadRemoteSystem timeout for systemCode: " + systemCode);
            throw new JDSException("获取系统信息超时: " + systemCode);
        } catch (Exception e) {
            throw new JDSException("无法获取系统信息: " + e.getMessage());
        }

        return system;
    }


    public List<SubSystem> getRemoteSystems() {
        List<SubSystem> subSystems = new ArrayList<SubSystem>();
        for (String systemId : this.systemIds) {
            subSystems.add(this.getRemoteSystem(systemId));
        }
        return subSystems;
    }

    public SubSystem getRemoteSystem(String systemId) {
        SubSystem system = this.systemInfoCache.get(systemId);
        if (system == null) {
            try {
                SubSystem remoteSystem = loadRemoteSystem(systemId);
                if (remoteSystem != null) {
                    system = new CtSubSystem(remoteSystem);
                    systemInfoCache.put(systemId, system);
                }

            } catch (JDSException e) {
                e.printStackTrace();
            }
        }
        return system;
    }


    public CApplication initSubSystem(SubSystem system) throws JDSException {
        ConfigCode syscode = system.getConfigname();
        CApplication app = null;
        if (syscode == null) {
            syscode = ConfigCode.fromType(JDSConstants.CONFIG_KEY);
        }
        String path = JDSConfig.Config.applicationHome().getAbsolutePath() + File.separator + syscode.getType();
        File applicationPath = new File(path);
        if (applicationPath.isDirectory()) {
            File applicationConfigFile = new File(applicationPath, APPLICATION_CONFIGFILE_NAME);
            if (applicationConfigFile.exists() && applicationConfigFile.isFile()) {
                try {
                    // Create a Reader to the file to unmarshal from
                    Reader reader = new InputStreamReader(new FileInputStream(applicationConfigFile), "utf-8");
                    InputSource is = new InputSource(reader);
                    AppConfig appConfig = new AppConfig(is);
                    reader.close();
                    app = appConfig.getApplication();
                    app.setConfigPath(system.getConfigname().getType());
                    if (app != null && app.getName() != null) {
                        logger.info("Application " + app.getName() + " loaded.");
                        File applicationServerConfigFile = new File(applicationPath, APPLICATION_SERVERCONFIG_NAME);
                        if (applicationServerConfigFile.exists() && applicationServerConfigFile.isFile()) {
                            ServerNodeList serverBeanList = ServerBeanManager.getEsbBeanList(applicationServerConfigFile.getAbsolutePath(), system);
                            serverNodeListMap.put(ConfigCode.fromType(app.getConfigCode()), serverBeanList);
                            Set<String> it = serverBeanList.getEsbBeanMap().keySet();
                            if (!it.contains(system.getSysId())) {
                                ServerNode serverBean = new ServerNode(system);
                                serverBeanList.getEsbBeanMap().put(system.getSysId(), serverBean);
                            }
                        }
                    }

                } catch (Exception me) {
                    throw new JDSException("Failed to load config file " + applicationConfigFile.getAbsolutePath(), me, JDSException.LOADAPPLICATIONCONFIGERROR);
                }
            } else {
                app = new CApplication();
                app.setConfigCode(syscode.getType());
                app.setName(syscode.getName());
            }


        }
        return app;
    }


    public Map<String, ServerNode> getAllServerMap() {
        Map<String, ServerNode> serverMap = new HashMap<String, ServerNode>();
        Set<ConfigCode> ketSet = serverNodeListMap.keySet();
        for (ConfigCode code : ketSet) {
            ServerNodeList beanList = serverNodeListMap.get(code);
            if (beanList != null) {
                Map<String, ServerNode> beanmap = beanList.getEsbBeanMap();
                // ★ 2026-08-30 loop修复: esbBeanMap 可能为 null(远端响应未反序列化),
                //   putAll(null) 抛 NPE → JDSServer 构造失败 → getInstance() 反复重建。
                if (beanmap != null) {
                    serverMap.putAll(beanmap);
                }
            }
        }
        return serverMap;
    }

    @Override
    public CApplication getApplication(ConfigCode systemCode) {
        return this.applicationMap.get(systemCode);
    }

    @Override
    public Map<ConfigCode, CApplication> getApplicationMap() {
        return applicationMap;
    }

    @Override
    public List<CApplication> getApplications() {
        List<CApplication> applications = new ArrayList<CApplication>();
        Map<ConfigCode, CApplication> besnmap = applicationMap;
        Set<ConfigCode> keyset = besnmap.keySet();
        for (ConfigCode key : keyset) {
            CApplication application = besnmap.get(key);
            if (application != null) {
                applications.add(besnmap.get(key));
            }
        }
        return applications;
    }

    @Override
    public SubSystem getSystem(String systemCode) {
        return this.getRemoteSystem(systemCode);
    }

    @Override
    public List<SubSystem> getAllSystem() {
        return getRemoteSystems();
    }

    @Override
    public synchronized SystemStatus getSystemStatus(String systemCode) {
        try {
            String url = APPLICATION_GETSYSTEMSTATUS;
            if (lasterUpdateTime == null || System.currentTimeMillis() - lasterUpdateTime > 60 * 1000) {
                statusMap.clear();
                String serverUrl = getServerUrlSafely();
                if (serverUrl == null) {
                    logger.warn("[getSystemStatus] Server URL not configured, returning OFFLINE status");
                    return SystemStatus.OFFLINE;
                }
                Request request = Request.Post(serverUrl + url + "?sysCode=" + systemCode);
                Future<Content> future = Async.newInstance().use(EsbHttpClients.executor()).execute(request);
                String json = future.get().asString();
                JSONObject jsonObj = JSONObject.parseObject(json);
                Integer status = Integer.valueOf(jsonObj.get("requestStatus").toString());
                if (status == 0) {
                    String data = jsonObj.getString("data");
                    List<ServerStatus> serverStatusList = JSONArray.parseArray(data, ServerStatus.class);
                    for (ServerStatus serverStatus : serverStatusList) {
                        statusMap.put(serverStatus.getId(), serverStatus);
                    }
                }
                lasterUpdateTime = System.currentTimeMillis();
            }
        } catch (Exception e) {
            logger.error("getSystemStatus  sysCoxde");
            e.printStackTrace();
        }
        ServerStatus serverStatus = statusMap.get(systemCode);
        if (serverStatus != null) {
            return serverStatus.getStatus();
        }


        return SystemStatus.OFFLINE;// 脱机
    }

    @Override
    public Person getAdminPerson(String systemCode) {
        try {
            Person person = null;
            UserBean userBean = UserBean.getInstance();
            if (systemCode == null || systemCode.equals(UserBean.getInstance().getSystemCode()) || !isLogin()) {
                person = new LocalPerson(userBean.getUsername(), userBean.getUsername());
            } else if (this.getSystem(systemCode) != null) {
                String adminId = this.getSystem(systemCode).getAdminId();
                if (adminId != null) {
                    person = OrgManagerFactory.getOrgManager().getPersonByAccount(adminId);
                } else {
                    person = OrgManagerFactory.getOrgManager().getPersonByAccount(this.getSystem(systemCode).getSysId() + this.getSystem(systemCode).getName());
                }
            }
            return person;
        } catch (PersonNotFoundException e) {
            // TODO Auto-generated catch block
            e.printStackTrace();
        }
        return null;
    }

    /**
     * 获取指定应用的服务器配置文件字符串
     *
     * @param sysCode 应用代码
     * @return 配置文件字符串
     */
    public String getServerConfig(String sysCode) throws JDSException {
        File appHome = new File(JDSConfig.Config.applicationHome().getAbsolutePath() + File.separator + sysCode);
        File appConfigFile = new File(appHome, APPLICATION_SERVERCONFIG_NAME);
        BufferedReader br = null;
        try {
            br = new BufferedReader(new InputStreamReader(new FileInputStream(appConfigFile), "utf-8"));
            StringBuffer sb = new StringBuffer();
            String str;
            while ((str = br.readLine()) != null) {
                sb.append(str);
            }
            String xml = sb.toString();
            return xml;
        } catch (IOException fnfe) {
            logger.error("Load config file for application " + sysCode + " fail.", fnfe);
            // 获取应用的配置文件时发生错误。
            throw new JDSException("ErrorCannotGetAppConfig");
        } finally {
            if (br != null) {
                try {
                    br.close();
                } catch (IOException ioe) {
                    // ignore it
                }
            }
        }
    }

    public void updateTaskStatus(String id, String readed) {


    }


    public boolean isLogin() {
        if (udpClient != null && udpClient.isLogin) {
            return true;
        }
        return false;
    }


    public boolean send(String msgStr) {
        return udpClient.send(msgStr);
    }

    @Override
    public void stop() {
        udpClient = UDPClient.getInstance();
        new Thread() {
            @Override
            public void run() {
                udpClient.stop();
            }
        }.start();

    }

    private void fireSeverEvent(SubSystem server, ServerEventEnums eventID, Map eventContext) {
        try {

            ServerEvent event = new ServerEvent(server, eventID, JDSServer.getInstance().getCurrServerBean().getId());
            event.setContextMap(eventContext);
            ClusterEventControl.getInstance().dispatchEvent(event);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

}
