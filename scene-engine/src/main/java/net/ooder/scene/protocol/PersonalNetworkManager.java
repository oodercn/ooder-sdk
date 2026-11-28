package net.ooder.scene.protocol;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class PersonalNetworkManager {

    private static final Logger log = LoggerFactory.getLogger(PersonalNetworkManager.class);

    private Map<String, Peer> peers;
    private boolean running;

    public PersonalNetworkManager() {
        this.peers = new ConcurrentHashMap<>();
        this.running = false;
    }

    public void start() {
        running = true;
        log.info("Personal network manager started");
    }

    public void stop() {
        running = false;
        peers.clear();
        log.info("Personal network manager stopped");
    }

    public void discoverPeers() {
        if (!running) {
            return;
        }

        // 模拟个人网络发现
        log.info("Discovering peers in personal network");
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
