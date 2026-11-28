package net.ooder.scene.protocol;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class OoderServiceRegistrar {

    private static final Logger log = LoggerFactory.getLogger(OoderServiceRegistrar.class);

    private Map<String, ServiceInfo> services;

    public OoderServiceRegistrar() {
        this.services = new ConcurrentHashMap<>();
    }

    public void registerService(String serviceName, int port) {
        ServiceInfo info = new ServiceInfo(serviceName, port);
        services.put(serviceName, info);
        log.info("Registered service: {} on port {}", serviceName, port);
    }

    public void unregisterService(String serviceName) {
        services.remove(serviceName);
        log.info("Unregistered service: {}", serviceName);
    }

    public void unregisterServices() {
        services.clear();
        log.info("Unregistered all services");
    }

    public ServiceInfo getService(String serviceName) {
        return services.get(serviceName);
    }

    public Map<String, ServiceInfo> getAllServices() {
        return services;
    }

    public static class ServiceInfo {
        private String serviceName;
        private int port;

        public ServiceInfo(String serviceName, int port) {
            this.serviceName = serviceName;
            this.port = port;
        }

        public String getServiceName() {
            return serviceName;
        }

        public int getPort() {
            return port;
        }
    }
}
