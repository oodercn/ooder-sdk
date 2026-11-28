package net.ooder.scene;

import net.ooder.scene.core.*;
import net.ooder.scene.engine.*;
import net.ooder.scene.session.*;
import net.ooder.scene.provider.model.user.UserInfo;
import net.ooder.scene.provider.model.config.SystemConfig;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

public class ZeroConfigIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(ZeroConfigIntegrationTest.class);

    private static int passedTests = 0;
    private static int failedTests = 0;

    public static void main(String[] args) {
        log.info("========================================");
        log.info("Zero Config Integration Test - Scene Engine 0.7.3");
        log.info("========================================");

        try {
            story1_SceneConfigurationInitialization();
            story2_EngineTypes();
            story3_EngineStatus();
            story4_SessionManagement();
            story5_TokenManagement();
            story6_UserInfo();
            story7_SystemConfig();
            
            printSummary();
            
        } catch (Exception e) {
            log.error("Test execution failed: {}", e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }

    private static void story1_SceneConfigurationInitialization() {
        log.info("Story 1: Scene Configuration Initialization");
        log.info("----------------------------------------");

        try {
            Map<String, Object> sceneConfig = createDevSceneConfig();
            
            assertNotNull(sceneConfig);
            assertTrue(sceneConfig.containsKey("org"));
            assertTrue(sceneConfig.containsKey("vfs"));
            assertTrue(sceneConfig.containsKey("mqtt"));
            
            log.info("  [OK] Org config: {}", ((Map)sceneConfig.get("org")).get("sceneId"));
            log.info("  [OK] VFS config: {}", ((Map)sceneConfig.get("vfs")).get("sceneId"));
            log.info("  [OK] MQTT config: {}", ((Map)sceneConfig.get("mqtt")).get("sceneId"));
            
            Map<String, Object> mqttConfig = (Map<String, Object>) sceneConfig.get("mqtt");
            assertEquals(1883, mqttConfig.get("port"));
            assertEquals("lightweight-mqtt", mqttConfig.get("providerId"));
            
            log.info("  [OK] MQTT port: {}", mqttConfig.get("port"));
            log.info("  [OK] MQTT provider: {}", mqttConfig.get("providerId"));
            
            log.info("  [PASS] Scene configuration initialization test passed");
            passedTests++;

        } catch (AssertionError e) {
            log.info("  [FAIL] {}", e.getMessage());
            failedTests++;
        }
    }

    private static void story2_EngineTypes() {
        log.info("Story 2: Engine Types");
        log.info("----------------------------------------");

        try {
            EngineType[] engineTypes = EngineType.values();
            
            assertTrue(engineTypes.length > 0);
            
            for (EngineType type : engineTypes) {
                log.info("  [OK] {}: {}", type.name(), type.getDescription());
            }
            
            log.info("  [PASS] Engine types test passed: {} types", engineTypes.length);
            passedTests++;

        } catch (AssertionError e) {
            log.info("  [FAIL] {}", e.getMessage());
            failedTests++;
        }
    }

    private static void story3_EngineStatus() {
        log.info("Story 3: Engine Status");
        log.info("----------------------------------------");

        try {
            net.ooder.scene.engine.EngineStatus[] statuses = net.ooder.scene.engine.EngineStatus.values();
            
            assertTrue(statuses.length > 0);
            
            for (net.ooder.scene.engine.EngineStatus status : statuses) {
                log.info("  [OK] {}: {}", status.name(), status.getDescription());
            }
            
            log.info("  [PASS] Engine status test passed: {} statuses", statuses.length);
            passedTests++;

        } catch (AssertionError e) {
            log.info("  [FAIL] {}", e.getMessage());
            failedTests++;
        }
    }

    private static void story4_SessionManagement() {
        log.info("Story 4: Session Management");
        log.info("----------------------------------------");

        try {
            SessionInfo sessionInfo = new SessionInfo();
            sessionInfo.setSessionId("test-session-001");
            sessionInfo.setUserId("test-user-001");
            sessionInfo.setClientIp("192.168.1.100");
            sessionInfo.setStatus("CONNECTED");
            
            assertEquals("test-session-001", sessionInfo.getSessionId());
            assertEquals("test-user-001", sessionInfo.getUserId());
            assertEquals("192.168.1.100", sessionInfo.getClientIp());
            
            log.info("  [OK] SessionId: {}", sessionInfo.getSessionId());
            log.info("  [OK] UserId: {}", sessionInfo.getUserId());
            log.info("  [OK] ClientIp: {}", sessionInfo.getClientIp());
            
            log.info("  [PASS] Session management test passed");
            passedTests++;

        } catch (AssertionError e) {
            log.info("  [FAIL] {}", e.getMessage());
            failedTests++;
        }
    }

    private static void story5_TokenManagement() {
        log.info("Story 5: Token Management");
        log.info("----------------------------------------");

        try {
            TokenInfo tokenInfo = new TokenInfo();
            tokenInfo.setToken("test-token-abc123");
            tokenInfo.setSubject("test-user-001");
            tokenInfo.setIssuedAt(System.currentTimeMillis());
            tokenInfo.setExpiresAt(System.currentTimeMillis() + 3600000);
            
            assertEquals("test-token-abc123", tokenInfo.getToken());
            assertEquals("test-user-001", tokenInfo.getSubject());
            assertFalse(tokenInfo.isExpired());
            
            log.info("  [OK] Token: {}", tokenInfo.getToken());
            log.info("  [OK] Subject: {}", tokenInfo.getSubject());
            log.info("  [OK] IssuedAt: {}", tokenInfo.getIssuedAt());
            
            log.info("  [PASS] Token management test passed");
            passedTests++;

        } catch (AssertionError e) {
            log.info("  [FAIL] {}", e.getMessage());
            failedTests++;
        }
    }

    private static void story6_UserInfo() {
        log.info("Story 6: User Info");
        log.info("----------------------------------------");

        try {
            UserInfo userInfo = new UserInfo();
            userInfo.setUserId("user-001");
            userInfo.setUsername("testuser");
            userInfo.setDisplayName("Test User");
            userInfo.setEmail("test@example.com");
            userInfo.setDepartment("Engineering");
            
            assertEquals("user-001", userInfo.getUserId());
            assertEquals("testuser", userInfo.getUsername());
            assertEquals("Test User", userInfo.getDisplayName());
            assertEquals("test@example.com", userInfo.getEmail());
            
            log.info("  [OK] UserId: {}", userInfo.getUserId());
            log.info("  [OK] Username: {}", userInfo.getUsername());
            log.info("  [OK] Email: {}", userInfo.getEmail());
            
            log.info("  [PASS] User info test passed");
            passedTests++;

        } catch (AssertionError e) {
            log.info("  [FAIL] {}", e.getMessage());
            failedTests++;
        }
    }

    private static void story7_SystemConfig() {
        log.info("Story 7: System Config");
        log.info("----------------------------------------");

        try {
            SystemConfig systemConfig = new SystemConfig();
            systemConfig.setEnvironment("development");
            systemConfig.setDataPath("/data");
            systemConfig.setTempPath("/tmp");
            systemConfig.setMaxMemoryMB(1024);
            systemConfig.setCpuCores(4);
            
            Map<String, Object> extra = new HashMap<String, Object>();
            extra.put("mqtt.port", 1883);
            extra.put("mqtt.provider", "lightweight-mqtt");
            systemConfig.setExtra(extra);
            
            assertEquals("development", systemConfig.getEnvironment());
            assertEquals("/data", systemConfig.getDataPath());
            assertEquals(Integer.valueOf(4), Integer.valueOf(systemConfig.getCpuCores()));
            
            log.info("  [OK] Environment: {}", systemConfig.getEnvironment());
            log.info("  [OK] DataPath: {}", systemConfig.getDataPath());
            log.info("  [OK] CpuCores: {}", systemConfig.getCpuCores());
            
            log.info("  [PASS] System config test passed");
            passedTests++;

        } catch (AssertionError e) {
            log.info("  [FAIL] {}", e.getMessage());
            failedTests++;
        }
    }

    private static void printSummary() {
        log.info("========================================");
        log.info("Test Summary");
        log.info("========================================");
        log.info("  Passed: {}", passedTests);
        log.info("  Failed: {}", failedTests);
        log.info("  Total: {}", (passedTests + failedTests));

        if (failedTests > 0) {
            log.info("[FAILED] Some tests failed");
            System.exit(1);
        } else {
            log.info("[SUCCESS] All tests passed!");
            System.exit(0);
        }
    }

    private static Map<String, Object> createDevSceneConfig() {
        Map<String, Object> config = new HashMap<String, Object>();
        
        Map<String, Object> orgConfig = new HashMap<String, Object>();
        orgConfig.put("sceneId", "dev-org");
        orgConfig.put("configName", "org");
        config.put("org", orgConfig);
        
        Map<String, Object> vfsConfig = new HashMap<String, Object>();
        vfsConfig.put("sceneId", "dev-vfs");
        vfsConfig.put("configName", "vfs");
        config.put("vfs", vfsConfig);
        
        Map<String, Object> mqttConfig = new HashMap<String, Object>();
        mqttConfig.put("sceneId", "dev-mqtt");
        mqttConfig.put("providerId", "lightweight-mqtt");
        mqttConfig.put("port", 1883);
        mqttConfig.put("websocketPort", 8083);
        mqttConfig.put("maxConnections", 10000);
        mqttConfig.put("allowAnonymous", true);
        config.put("mqtt", mqttConfig);
        
        return config;
    }

    private static void assertEquals(Object expected, Object actual) {
        if (expected == null && actual == null) return;
        if (expected != null && expected.equals(actual)) return;
        throw new AssertionError("Expected: " + expected + ", Actual: " + actual);
    }

    private static void assertEquals(int expected, int actual) {
        if (expected == actual) return;
        throw new AssertionError("Expected: " + expected + ", Actual: " + actual);
    }

    private static void assertTrue(boolean condition) {
        if (!condition) {
            throw new AssertionError("Expected: true, Actual: false");
        }
    }

    private static void assertFalse(boolean condition) {
        if (condition) {
            throw new AssertionError("Expected: false, Actual: true");
        }
    }

    private static void assertNotNull(Object obj) {
        if (obj == null) {
            throw new AssertionError("Expected: not null, Actual: null");
        }
    }
}
