package net.ooder.scene.protocol.impl;

import net.ooder.scene.event.SceneEventPublisher;
import net.ooder.scene.event.security.LoginEvent;
import net.ooder.scene.event.security.LogoutEvent;
import net.ooder.scene.protocol.*;
import net.ooder.scene.session.SessionInfo;
import net.ooder.scene.session.SessionManager;
import net.ooder.scene.session.AuthManager;
import net.ooder.scene.session.TokenInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 登录协议适配器实现
 *
 * <p>提供登录认证、会话管理等功能</p>
 */
public class LoginProtocolAdapterImpl implements LoginProtocolAdapter {

    private static final Logger log = LoggerFactory.getLogger(LoginProtocolAdapterImpl.class);

    private final SessionManager sessionManager;
    private final AuthManager authManager;
    private final Map<String, Session> sessionCache = new ConcurrentHashMap<>();
    private final Map<String, String> tokenToSessionMap = new ConcurrentHashMap<>();

    private long sessionTimeout = 1800000L;
    private SceneEventPublisher eventPublisher;

    /**
     * ★ A批#18(2026-09-12): 用户认证委托点（替代原先内嵌的硬编码账密表）。
     *
     * <p><b>背景</b>：原 {@code authenticateUser} 硬编码 {@code admin/admin123} 与
     * {@code test/test123}，任何知道该常量者即可获得会话。已删除该账密表。</p>
     *
     * <p><b>归一后</b>：由宿主在启动时注入真实认证实现（例如委托 org-server
     * {@code OrgClient.verifyPerson}）；未注入时一律认证失败（fail-closed），
     * 不再返回任何可登录身份。</p>
     */
    public interface UserAuthenticator {
        /**
         * @return 认证通过返回 userId；失败返回 null
         */
        String authenticate(String username, String password);
    }

    private volatile UserAuthenticator userAuthenticator;

    public LoginProtocolAdapterImpl(SessionManager sessionManager, AuthManager authManager) {
        this.sessionManager = sessionManager;
        this.authManager = authManager;
    }

    /** ★ A批#18: 注入真实认证实现（未注入时登录一律失败）。 */
    public void setUserAuthenticator(UserAuthenticator userAuthenticator) {
        this.userAuthenticator = userAuthenticator;
    }

    public void setEventPublisher(SceneEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    public void setSessionTimeout(long sessionTimeout) {
        this.sessionTimeout = sessionTimeout;
    }

    @Override
    public CompletableFuture<LoginResult> login(LoginRequest request) {
        return CompletableFuture.supplyAsync(() -> {
            LoginResult result = new LoginResult();
            String username = request.getUsername();
            
            try {
                String password = request.getPassword();
                
                if (username == null || username.isEmpty()) {
                    result.setSuccess(false);
                    result.setMessage("Username is required");
                    result.setErrorCode("USERNAME_REQUIRED");
                    publishLoginFailed(username, request.getClientIp(), "Username is required");
                    return result;
                }
                
                if (password == null || password.isEmpty()) {
                    result.setSuccess(false);
                    result.setMessage("Password is required");
                    result.setErrorCode("PASSWORD_REQUIRED");
                    publishLoginFailed(username, request.getClientIp(), "Password is required");
                    return result;
                }
                
                String userId = authenticateUser(username, password);
                if (userId == null) {
                    result.setSuccess(false);
                    result.setMessage("Invalid username or password");
                    result.setErrorCode("AUTH_FAILED");
                    publishLoginFailed(username, request.getClientIp(), "Invalid username or password");
                    return result;
                }
                
                SessionInfo sessionInfo = sessionManager.createSession(
                    userId, 
                    username, 
                    request.getClientIp(), 
                    request.getUserAgent()
                );
                
                TokenInfo tokenInfo = authManager.generateToken(userId, createClaims(userId, username));
                
                Session session = convertToSession(sessionInfo, tokenInfo);
                sessionCache.put(session.getSessionId(), session);
                tokenToSessionMap.put(tokenInfo.getToken(), session.getSessionId());
                
                result.setSuccess(true);
                result.setMessage("Login successful");
                result.setSession(session);
                
                publishLoginSuccess(username, userId, request.getClientIp());
                
            } catch (Exception e) {
                result.setSuccess(false);
                result.setMessage("Login failed: " + e.getMessage());
                result.setErrorCode("SYSTEM_ERROR");
                publishLoginFailed(username, request.getClientIp(), e.getMessage());
            }
            
            return result;
        });
    }

    @Override
    public CompletableFuture<Void> logout(String sessionId) {
        return CompletableFuture.runAsync(() -> {
            if (sessionId == null || sessionId.isEmpty()) {
                return;
            }
            
            Session session = sessionCache.remove(sessionId);
            if (session != null) {
                sessionManager.destroySession(sessionId);
                publishLogout(session.getUserId(), session.getUsername(), sessionId);
            }
        });
    }

    @Override
    public CompletableFuture<Session> getSession(String sessionId) {
        return CompletableFuture.supplyAsync(() -> {
            if (sessionId == null || sessionId.isEmpty()) {
                return null;
            }
            
            Session session = sessionCache.get(sessionId);
            if (session == null) {
                SessionInfo sessionInfo = sessionManager.getSession(sessionId);
                if (sessionInfo != null) {
                    session = convertFromSessionInfo(sessionInfo);
                    sessionCache.put(sessionId, session);
                }
            }
            
            if (session != null && session.isExpired()) {
                sessionCache.remove(sessionId);
                sessionManager.destroySession(sessionId);
                return null;
            }
            
            return session;
        });
    }

    @Override
    public CompletableFuture<Boolean> validateSession(String sessionId) {
        return CompletableFuture.supplyAsync(() -> {
            if (sessionId == null || sessionId.isEmpty()) {
                return false;
            }
            
            Session session = sessionCache.get(sessionId);
            if (session == null) {
                return sessionManager.validateSession(sessionId);
            }
            
            return session.isActive();
        });
    }

    @Override
    public CompletableFuture<Session> refreshSession(String sessionId) {
        return CompletableFuture.supplyAsync(() -> {
            if (sessionId == null || sessionId.isEmpty()) {
                return null;
            }
            
            Session session = sessionCache.get(sessionId);
            if (session == null) {
                SessionInfo sessionInfo = sessionManager.refreshSession(sessionId);
                if (sessionInfo != null) {
                    session = convertFromSessionInfo(sessionInfo);
                    sessionCache.put(sessionId, session);
                }
            } else {
                session.setLastActiveAt(System.currentTimeMillis());
                session.setExpiresAt(System.currentTimeMillis() + sessionTimeout);
                sessionManager.touchSession(sessionId);
            }
            
            return session;
        });
    }

    @Override
    public CompletableFuture<String> getCurrentUserId(String sessionId) {
        return CompletableFuture.supplyAsync(() -> {
            Session session = sessionCache.get(sessionId);
            if (session == null) {
                SessionInfo sessionInfo = sessionManager.getSession(sessionId);
                if (sessionInfo != null) {
                    return sessionInfo.getUserId();
                }
                return null;
            }
            return session.getUserId();
        });
    }

    /**
     * ★ A批#18(2026-09-12): 用户认证 —— 委托给宿主注入的 {@link UserAuthenticator}。
     *
     * <p>原实现内嵌硬编码账密（{@code admin/admin123}、{@code test/test123}），已删除。
     * 未注入认证实现时一律返回 null（fail-closed），避免"知道常量即可登录"。</p>
     */
    private String authenticateUser(String username, String password) {
        UserAuthenticator authenticator = this.userAuthenticator;
        if (authenticator == null) {
            log.warn("[LoginProtocolAdapter] 未配置 UserAuthenticator，拒绝登录"
                    + "（A批#18 已移除内置硬编码账密）: user={}", username);
            return null;
        }
        try {
            return authenticator.authenticate(username, password);
        } catch (Exception e) {
            log.warn("[LoginProtocolAdapter] 认证委托执行异常，按失败处理: user={}, err={}",
                    username, e.getMessage());
            return null;
        }
    }

    private Map<String, Object> createClaims(String userId, String username) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("userId", userId);
        claims.put("username", username);
        claims.put("loginTime", System.currentTimeMillis());
        return claims;
    }

    private Session convertToSession(SessionInfo sessionInfo, TokenInfo tokenInfo) {
        Session session = new Session();
        session.setSessionId(sessionInfo.getSessionId());
        session.setUserId(sessionInfo.getUserId());
        session.setUsername(sessionInfo.getUsername());
        session.setDeviceId(sessionInfo.getDomain());
        session.setClientIp(sessionInfo.getClientIp());
        session.setCreatedAt(sessionInfo.getCreatedAt());
        session.setExpiresAt(sessionInfo.getExpiresAt());
        session.setLastActiveAt(sessionInfo.getLastActiveAt());
        session.setStatus(sessionInfo.getStatus());
        return session;
    }

    private Session convertFromSessionInfo(SessionInfo sessionInfo) {
        Session session = new Session();
        session.setSessionId(sessionInfo.getSessionId());
        session.setUserId(sessionInfo.getUserId());
        session.setUsername(sessionInfo.getUsername());
        session.setDeviceId(sessionInfo.getDomain());
        session.setClientIp(sessionInfo.getClientIp());
        session.setCreatedAt(sessionInfo.getCreatedAt());
        session.setExpiresAt(sessionInfo.getExpiresAt());
        session.setLastActiveAt(sessionInfo.getLastActiveAt());
        session.setStatus(sessionInfo.getStatus());
        return session;
    }
    
    private void publishLoginSuccess(String username, String userId, String ipAddress) {
        if (eventPublisher != null) {
            eventPublisher.publish(LoginEvent.success(this, username, userId, ipAddress));
        }
    }
    
    private void publishLoginFailed(String username, String ipAddress, String reason) {
        if (eventPublisher != null) {
            eventPublisher.publish(LoginEvent.failed(this, username, ipAddress, reason));
        }
    }
    
    private void publishLogout(String userId, String username, String sessionId) {
        if (eventPublisher != null) {
            eventPublisher.publish(new LogoutEvent(this, userId, username, sessionId));
        }
    }
}
