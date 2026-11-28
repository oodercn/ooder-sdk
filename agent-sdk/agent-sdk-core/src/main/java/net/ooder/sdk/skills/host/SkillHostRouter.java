package net.ooder.sdk.skills.host;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public class SkillHostRouter {

    private static final Logger log = LoggerFactory.getLogger(SkillHostRouter.class);

    private final SkillHostRegistry registry;
    private final Map<String, LoadBalancer> loadBalancers = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> roundRobinCounters = new ConcurrentHashMap<>();
    private final Map<String, List<String>> skillEndpointMap = new ConcurrentHashMap<>();
    private final Map<String, Long> circuitBreakerOpenAt = new ConcurrentHashMap<>();
    private final Map<String, Integer> failureCounts = new ConcurrentHashMap<>();

    private static final int MAX_FAILURES = 3;
    private static final long CIRCUIT_BREAKER_RESET_MS = 60000;

    private RoutingStrategy defaultStrategy = RoutingStrategy.ROUND_ROBIN;

    public SkillHostRouter(SkillHostRegistry registry) {
        this.registry = registry;
    }

    public SkillEndpoint route(String skillId) {
        return route(skillId, defaultStrategy);
    }

    public SkillEndpoint route(String skillId, RoutingStrategy strategy) {
        HostedSkill hosted = registry.getHostedSkill(skillId);
        if (hosted == null) {
            throw new IllegalArgumentException("Skill not found: " + skillId);
        }

        if (!registry.isAlive(skillId)) {
            SkillEndpoint fallback = findFallbackEndpoint(skillId);
            if (fallback != null) {
                log.info("[Router] Primary skill not alive, using fallback: id={} endpoint={}", skillId, fallback.getUrl());
                return fallback;
            }
            throw new IllegalStateException("Skill is not alive and no fallback available: " + skillId);
        }

        SkillEndpoint endpoint = hosted.getEndpoint();
        if (endpoint == null || !endpoint.isRemote()) {
            return endpoint;
        }

        if (isCircuitBreakerOpen(skillId)) {
            SkillEndpoint fallback = findFallbackEndpoint(skillId);
            if (fallback != null) {
                log.info("[Router] Circuit breaker open, using fallback: id={}", skillId);
                return fallback;
            }
            throw new IllegalStateException("Circuit breaker open and no fallback: " + skillId);
        }

        return endpoint;
    }

    public void recordSuccess(String skillId) {
        failureCounts.remove(skillId);
        circuitBreakerOpenAt.remove(skillId);
    }

    public void recordFailure(String skillId) {
        int failures = failureCounts.merge(skillId, 1, Integer::sum);
        if (failures >= MAX_FAILURES) {
            circuitBreakerOpenAt.put(skillId, System.currentTimeMillis());
            log.warn("[Router] Circuit breaker opened for skill: id={} failures={}", skillId, failures);
        }
    }

    public void registerEndpoint(String skillId, SkillEndpoint endpoint) {
        skillEndpointMap.computeIfAbsent(skillId, k -> new ArrayList<>());
        List<String> endpoints = skillEndpointMap.get(skillId);
        String url = endpoint.getUrl();
        if (!endpoints.contains(url)) {
            endpoints.add(url);
        }
    }

    public void unregisterEndpoint(String skillId, String url) {
        List<String> endpoints = skillEndpointMap.get(skillId);
        if (endpoints != null) {
            endpoints.remove(url);
        }
    }

    public SkillEndpoint findFallbackEndpoint(String skillId) {
        List<String> endpoints = skillEndpointMap.get(skillId);
        if (endpoints == null || endpoints.isEmpty()) {
            return null;
        }

        SkillEndpoint primary = registry.getEndpoint(skillId);
        String primaryUrl = primary != null ? primary.getUrl() : null;

        for (String url : endpoints) {
            if (!url.equals(primaryUrl)) {
                return SkillEndpoint.http(url);
            }
        }
        return null;
    }

    private boolean isCircuitBreakerOpen(String skillId) {
        Long openAt = circuitBreakerOpenAt.get(skillId);
        if (openAt == null) return false;
        if (System.currentTimeMillis() - openAt > CIRCUIT_BREAKER_RESET_MS) {
            circuitBreakerOpenAt.remove(skillId);
            failureCounts.remove(skillId);
            return false;
        }
        return true;
    }

    private SkillEndpoint selectByStrategy(String skillId, List<SkillEndpoint> endpoints, RoutingStrategy strategy) {
        if (endpoints.isEmpty()) return null;
        if (endpoints.size() == 1) return endpoints.get(0);

        switch (strategy) {
            case RANDOM:
                return endpoints.get(new Random().nextInt(endpoints.size()));
            case ROUND_ROBIN:
                AtomicInteger counter = roundRobinCounters.computeIfAbsent(skillId, k -> new AtomicInteger(0));
                int index = counter.getAndIncrement() % endpoints.size();
                return endpoints.get(index);
            case LEAST_CONNECTIONS:
                return endpoints.get(0);
            default:
                return endpoints.get(0);
        }
    }

    public void setDefaultStrategy(RoutingStrategy strategy) {
        this.defaultStrategy = strategy;
    }

    public RoutingStrategy getDefaultStrategy() {
        return defaultStrategy;
    }

    public Map<String, Object> getRoutingStats() {
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("defaultStrategy", defaultStrategy);
        stats.put("trackedEndpoints", skillEndpointMap.size());
        stats.put("openCircuitBreakers", circuitBreakerOpenAt.size());
        stats.put("trackedFailures", failureCounts.size());
        return stats;
    }

    public enum RoutingStrategy {
        ROUND_ROBIN, RANDOM, LEAST_CONNECTIONS
    }

    private interface LoadBalancer {
        SkillEndpoint select(List<SkillEndpoint> endpoints);
    }
}
