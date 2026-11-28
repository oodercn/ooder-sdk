/**
 * $RCSfile: GetJDSClient.java,v $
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
package net.ooder.client;

import net.ooder.annotation.EsbBeanAnnotation;
import net.ooder.common.ConfigCode;
import net.ooder.common.ContextType;
import net.ooder.common.JDSConstants;
import net.ooder.common.JDSException;
import net.ooder.common.expression.function.AbstractFunction;
import net.ooder.common.logging.Log;
import net.ooder.common.logging.LogFactory;
import net.ooder.common.md5.MD5;
import net.ooder.config.UserBean;
import net.ooder.context.JDSActionContext;
import net.ooder.context.JDSContext;
import net.ooder.engine.ConnectInfo;
import net.ooder.jds.core.User;
import net.ooder.jds.core.esb.util.ActionContext;
import net.ooder.org.OrgManager;
import net.ooder.org.Person;
import net.ooder.org.PersonNotFoundException;
import net.ooder.server.JDSClientService;
import net.ooder.server.JDSServer;
import net.ooder.server.OrgManagerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@EsbBeanAnnotation(id = "JDSC", name = "获取基础服务", expressionArr = "GetJDSClient()", desc = "获取基础服务", dataType = ContextType.Action)

public class GetJDSClient extends AbstractFunction {
    private static final Logger slfLog = LoggerFactory.getLogger(GetJDSClient.class);
    private static final Log logger = LogFactory.getLog(JDSConstants.CONFIG_KEY, GetJDSClient.class);

    public JDSClientService perform() {
        JDSContext context = JDSActionContext.getActionContext();
        JDSSessionFactory factory = new JDSSessionFactory(context);
        ConnectInfo connectInfo = null;
        ConfigCode configCode = JDSActionContext.getActionContext().getConfigCode();
        if (configCode == null) {
            configCode = ConfigCode.org;
        }
        String sessionId = JDSActionContext.getActionContext().getSessionId();
        String userid = (String) JDSActionContext.getActionContext().getParams(JDSContext.JDSUSERID);
        JDSClientService client = null;
        try {
            //这个方法要消息是专为客户端大的不定后期需要重构
            if (userid == null && JDSServer.getInstance().getAdminUser() != null) {
                userid = JDSServer.getInstance().getAdminUser().getId();
            }
            if (userid == null) {
                userid = UserBean.getInstance().getUsername();
            }
            // ① 先按当前 ActionContext 的会话取客户端。
            //    ★ 单独捕获：getClientService() 在会话无效/JDSServer 未就绪时会抛异常，
            //      原实现让它冒泡到最外层，导致下面的 sessionId 降级路径永远不可达
            //      （Studio 的跨节点 sessionId 因此无法重建客户端 → 返回 null → 上层 CommonError:null）。
            try {
                client = factory.getClientService(configCode);
            } catch (Exception e) {
                logger.warn("GetJDSClient.getClientService(" + configCode + ") failed: " + e.getMessage());
            }
            // ② 降级：用 Studio 传入的 sessionId 直接重建会话句柄并取客户端。
            if (client == null && sessionId != null) {
                try {
                    client = factory.getJDSClientBySessionId(sessionId, configCode);
                } catch (Exception e) {
                    logger.warn("GetJDSClient.getJDSClientBySessionId(" + sessionId + ") failed: " + e.getMessage());
                }
            }
            if (client != null && client.getConnectInfo() == null) {
                if (userid != null && !userid.equals("")) {
                    try {
                        connectInfo = this.getConnectInfo(userid);
                    } catch (Exception e) {
                        // ★ personId 查不到(如跨节点 sessionId 降级)时不能中断认证补全，
                        //   继续用当前环境已登录用户(UDPClient.getUser)构造 ConnectInfo。
                        logger.warn("GetJDSClient.getConnectInfo(" + userid + ") failed: " + e.getMessage());
                    }
                }
                if (connectInfo == null && JDSServer.getClusterClient().getUDPClient().getUser() != null) {
                    // ③ 当前环境已完成 ClusterClient 登录：用登录用户为该会话补全认证
                    User user = JDSServer.getClusterClient().getUDPClient().getUser();
                    connectInfo = new ConnectInfo(user.getId(), user.getAccount(), user.getPassword());
                }
                if (connectInfo == null && sessionId != null) {
                    // ④ 最终降级：sessionId 视为 personId，经 OrgManager 取人员信息
                    connectInfo = this.getConnectInfo(sessionId);
                }
                if (connectInfo != null) {
                    client.connect(connectInfo);
                } else {
                    logger.warn("GetJDSClient: 会话[" + client.getSessionHandle() + "]未取得认证信息(userid=" + userid
                            + ", sessionId=" + sessionId + ", login=" + JDSServer.getClusterClient().isLogin() + ")");
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
            logger.error(e.getMessage());
        }
        return client;
    }


    /**
     * 是否系统账号（系统上下文）。仅这类账号在人员查询失败时允许回落到平台管理员。
     *
     * @param personId 用户标识
     * @return true=系统账号
     */
    private static boolean isSystemAccount(String personId) {
        if (personId == null) {
            return false;
        }
        String id = personId.trim().toLowerCase();
        return "app_admin".equals(id) || "aiserver".equals(id) || "admin".equals(id) || "system".equals(id)
                // ★ 2026-10-31（8014 org 契约漂移）：ESB 配置码/子系统身份也按系统上下文处理，
                //   避免 org-server 缺 /api/org/orgManager/getPersonByID 时反复登录失败。
                || "app".equals(id) || "org".equals(id) || "bpm".equals(id);
    }

    private ConnectInfo getConnectInfo(String personId) throws JDSException {
        ActionContext.getContext().put("JDSUSERID", personId);
        OrgManager orgManager = OrgManagerFactory.getOrgManager();
        Person person = null;
        // 根据用户名密码获取用户
        ConnectInfo connectInfo = null;
        try {
            person = orgManager.getPersonByID(personId);
            if (person != null) {
                connectInfo = new ConnectInfo(person.getID(), person.getAccount(), person.getPassword());
            }
        } catch (PersonNotFoundException e) {
            // ★ 2026-10-21（系统上下文降级）：org 服务端契约漂移 —— 新版 org 只注册了
            //   OrgWebManager/OrgAdminService/UserService/UserInnerService，orgManager 模块的
            //   getPersonByID 已不存在（实测 5332 返回 404，且被 ESB 映射为 PersonNotFoundException）。
            //   这会让 app_admin / aiserver 这类**系统上下文**取不到 ConnectInfo ⇒ 会话不 connect
            //   ⇒ CtBPMCacheManager 构造中断 ⇒ processInstService 恒 null（/api/bpm/processinst/* 全 NPE、
            //   待办同步每 20s 报错）。
            //   因此：**仅对系统账号**回落到平台管理员身份（与下方被注释掉的原意一致），
            //   真实用户查不到时仍按原逻辑抛错，不放宽鉴权。
            if (isSystemAccount(personId)) {
                try {
                    User adminUser = JDSServer.getInstance().getAdminUser();
                    if (adminUser != null) {
                        logger.warn("GetJDSClient.getConnectInfo(" + personId
                                + ") 系统上下文人员查询失败(org 契约漂移)，回落平台管理员: " + adminUser.getId());
                        return new ConnectInfo(adminUser.getId(), adminUser.getAccount(), adminUser.getPassword());
                    }
                } catch (Throwable t) {
                    logger.warn("GetJDSClient.getConnectInfo(" + personId + ") 回落管理员失败: " + t);
                }
            }
            throw new JDSException("[" + personId + "]登录失败", JDSException.NOTLOGINEDERROR);
        }

        return connectInfo;
    }

    public static void main(String[] args) {
        slfLog.info("{}", MD5.getHashString("123456"));
    }

}
