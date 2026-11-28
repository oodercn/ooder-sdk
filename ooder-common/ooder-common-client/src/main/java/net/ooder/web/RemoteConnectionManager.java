/**
 * $RCSfile: RemoteConnectionManager.java,v $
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
package net.ooder.web;

import net.ooder.thread.JDSThreadFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class RemoteConnectionManager {

    private final static Integer defaultConnectionSize = 150;

    static Map<String, ExecutorService> connectionMap = new ConcurrentHashMap<>();

    static Map<String, Integer> connectionSize = new ConcurrentHashMap<>();

    private static final AtomicInteger serviceIdCounter = new AtomicInteger(0);


    public static synchronized void initConnection(String serviceId, Integer size) {
        if (size != null && size > 0) {
            connectionSize.put(serviceId, size + 1);
        } else {
            connectionSize.put(serviceId, defaultConnectionSize);
        }
    }


    public static ExecutorService getStaticConntction(String serviceId) {
        synchronized (serviceId.intern()) {
            ExecutorService service = connectionMap.get(serviceId);
            if (service == null || service.isShutdown()) {
                service = Executors.newSingleThreadScheduledExecutor(new JDSThreadFactory(serviceId));
                connectionMap.put(serviceId, service);
            }
            return service;
        }

    }

    public static ExecutorService createConntctionService(String serviceId) {
        synchronized (serviceId.intern()) {
            ExecutorService service = connectionMap.get(serviceId);
            if (service != null && !service.isShutdown()) {
                service.shutdownNow();
                connectionMap.remove(serviceId);
            }
            // shutdown后创建新的service
            String newServiceId = serviceId;
            if (service != null && service.isShutdown()) {
                // 旧service已shutdown，用原serviceId创建新的
                newServiceId = serviceId;
            } else if (service != null) {
                // 极端情况：shutdownNow后还没完全shutdown，用新ID
                newServiceId = serviceId + "_" + serviceIdCounter.incrementAndGet();
            }
            if (!connectionSize.containsKey(newServiceId)) {
                initConnection(newServiceId, connectionSize.getOrDefault(serviceId, defaultConnectionSize));
            }
            service = getConntctionService(newServiceId);
            return service;
        }
    }

    public static ExecutorService getConntctionService(String serviceId) {
        synchronized (serviceId.intern()) {
            ExecutorService service = connectionMap.get(serviceId);
            if (service == null || service.isShutdown()) {
                if (connectionSize.get(serviceId) == null) {
                    service = Executors.newCachedThreadPool(new JDSThreadFactory(serviceId));
                } else {
                    service = Executors.newScheduledThreadPool(connectionSize.get(serviceId), new JDSThreadFactory(serviceId));
                }
                connectionMap.put(serviceId, service);
            }
            return service;
        }

    }
}
