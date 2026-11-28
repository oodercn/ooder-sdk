package net.ooder.scene.protocol;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class DepartmentShareManager {

    private static final Logger log = LoggerFactory.getLogger(DepartmentShareManager.class);

    private Map<String, Peer> peers;
    private boolean running;

    public DepartmentShareManager() {
        this.peers = new ConcurrentHashMap<>();
        this.running = false;
    }

    public void start() {
        running = true;
        log.info("Department share manager started");
    }

    public void stop() {
        running = false;
        peers.clear();
        log.info("Department share manager stopped");
    }

    public void discoverPeers() {
        if (!running) {
            return;
        }

        // 模拟部门共享发现
        log.info("Discovering peers in department network");
        // 这里可以添加实际的发现逻辑
    }

    public void addPeer(Peer peer) {
        peers.put(peer.getPeerId(), peer);
    }

    public void removePeer(String peerId) {
        peers.remove(peerId);
    }

    public Map<String, Peer> getPeers() {
        return peers;
    }
}
