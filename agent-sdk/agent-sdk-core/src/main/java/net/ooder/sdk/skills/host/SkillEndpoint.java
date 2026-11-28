package net.ooder.sdk.skills.host;

import java.io.Serializable;
import java.util.Map;

public class SkillEndpoint implements Serializable {

    private static final long serialVersionUID = 1L;

    public enum Protocol {
        HTTP, HTTPS, GRPC, WEBSOCKET, LOCAL
    }

    private String url;
    private Protocol protocol;
    private String healthPath;
    private int connectTimeout;
    private int readTimeout;
    private Map<String, String> headers;
    private String authType;
    private Map<String, String> authConfig;

    public SkillEndpoint() {
        this.protocol = Protocol.HTTP;
        this.healthPath = "/health";
        this.connectTimeout = 5000;
        this.readTimeout = 30000;
    }

    public static SkillEndpoint http(String url) {
        SkillEndpoint ep = new SkillEndpoint();
        ep.setUrl(url);
        ep.setProtocol(Protocol.HTTP);
        return ep;
    }

    public static SkillEndpoint https(String url) {
        SkillEndpoint ep = new SkillEndpoint();
        ep.setUrl(url);
        ep.setProtocol(Protocol.HTTPS);
        return ep;
    }

    public static SkillEndpoint local() {
        SkillEndpoint ep = new SkillEndpoint();
        ep.setProtocol(Protocol.LOCAL);
        return ep;
    }

    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }

    public Protocol getProtocol() { return protocol; }
    public void setProtocol(Protocol protocol) { this.protocol = protocol; }

    public String getHealthPath() { return healthPath; }
    public void setHealthPath(String healthPath) { this.healthPath = healthPath; }

    public int getConnectTimeout() { return connectTimeout; }
    public void setConnectTimeout(int connectTimeout) { this.connectTimeout = connectTimeout; }

    public int getReadTimeout() { return readTimeout; }
    public void setReadTimeout(int readTimeout) { this.readTimeout = readTimeout; }

    public Map<String, String> getHeaders() { return headers; }
    public void setHeaders(Map<String, String> headers) { this.headers = headers; }

    public String getAuthType() { return authType; }
    public void setAuthType(String authType) { this.authType = authType; }

    public Map<String, String> getAuthConfig() { return authConfig; }
    public void setAuthConfig(Map<String, String> authConfig) { this.authConfig = authConfig; }

    public String getFullHealthUrl() {
        if (url == null) return null;
        String base = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        return base + (healthPath.startsWith("/") ? healthPath : "/" + healthPath);
    }

    public boolean isRemote() {
        return protocol != Protocol.LOCAL;
    }
}
