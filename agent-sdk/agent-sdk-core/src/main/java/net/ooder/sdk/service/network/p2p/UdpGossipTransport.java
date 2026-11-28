package net.ooder.sdk.service.network.p2p;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.concurrent.CopyOnWriteArrayList;

public class UdpGossipTransport {

    private static final Logger log = LoggerFactory.getLogger(UdpGossipTransport.class);
    private static final int MAX_UDP_SIZE = 65507;
    private static final int GOSSIP_MAGIC = 0x4F4F4447;

    private final int port;
    private DatagramSocket socket;
    private volatile boolean running;
    private GossipProtocol gossipProtocol;
    private Thread receiverThread;
    private final CopyOnWriteArrayList<GossipProtocol.GossipListener> transportListeners = new CopyOnWriteArrayList<>();

    public UdpGossipTransport(int port) {
        this.port = port;
    }

    public void start(GossipProtocol gossipProtocol) {
        this.gossipProtocol = gossipProtocol;
        try {
            socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.bind(new java.net.InetSocketAddress(port));
            running = true;
            receiverThread = new Thread(this::receiveLoop, "gossip-udp-" + port);
            receiverThread.setDaemon(true);
            receiverThread.start();
            log.info("[UdpGossipTransport] started on port {}", port);
        } catch (Exception e) {
            log.error("[UdpGossipTransport] failed to start on port {}: {}", port, e.getMessage());
        }
    }

    public void stop() {
        running = false;
        if (receiverThread != null) {
            receiverThread.interrupt();
        }
        if (socket != null && !socket.isClosed()) {
            socket.close();
        }
        log.info("[UdpGossipTransport] stopped");
    }

    private void receiveLoop() {
        byte[] buffer = new byte[MAX_UDP_SIZE];
        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
        while (running) {
            try {
                packet.setLength(buffer.length);
                socket.receive(packet);
                GossipProtocol.GossipMessage message = deserialize(packet.getData(), packet.getOffset(), packet.getLength());
                if (message != null) {
                    for (GossipProtocol.GossipListener listener : transportListeners) {
                        try {
                            listener.onMessage(message);
                        } catch (Exception e) {
                            log.debug("[UdpGossipTransport] listener error: {}", e.getMessage());
                        }
                    }
                    if (gossipProtocol != null) {
                        gossipProtocol.receive(message);
                    }
                }
            } catch (Exception e) {
                if (running) {
                    log.debug("[UdpGossipTransport] receive error: {}", e.getMessage());
                }
            }
        }
    }

    public void sendToPeer(String host, int targetPort, GossipProtocol.GossipMessage message) {
        try {
            byte[] data = serialize(message);
            if (data.length > MAX_UDP_SIZE) {
                log.warn("[UdpGossipTransport] message too large for UDP: {} bytes, skipping", data.length);
                return;
            }
            InetAddress address = InetAddress.getByName(host);
            DatagramPacket packet = new DatagramPacket(data, data.length, address, targetPort);
            socket.send(packet);
        } catch (Exception e) {
            log.debug("[UdpGossipTransport] send error to {}:{}: {}", host, targetPort, e.getMessage());
        }
    }

    public GossipProtocol.GossipPeer createPeer(String nodeId, String host, int gossipPort) {
        return new GossipProtocol.GossipPeer() {
            @Override
            public String getNodeId() {
                return nodeId;
            }

            @Override
            public void send(GossipProtocol.GossipMessage message) {
                sendToPeer(host, gossipPort, message);
            }

            @Override
            public String toString() {
                return "UdpGossipPeer[" + nodeId + "@" + host + ":" + gossipPort + "]";
            }
        };
    }

    public void addTransportListener(GossipProtocol.GossipListener listener) {
        transportListeners.add(listener);
    }

    public int getPort() {
        return port;
    }

    public boolean isRunning() {
        return running;
    }

    private byte[] serialize(GossipProtocol.GossipMessage message) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(baos);
        dos.writeInt(GOSSIP_MAGIC);
        writeUTF(dos, message.getMessageId());
        writeUTF(dos, message.getSourceNodeId());
        writeUTF(dos, message.getTopic());
        byte[] payload = message.getPayload();
        dos.writeInt(payload != null ? payload.length : 0);
        if (payload != null) {
            dos.write(payload);
        }
        dos.writeLong(message.getTimestamp());
        dos.writeInt(message.getHopCount());
        dos.flush();
        return baos.toByteArray();
    }

    private GossipProtocol.GossipMessage deserialize(byte[] data, int offset, int length) {
        try {
            DataInputStream dis = new DataInputStream(new ByteArrayInputStream(data, offset, length));
            int magic = dis.readInt();
            if (magic != GOSSIP_MAGIC) {
                log.debug("[UdpGossipTransport] invalid magic: 0x{}", Integer.toHexString(magic));
                return null;
            }
            GossipProtocol.GossipMessage message = new GossipProtocol.GossipMessage();
            message.setMessageId(readUTF(dis));
            message.setSourceNodeId(readUTF(dis));
            message.setTopic(readUTF(dis));
            int payloadLen = dis.readInt();
            if (payloadLen > 0 && payloadLen < MAX_UDP_SIZE) {
                byte[] payload = new byte[payloadLen];
                dis.readFully(payload);
                message.setPayload(payload);
            }
            message.setTimestamp(dis.readLong());
            message.setHopCount(dis.readInt());
            return message;
        } catch (Exception e) {
            log.debug("[UdpGossipTransport] deserialize error: {}", e.getMessage());
            return null;
        }
    }

    private void writeUTF(DataOutputStream dos, String value) throws Exception {
        if (value != null) {
            dos.writeUTF(value);
        } else {
            dos.writeUTF("");
        }
    }

    private String readUTF(DataInputStream dis) throws Exception {
        return dis.readUTF();
    }
}
