package net.ooder.sdk.southbound.protocol.impl;

import net.ooder.sdk.southbound.protocol.*;
import net.ooder.sdk.southbound.protocol.model.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public class DiscoveryProtocolImpl implements DiscoveryProtocol {

    private static final Logger log = LoggerFactory.getLogger(DiscoveryProtocolImpl.class);

    private static final String DISCOVERY_PREFIX = "OODER_DISCOVERY";
    private static final String FIELD_SEPARATOR = "|";
    private static final int FIELD_COUNT = 9;
    private static final long PEER_STALE_TIMEOUT = 120000;

    private final List<DiscoveryListener> listeners;
    private final ExecutorService executor;
    private final ScheduledExecutorService broadcastExecutor;
    private final ScheduledExecutorService cleanupExecutor;
    private final AtomicBoolean broadcasting;
    private ScheduledFuture<?> broadcastTask;
    private ScheduledFuture<?> cleanupTask;

    private final Map<String, PeerInfo> discoveredPeers;
    private final Map<String, PeerInfo> discoveredMcps;
    private volatile PeerInfo bestMcp;

    private int broadcastPort = 9001;
    private int discoveryTimeout = 5000;

    private String localNodeId;
    private PeerType localRole = PeerType.END_AGENT;
    private String localDomainId;
    private String localOrgId;
    private int localServicePort = 9000;
    private String localCapabilities = "";

    private volatile DatagramSocket listenSocket;
    private volatile boolean listening;
    private Thread listenThread;

    public DiscoveryProtocolImpl() {
        this.listeners = new CopyOnWriteArrayList<DiscoveryListener>();
        this.executor = Executors.newCachedThreadPool();
        this.broadcastExecutor = Executors.newSingleThreadScheduledExecutor();
        this.cleanupExecutor = Executors.newSingleThreadScheduledExecutor();
        this.broadcasting = new AtomicBoolean(false);
        this.discoveredPeers = new ConcurrentHashMap<String, PeerInfo>();
        this.discoveredMcps = new ConcurrentHashMap<String, PeerInfo>();
        this.localNodeId = "node-" + UUID.randomUUID().toString().substring(0, 8);
        log.info("DiscoveryProtocolImpl initialized with nodeId={}", localNodeId);
    }

    public void setLocalNodeId(String nodeId) { this.localNodeId = nodeId; }
    public void setLocalRole(PeerType role) { this.localRole = role; }
    public void setLocalDomainId(String domainId) { this.localDomainId = domainId; }
    public void setLocalOrgId(String orgId) { this.localOrgId = orgId; }
    public void setLocalServicePort(int port) { this.localServicePort = port; }
    public void setLocalCapabilities(String caps) { this.localCapabilities = caps; }

    @Override
    public CompletableFuture<DiscoveryResult> discover(DiscoveryRequest request) {
        return CompletableFuture.supplyAsync(() -> {
            log.info("Starting discovery: type={}", request.getType());
            DiscoveryResult result = new DiscoveryResult();
            result.setRequestId(request.getRequestId());

            try {
                List<PeerInfo> peers = doDiscovery(request);
                result.setSuccess(true);
                result.setPeers(peers);
                result.setMcp(bestMcp);

                for (PeerInfo peer : peers) {
                    discoveredPeers.put(peer.getPeerId(), peer);
                    notifyPeerDiscovered(peer);
                }

                if (bestMcp != null) {
                    notifyMcpDiscovered(bestMcp);
                }

                notifyDiscoveryComplete(result);
                log.info("Discovery completed: found {} peers, mcp={}", peers.size(), bestMcp);
            } catch (Exception e) {
                log.error("Discovery failed", e);
                result.setSuccess(false);
                result.setErrorMessage(e.getMessage());
            }

            return result;
        }, executor);
    }

    @Override
    public CompletableFuture<List<PeerInfo>> discoverPeers() {
        DiscoveryRequest request = new DiscoveryRequest();
        request.setRequestId(UUID.randomUUID().toString());
        request.setType(DiscoveryType.LAN);
        request.setTimeout(discoveryTimeout);

        return discover(request).thenApply(DiscoveryResult::getPeers);
    }

    @Override
    public CompletableFuture<PeerInfo> discoverMcp() {
        return CompletableFuture.supplyAsync(() -> {
            if (bestMcp != null) {
                return bestMcp;
            }

            DiscoveryRequest request = new DiscoveryRequest();
            request.setRequestId(UUID.randomUUID().toString());
            request.setType(DiscoveryType.LAN);
            request.setTimeout(discoveryTimeout);

            DiscoveryResult result = discover(request).join();
            return result.getMcp();
        }, executor);
    }

    private List<PeerInfo> doDiscovery(DiscoveryRequest request) {
        List<PeerInfo> peers = new ArrayList<PeerInfo>();

        if (request.getType() == DiscoveryType.LOCAL || request.getType() == DiscoveryType.ALL) {
            peers.addAll(discoverLocal());
        }

        if (request.getType() == DiscoveryType.LAN || request.getType() == DiscoveryType.ALL) {
            peers.addAll(discoverLan(request.getTimeout()));
        }

        peers.addAll(discoveredPeers.values());

        Map<String, PeerInfo> dedup = new LinkedHashMap<String, PeerInfo>();
        for (PeerInfo p : peers) {
            dedup.put(p.getPeerId(), p);
        }

        return new ArrayList<PeerInfo>(dedup.values());
    }

    private List<PeerInfo> discoverLocal() {
        List<PeerInfo> peers = new ArrayList<PeerInfo>();

        try {
            String localHost = InetAddress.getLocalHost().getHostAddress();
            String hostName = InetAddress.getLocalHost().getHostName();

            PeerInfo localPeer = new PeerInfo();
            localPeer.setPeerId(localNodeId);
            localPeer.setPeerName(hostName);
            localPeer.setPeerType(localRole);
            localPeer.setIpAddress(localHost);
            localPeer.setPort(localServicePort);
            localPeer.setDomainId(localDomainId);
            localPeer.setLastSeen(System.currentTimeMillis());
            peers.add(localPeer);

            log.debug("Local discovery found: {} at {} role={}", hostName, localHost, localRole);
        } catch (Exception e) {
            log.debug("Local discovery failed: {}", e.getMessage());
        }

        return peers;
    }

    private List<PeerInfo> discoverLan(int timeout) {
        List<PeerInfo> peers = new ArrayList<PeerInfo>();

        if (!discoveredPeers.isEmpty()) {
            peers.addAll(discoveredPeers.values());
            return peers;
        }

        try {
            InetAddress localHost = InetAddress.getLocalHost();
            String localAddress = localHost.getHostAddress();

            String[] parts = localAddress.split("\\.");
            if (parts.length == 4) {
                String subnet = parts[0] + "." + parts[1] + "." + parts[2];

                ExecutorService pingExecutor = Executors.newFixedThreadPool(10);
                List<Future<PeerInfo>> futures = new ArrayList<Future<PeerInfo>>();

                for (int i = 1; i <= 254; i++) {
                    final String targetIp = subnet + "." + i;
                    futures.add(pingExecutor.submit(new Callable<PeerInfo>() {
                        @Override
                        public PeerInfo call() {
                            try {
                                InetAddress address = InetAddress.getByName(targetIp);
                                if (address.isReachable(Math.min(timeout / 254, 1000))) {
                                    PeerInfo peer = new PeerInfo();
                                    peer.setPeerId("lan-" + targetIp.replace(".", "-"));
                                    peer.setPeerName(address.getHostName());
                                    peer.setPeerType(PeerType.UNKNOWN);
                                    peer.setIpAddress(targetIp);
                                    peer.setPort(broadcastPort);
                                    peer.setLastSeen(System.currentTimeMillis());
                                    return peer;
                                }
                            } catch (Exception e) {
                            }
                            return null;
                        }
                    }));
                }

                for (Future<PeerInfo> future : futures) {
                    try {
                        PeerInfo peer = future.get(timeout, TimeUnit.MILLISECONDS);
                        if (peer != null) {
                            peers.add(peer);
                        }
                    } catch (Exception e) {
                    }
                }

                pingExecutor.shutdown();
            }

            log.debug("LAN discovery found {} peers", peers.size());
        } catch (Exception e) {
            log.debug("LAN discovery failed: {}", e.getMessage());
        }

        return peers;
    }

    @Override
    public void addDiscoveryListener(DiscoveryListener listener) {
        listeners.add(listener);
    }

    @Override
    public void removeDiscoveryListener(DiscoveryListener listener) {
        listeners.remove(listener);
    }

    @Override
    public void startBroadcast() {
        if (broadcasting.compareAndSet(false, true)) {
            startListening();

            broadcastTask = broadcastExecutor.scheduleAtFixedRate(new Runnable() {
                @Override
                public void run() {
                    doBroadcast();
                }
            }, 0, 5, TimeUnit.SECONDS);

            cleanupTask = cleanupExecutor.scheduleAtFixedRate(new Runnable() {
                @Override
                public void run() {
                    cleanupStalePeers();
                }
            }, 60, 60, TimeUnit.SECONDS);

            log.info("Broadcast started on port {} with listening", broadcastPort);
        }
    }

    @Override
    public void stopBroadcast() {
        if (broadcasting.compareAndSet(true, false)) {
            if (broadcastTask != null) {
                broadcastTask.cancel(false);
            }
            if (cleanupTask != null) {
                cleanupTask.cancel(false);
            }
            stopListening();
            log.info("Broadcast stopped");
        }
    }

    @Override
    public boolean isBroadcasting() {
        return broadcasting.get();
    }

    private void startListening() {
        if (listening) return;

        try {
            listenSocket = new DatagramSocket(broadcastPort);
            listenSocket.setReuseAddress(true);
            listenSocket.setSoTimeout(1000);
            listening = true;

            listenThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    byte[] buffer = new byte[4096];
                    DatagramPacket packet = new DatagramPacket(buffer, buffer.length);

                    while (listening) {
                        try {
                            listenSocket.receive(packet);
                            String message = new String(packet.getData(), 0, packet.getLength(), "UTF-8");
                            handleReceivedBroadcast(message, packet.getAddress().getHostAddress());
                        } catch (java.net.SocketTimeoutException e) {
                        } catch (Exception e) {
                            if (listening) {
                                log.trace("Listen error: {}", e.getMessage());
                            }
                        }
                    }
                }
            }, "discovery-listen-" + broadcastPort);
            listenThread.setDaemon(true);
            listenThread.start();

            log.info("Discovery listening started on port {}", broadcastPort);
        } catch (Exception e) {
            log.warn("Failed to start discovery listener on port {}: {}. Broadcast-only mode.", broadcastPort, e.getMessage());
        }
    }

    private void stopListening() {
        listening = false;
        if (listenSocket != null && !listenSocket.isClosed()) {
            listenSocket.close();
        }
        if (listenThread != null) {
            listenThread.interrupt();
        }
        log.info("Discovery listening stopped");
    }

    private void handleReceivedBroadcast(String message, String sourceIp) {
        if (message == null || !message.startsWith(DISCOVERY_PREFIX)) return;

        try {
            String[] fields = message.split("\\|");
            if (fields.length < 3) {
                handleLegacyBroadcast(message, sourceIp);
                return;
            }

            String nodeId = fields[1];
            if (nodeId.equals(localNodeId)) return;

            PeerInfo peer = new PeerInfo();
            peer.setPeerId(nodeId);
            peer.setIpAddress(sourceIp);

            if (fields.length >= 3) {
                try { peer.setPort(Integer.parseInt(fields[2])); } catch (NumberFormatException e) { peer.setPort(broadcastPort); }
            }
            if (fields.length >= 4) {
                try { peer.setPeerType(PeerType.valueOf(fields[3])); } catch (Exception e) { peer.setPeerType(PeerType.UNKNOWN); }
            }
            if (fields.length >= 5) {
                peer.setPeerName(fields[4]);
            }
            if (fields.length >= 6) {
                peer.setDomainId(fields[5]);
            }
            peer.setLastSeen(System.currentTimeMillis());

            PeerInfo existing = discoveredPeers.get(nodeId);
            if (existing != null) {
                existing.setLastSeen(peer.getLastSeen());
                existing.setIpAddress(peer.getIpAddress());
                existing.setPort(peer.getPort());
                if (peer.getPeerType() != PeerType.UNKNOWN) {
                    existing.setPeerType(peer.getPeerType());
                }
                peer = existing;
            } else {
                discoveredPeers.put(nodeId, peer);
                notifyPeerDiscovered(peer);
                log.info("Discovered peer: nodeId={} role={} ip={}:{}", nodeId, peer.getPeerType(), sourceIp, peer.getPort());
            }

            if (peer.getPeerType() == PeerType.MCP_AGENT) {
                discoveredMcps.put(nodeId, peer);
                updateBestMcp();
            }
        } catch (Exception e) {
            log.debug("Failed to parse discovery message from {}: {}", sourceIp, e.getMessage());
        }
    }

    private void handleLegacyBroadcast(String message, String sourceIp) {
        String[] parts = message.split(":");
        if (parts.length >= 3) {
            String nodeId = "legacy-" + sourceIp.replace(".", "-");
            PeerInfo peer = new PeerInfo();
            peer.setPeerId(nodeId);
            peer.setIpAddress(sourceIp);
            try { peer.setPort(Integer.parseInt(parts[2])); } catch (Exception e) { peer.setPort(broadcastPort); }
            peer.setPeerType(PeerType.UNKNOWN);
            peer.setLastSeen(System.currentTimeMillis());

            discoveredPeers.put(nodeId, peer);
            notifyPeerDiscovered(peer);
        }
    }

    private void updateBestMcp() {
        PeerInfo current = bestMcp;
        PeerInfo candidate = selectBestMcp(discoveredMcps.values());

        if (candidate != null && !candidate.equals(current)) {
            bestMcp = candidate;
            notifyMcpDiscovered(candidate);
            log.info("Best MCP updated: nodeId={} ip={}:{}", candidate.getPeerId(), candidate.getIpAddress(), candidate.getPort());
        }
    }

    private PeerInfo selectBestMcp(Collection<PeerInfo> mcps) {
        if (mcps == null || mcps.isEmpty()) return null;

        PeerInfo best = null;
        int bestScore = -1;

        for (PeerInfo mcp : mcps) {
            int score = calculateMcpScore(mcp);
            if (score > bestScore) {
                bestScore = score;
                best = mcp;
            }
        }

        return best;
    }

    private int calculateMcpScore(PeerInfo mcp) {
        int score = 0;

        if (localDomainId != null && localDomainId.equals(mcp.getDomainId())) {
            score += 10;
        }

        if (mcp.getLastSeen() > 0 && (System.currentTimeMillis() - mcp.getLastSeen()) < 30000) {
            score += 3;
        }

        score += 1;

        return score;
    }

    private void cleanupStalePeers() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, PeerInfo>> it = discoveredPeers.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, PeerInfo> entry = it.next();
            if (now - entry.getValue().getLastSeen() > PEER_STALE_TIMEOUT) {
                it.remove();
                discoveredMcps.remove(entry.getKey());
                log.debug("Removed stale peer: {}", entry.getKey());
            }
        }
        updateBestMcp();
    }

    private void doBroadcast() {
        log.trace("Broadcasting presence on port {}", broadcastPort);

        try {
            DatagramSocket socket = new DatagramSocket();
            socket.setBroadcast(true);

            String message = buildEnhancedBroadcastMessage();
            byte[] buffer = message.getBytes("UTF-8");

            InetAddress broadcastAddress = InetAddress.getByName("255.255.255.255");
            DatagramPacket packet = new DatagramPacket(buffer, buffer.length, broadcastAddress, broadcastPort);

            socket.send(packet);
            socket.close();

            log.trace("Broadcast sent: {}", message);
        } catch (Exception e) {
            log.trace("Broadcast failed: {}", e.getMessage());
        }
    }

    private String buildEnhancedBroadcastMessage() {
        StringBuilder sb = new StringBuilder();
        sb.append(DISCOVERY_PREFIX);
        sb.append(FIELD_SEPARATOR).append(localNodeId);
        sb.append(FIELD_SEPARATOR).append(localServicePort);
        sb.append(FIELD_SEPARATOR).append(localRole.name());
        try {
            sb.append(FIELD_SEPARATOR).append(InetAddress.getLocalHost().getHostName());
        } catch (Exception e) {
            sb.append(FIELD_SEPARATOR).append("unknown");
        }
        sb.append(FIELD_SEPARATOR).append(localDomainId != null ? localDomainId : "");
        sb.append(FIELD_SEPARATOR).append(localOrgId != null ? localOrgId : "");
        sb.append(FIELD_SEPARATOR).append(localCapabilities);
        sb.append(FIELD_SEPARATOR).append(System.currentTimeMillis());
        return sb.toString();
    }

    private void notifyPeerDiscovered(PeerInfo peer) {
        for (DiscoveryListener listener : listeners) {
            try {
                listener.onPeerDiscovered(peer);
            } catch (Exception e) {
                log.warn("Listener notification failed", e);
            }
        }
    }

    private void notifyMcpDiscovered(PeerInfo mcp) {
        for (DiscoveryListener listener : listeners) {
            try {
                listener.onMcpDiscovered(mcp);
            } catch (Exception e) {
                log.warn("Listener notification failed", e);
            }
        }
    }

    private void notifyDiscoveryComplete(DiscoveryResult result) {
        for (DiscoveryListener listener : listeners) {
            try {
                listener.onDiscoveryComplete(result);
            } catch (Exception e) {
                log.warn("Listener notification failed", e);
            }
        }
    }

    public void shutdown() {
        log.info("Shutting down DiscoveryProtocol");
        stopBroadcast();
        executor.shutdown();
        broadcastExecutor.shutdown();
        cleanupExecutor.shutdown();
        discoveredPeers.clear();
        discoveredMcps.clear();
        bestMcp = null;
        log.info("DiscoveryProtocol shutdown complete");
    }

    public void setBroadcastPort(int port) {
        this.broadcastPort = port;
    }

    public void setDiscoveryTimeout(int timeout) {
        this.discoveryTimeout = timeout;
    }

    public List<PeerInfo> getDiscoveredMcps() {
        return new ArrayList<PeerInfo>(discoveredMcps.values());
    }

    public PeerInfo getBestMcp() {
        return bestMcp;
    }
}
