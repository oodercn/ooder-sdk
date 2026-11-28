package net.ooder.sdk.skills.host;

import net.ooder.skills.api.SkillDefinition;
import net.ooder.skills.api.SkillService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;

public class SkillHostClient {

    private static final Logger log = LoggerFactory.getLogger(SkillHostClient.class);

    private final SkillHostRegistry registry;

    public SkillHostClient(SkillHostRegistry registry) {
        this.registry = registry;
    }

    public Object invoke(String skillId, String operation, Map<String, Object> params) {
        HostedSkill hosted = registry.getHostedSkill(skillId);
        if (hosted == null) {
            throw new IllegalArgumentException("Skill not found: " + skillId);
        }

        SkillService service = hosted.getService();
        if (service == null) {
            throw new IllegalStateException("Skill service not available: " + skillId);
        }

        if (!registry.isAlive(skillId)) {
            throw new IllegalStateException("Skill is not alive: " + skillId);
        }

        SkillEndpoint endpoint = hosted.getEndpoint();
        if (endpoint != null && endpoint.isRemote()) {
            return invokeRemote(endpoint, operation, params);
        }

        return invokeLocal(service, operation, params);
    }

    private Object invokeLocal(SkillService service, String operation, Map<String, Object> params) {
        try {
            net.ooder.skills.api.SkillRequest request = net.ooder.skills.api.SkillRequest.create();
            request.setOperation(operation);
            request.setParams(params);

            Object result = service.execute(request);
            return result;
        } catch (Exception e) {
            log.error("[SkillHostClient] Local invocation failed: {}", e.getMessage());
            throw new RuntimeException(e);
        }
    }

    private Object invokeRemote(SkillEndpoint endpoint, String operation, Map<String, Object> params) {
        try {
            String url = endpoint.getUrl();
            if (url == null) {
                throw new IllegalStateException("Endpoint URL is null");
            }

            String targetUrl = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
            targetUrl = targetUrl + "/invoke";

            java.net.URL requestUrl = new java.net.URL(targetUrl);
            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) requestUrl.openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Accept", "application/json");
            conn.setConnectTimeout(endpoint.getConnectTimeout());
            conn.setReadTimeout(endpoint.getReadTimeout());
            conn.setDoOutput(true);

            if (endpoint.getHeaders() != null) {
                for (Map.Entry<String, String> header : endpoint.getHeaders().entrySet()) {
                    conn.setRequestProperty(header.getKey(), header.getValue());
                }
            }

            Map<String, Object> requestBody = new java.util.LinkedHashMap<>();
            requestBody.put("operation", operation);
            requestBody.put("params", params);

            String jsonBody = com.alibaba.fastjson2.JSON.toJSONString(requestBody);
            try (java.io.OutputStream os = conn.getOutputStream()) {
                os.write(jsonBody.getBytes("UTF-8"));
            }

            int responseCode = conn.getResponseCode();
            if (responseCode == 200) {
                String response = readResponse(conn);
                return com.alibaba.fastjson2.JSON.parseObject(response, Map.class);
            } else {
                String error = readErrorResponse(conn);
                throw new RuntimeException("Remote invocation failed (HTTP " + responseCode + "): " + error);
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            log.error("[SkillHostClient] Remote invocation failed: {}", e.getMessage());
            throw new RuntimeException(e);
        }
    }

    public boolean healthCheck(String skillId) {
        HostedSkill hosted = registry.getHostedSkill(skillId);
        if (hosted == null) return false;

        SkillEndpoint endpoint = hosted.getEndpoint();
        if (endpoint == null || !endpoint.isRemote()) {
            SkillService service = hosted.getService();
            return service != null && service.isRunning();
        }

        try {
            String healthUrl = endpoint.getFullHealthUrl();
            if (healthUrl == null) return false;

            java.net.URL url = new java.net.URL(healthUrl);
            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(5000);
            return conn.getResponseCode() == 200;
        } catch (Exception e) {
            log.debug("[SkillHostClient] Health check failed for {}: {}", skillId, e.getMessage());
            return false;
        }
    }

    public List<HostedSkill> discover(String query) {
        return registry.search(query);
    }

    public List<HostedSkill> discoverByCapability(String capabilityId) {
        return registry.searchByCapability(capabilityId);
    }

    private String readResponse(java.net.HttpURLConnection conn) throws Exception {
        try (java.io.InputStream is = conn.getInputStream();
             java.io.BufferedReader reader = new java.io.BufferedReader(
                     new java.io.InputStreamReader(is, "UTF-8"))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
            return sb.toString();
        }
    }

    private String readErrorResponse(java.net.HttpURLConnection conn) {
        try (java.io.InputStream is = conn.getErrorStream();
             java.io.BufferedReader reader = new java.io.BufferedReader(
                     new java.io.InputStreamReader(is, "UTF-8"))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
            return sb.toString();
        } catch (Exception e) {
            return e.getMessage();
        }
    }
}
