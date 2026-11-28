package net.ooder.sdk.southbound.protocol.impl;

import net.ooder.sdk.southbound.protocol.*;
import net.ooder.sdk.southbound.protocol.model.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 南向登录协议实现（内存态）。
 *
 * <p>★ A批#19(2026-09-12) 重要变更：<b>移除"免密登录"</b>。</p>
 * <ul>
 *   <li>原 {@code doLogin} 不校验任何凭据，用户名空即随机生成 {@code user-xxxx} 身份 —— 等价于"无认证"；</li>
 *   <li>现登录必须先通过宿主注入的 {@link CredentialAuthenticator} 校验；<b>未注入时一律拒绝登录</b>（fail-closed）；</li>
 *   <li>会话主体由认证结果决定，不再由请求方自报或随机生成。</li>
 * </ul>
 *
 * <p>⚠️ 接线状态：本仓未发现该协议族的 HTTP/生产装配点（方案 §11.2 勘察结论）。若确未接线，
 * 建议在装配层显式禁用；如后续接线，请注入 {@link CredentialAuthenticator}
 * （推荐委托 org-server {@code OrgClient.verifyPerson}）。</p>
 */
public class LoginProtocolImpl implements LoginProtocol {

    private static final Logger log = LoggerFactory.getLogger(LoginProtocolImpl.class);

    private final Map<String, SessionInfo> sessions;
    private final Map<String, Credential> savedCredentials;
    private final Map<String, DomainPolicy> domainPolicies;
    private final List<LoginListener> listeners;
    private final ExecutorService executor;
    private final AtomicReference<SessionInfo> currentSession;

    /**
     * ★ A批#19(2026-09-12): 凭据校验委托点。
     *
     * @return 认证通过返回权威 userId；失败返回 null
     */
    public interface CredentialAuthenticator {
        String authenticate(LoginRequest request);
    }

    private volatile CredentialAuthenticator credentialAuthenticator;

    public LoginProtocolImpl() {
        this.sessions = new ConcurrentHashMap<String, SessionInfo>();
        this.savedCredentials = new ConcurrentHashMap<String, Credential>();
        this.domainPolicies = new ConcurrentHashMap<String, DomainPolicy>();
        this.listeners = new CopyOnWriteArrayList<LoginListener>();
        this.executor = Executors.newCachedThreadPool();
        this.currentSession = new AtomicReference<SessionInfo>();
        log.info("LoginProtocolImpl initialized");
    }

    /** ★ A批#19: 注入凭据校验实现（未注入时登录一律失败）。 */
    public void setCredentialAuthenticator(CredentialAuthenticator credentialAuthenticator) {
        this.credentialAuthenticator = credentialAuthenticator;
    }

    @Override
    public CompletableFuture<LoginResult> login(LoginRequest request) {
        return CompletableFuture.supplyAsync(() -> {
            log.info("Login attempt: username={}", request.getUsername());

            LoginResult result = new LoginResult();

            try {
                // ★ A批#19(2026-09-12): 先校验凭据，再建会话（原实现跳过校验直接用自报用户名建会话）。
                String authenticatedUserId = authenticate(request);
                if (authenticatedUserId == null || authenticatedUserId.isEmpty()) {
                    result.setSuccess(false);
                    result.setErrorCode("AUTH_FAILED");
                    result.setErrorMessage("认证失败：用户名或凭据无效");
                    notifyLoginFailure("AUTH_FAILED", result.getErrorMessage());
                    return result;
                }

                SessionInfo session = doLogin(request, authenticatedUserId);

                result.setSuccess(true);
                result.setSessionId(session.getSessionId());
                result.setUserId(session.getUserId());
                result.setUserName(session.getUserName());
                result.setExpiresAt(session.getExpiresAt());

                sessions.put(session.getSessionId(), session);
                currentSession.set(session);

                if (session.getDomainId() != null) {
                    DomainPolicy policy = getDomainPolicy(session.getUserId()).join();
                    result.setPolicy(policy);
                    notifyPolicyApplied(session.getDomainId(), policy);
                }

                notifyLoginSuccess(result);
                log.info("Login successful: userId={}", session.getUserId());
            } catch (Exception e) {
                log.error("Login failed", e);
                result.setSuccess(false);
                result.setErrorCode("LOGIN_FAILED");
                result.setErrorMessage(e.getMessage());
                notifyLoginFailure("LOGIN_FAILED", e.getMessage());
            }

            return result;
        }, executor);
    }

    /**
     * ★ A批#19(2026-09-12): 凭据校验（委托宿主实现）。
     *
     * @return 权威 userId；未配置校验器或校验失败返回 null
     */
    private String authenticate(LoginRequest request) {
        CredentialAuthenticator authenticator = this.credentialAuthenticator;
        if (authenticator == null) {
            log.warn("[LoginProtocolImpl] 未配置 CredentialAuthenticator，拒绝登录"
                    + "（A批#19 已移除免密登录）: user={}", request == null ? null : request.getUsername());
            return null;
        }
        try {
            return authenticator.authenticate(request);
        } catch (Exception e) {
            log.warn("[LoginProtocolImpl] 凭据校验执行异常，按失败处理: user={}, err={}",
                    request == null ? null : request.getUsername(), e.getMessage());
            return null;
        }
    }

    /** 会话构造：主体 userId 由认证结果传入，不再自报/随机。 */
    private SessionInfo doLogin(LoginRequest request, String authenticatedUserId) {
        SessionInfo session = new SessionInfo();
        session.setSessionId(UUID.randomUUID().toString());

        session.setUserId(authenticatedUserId);
        session.setUserName(request.getUsername());
        session.setCreatedAt(System.currentTimeMillis());
        session.setExpiresAt(System.currentTimeMillis() + 86400000);
        session.setLastActiveAt(System.currentTimeMillis());
        session.setStatus(SessionStatus.ACTIVE);

        if (request.getDomain() != null) {
            session.setDomainId(request.getDomain());
        }

        return session;
    }
    
    @Override
    public CompletableFuture<Void> logout(String sessionId) {
        return CompletableFuture.runAsync(() -> {
            log.info("Logout: sessionId={}", sessionId);
            
            SessionInfo session = sessions.remove(sessionId);
            if (session != null) {
                session.setStatus(SessionStatus.LOGGED_OUT);
                if (currentSession.get() != null && currentSession.get().getSessionId().equals(sessionId)) {
                    currentSession.set(null);
                }
                notifyLogout(sessionId);
                log.info("Logout successful: sessionId={}", sessionId);
            }
        }, executor);
    }
    
    @Override
    public CompletableFuture<LoginResult> autoLogin(AutoLoginConfig config) {
        return CompletableFuture.supplyAsync(() -> {
            log.info("Auto login attempt: userId={}", config.getUserId());
            
            Credential credential = savedCredentials.get(config.getUserId());
            if (credential == null || credential.getExpiresAt() < System.currentTimeMillis()) {
                LoginResult result = new LoginResult();
                result.setSuccess(false);
                result.setErrorCode("NO_CREDENTIAL");
                result.setErrorMessage("No valid saved credential found");
                return result;
            }
            
            LoginRequest request = new LoginRequest();
            request.setUsername(config.getUserId());
            request.setDomain(config.getDomain());
            
            return login(request).join();
        }, executor);
    }
    
    @Override
    public CompletableFuture<SessionInfo> getSession(String sessionId) {
        return CompletableFuture.supplyAsync(() -> sessions.get(sessionId), executor);
    }
    
    @Override
    public CompletableFuture<SessionInfo> validateSession(String sessionId) {
        return CompletableFuture.supplyAsync(() -> {
            SessionInfo session = sessions.get(sessionId);
            if (session == null) {
                return null;
            }
            
            if (session.getExpiresAt() < System.currentTimeMillis()) {
                session.setStatus(SessionStatus.EXPIRED);
                notifySessionExpired(sessionId);
                return null;
            }
            
            session.setLastActiveAt(System.currentTimeMillis());
            return session;
        }, executor);
    }
    
    @Override
    public CompletableFuture<Void> refreshSession(String sessionId) {
        return CompletableFuture.runAsync(() -> {
            SessionInfo session = sessions.get(sessionId);
            if (session != null) {
                session.setExpiresAt(System.currentTimeMillis() + 86400000);
                log.debug("Session refreshed: sessionId={}", sessionId);
            }
        }, executor);
    }
    
    @Override
    public CompletableFuture<DomainPolicy> getDomainPolicy(String userId) {
        return CompletableFuture.supplyAsync(() -> {
            DomainPolicy policy = domainPolicies.get(userId);
            if (policy != null) {
                return policy;
            }
            
            policy = new DomainPolicy();
            policy.setDomainId("default-domain");
            
            List<String> allowedSkills = new ArrayList<String>();
            allowedSkills.add("skill-basic");
            allowedSkills.add("skill-common");
            policy.setAllowedSkills(allowedSkills);
            
            List<String> requiredSkills = new ArrayList<String>();
            policy.setRequiredSkills(requiredSkills);
            
            Map<String, Object> storageConfig = new HashMap<String, Object>();
            storageConfig.put("maxStorageMB", 1024);
            storageConfig.put("allowSync", true);
            storageConfig.put("userId", userId);
            storageConfig.put("createdAt", System.currentTimeMillis());
            storageConfig.put("updatedAt", System.currentTimeMillis());
            policy.setStorageConfig(storageConfig);
            
            Map<String, Object> securityConfig = new HashMap<String, Object>();
            securityConfig.put("sessionTimeoutMs", 86400000);
            securityConfig.put("maxLoginAttempts", 5);
            securityConfig.put("requireMfa", false);
            policy.setSecurityConfig(securityConfig);
            
            Map<String, Object> networkConfig = new HashMap<String, Object>();
            networkConfig.put("allowedNetworks", new ArrayList<String>());
            networkConfig.put("enableOfflineMode", true);
            policy.setNetworkConfig(networkConfig);
            
            domainPolicies.put(userId, policy);
            
            return policy;
        }, executor);
    }
    
    @Override
    public CompletableFuture<Void> saveCredential(Credential credential) {
        return CompletableFuture.runAsync(() -> {
            savedCredentials.put(credential.getUserId(), credential);
            log.info("Credential saved for user: {}", credential.getUserId());
        }, executor);
    }
    
    @Override
    public CompletableFuture<Credential> loadCredential(String userId) {
        return CompletableFuture.supplyAsync(() -> savedCredentials.get(userId), executor);
    }
    
    @Override
    public CompletableFuture<Void> clearCredential(String userId) {
        return CompletableFuture.runAsync(() -> {
            savedCredentials.remove(userId);
            log.info("Credential cleared for user: {}", userId);
        }, executor);
    }
    
    @Override
    public void addLoginListener(LoginListener listener) {
        listeners.add(listener);
    }
    
    @Override
    public void removeLoginListener(LoginListener listener) {
        listeners.remove(listener);
    }
    
    private void notifyLoginSuccess(LoginResult result) {
        for (LoginListener listener : listeners) {
            try {
                listener.onLoginSuccess(result);
            } catch (Exception e) {
                log.warn("Listener notification failed", e);
            }
        }
    }
    
    private void notifyLoginFailure(String errorCode, String errorMessage) {
        for (LoginListener listener : listeners) {
            try {
                listener.onLoginFailure(errorCode, errorMessage);
            } catch (Exception e) {
                log.warn("Listener notification failed", e);
            }
        }
    }
    
    private void notifyLogout(String sessionId) {
        for (LoginListener listener : listeners) {
            try {
                listener.onLogout(sessionId);
            } catch (Exception e) {
                log.warn("Listener notification failed", e);
            }
        }
    }
    
    private void notifySessionExpired(String sessionId) {
        for (LoginListener listener : listeners) {
            try {
                listener.onSessionExpired(sessionId);
            } catch (Exception e) {
                log.warn("Listener notification failed", e);
            }
        }
    }
    
    private void notifyPolicyApplied(String domainId, DomainPolicy policy) {
        for (LoginListener listener : listeners) {
            try {
                listener.onPolicyApplied(domainId, policy);
            } catch (Exception e) {
                log.warn("Listener notification failed", e);
            }
        }
    }
    
    public void shutdown() {
        log.info("Shutting down LoginProtocol");
        executor.shutdown();
        sessions.clear();
        savedCredentials.clear();
        domainPolicies.clear();
        currentSession.set(null);
        log.info("LoginProtocol shutdown complete");
    }
    
    public SessionInfo getCurrentSession() {
        return currentSession.get();
    }
}
