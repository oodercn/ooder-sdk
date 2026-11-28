package net.ooder.a2a;

import net.ooder.msg.spi.MqttTransportPort;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * ★ P1-9（2026-11-05）：A2A 传输态与"不可投递原因"的可观测性测试。
 */
class A2AProtocolTransportStatusTest {

    private static A2AProtocolServiceImpl svc() {
        return new A2AProtocolServiceImpl();
    }

    @Test
    void localOnly_whenMqttDisabled() {
        A2AProtocolServiceImpl impl = svc();
        ReflectionTestUtils.setField(impl, "a2aMqttEnabled", false);
        ReflectionTestUtils.setField(impl, "a2aMqttBrokerUrl", "");
        ReflectionTestUtils.setField(impl, "localNodeId", "sandbox-local-8081");

        Map<String, Object> st = impl.transportStatus();
        assertThat(st.get("mode")).isEqualTo("local-only");
        assertThat(st.get("crossNodeReady")).isEqualTo(false);
        assertThat(st.get("nodeIdConfigured")).isEqualTo(true);
        assertThat(String.valueOf(st.get("remedy"))).contains("跨主机需启用 MQTT");
        assertThat((java.util.List<?>) st.get("subscribedTopics")).isEmpty();
    }

    @Test
    void enabledButDisconnected_keepsLocalOnly_andSaysWhy() {
        A2AProtocolServiceImpl impl = svc();
        ReflectionTestUtils.setField(impl, "a2aMqttEnabled", true);
        ReflectionTestUtils.setField(impl, "a2aMqttBrokerUrl", "tcp://user:pass@broker.local:1883");
        ReflectionTestUtils.setField(impl, "mqttConnected", false);
        ReflectionTestUtils.setField(impl, "localNodeId", "node-a");

        Map<String, Object> st = impl.transportStatus();
        assertThat(st.get("mode")).isEqualTo("local-only");
        assertThat(st.get("mqttEnabled")).isEqualTo(true);
        assertThat(st.get("mqttConnected")).isEqualTo(false);
        assertThat(String.valueOf(st.get("remedy"))).contains("未连接");
        // broker 必须脱敏
        assertThat(String.valueOf(st.get("brokerUrl"))).isEqualTo("tcp://***@broker.local:1883");
    }

    @Test
    void connected_marksCrossNodeReady() {
        A2AProtocolServiceImpl impl = svc();
        ReflectionTestUtils.setField(impl, "a2aMqttEnabled", true);
        ReflectionTestUtils.setField(impl, "a2aMqttBrokerUrl", "tcp://broker.local:1883");
        ReflectionTestUtils.setField(impl, "mqttConnected", true);
        ReflectionTestUtils.setField(impl, "mqttTransport", mock(MqttTransportPort.class));
        ReflectionTestUtils.setField(impl, "localNodeId", "node-a");

        Map<String, Object> st = impl.transportStatus();
        assertThat(st.get("mode")).isEqualTo("mqtt");
        assertThat(st.get("crossNodeReady")).isEqualTo(true);
        assertThat(String.valueOf(st.get("subscribedTopics")))
                .contains("node-a").contains("ooder/event/A2A/#");
    }

    @Test
    void connectedWithoutNodeId_warnsAboutWildcardSubscription() {
        A2AProtocolServiceImpl impl = svc();
        ReflectionTestUtils.setField(impl, "a2aMqttEnabled", true);
        ReflectionTestUtils.setField(impl, "mqttConnected", true);
        ReflectionTestUtils.setField(impl, "mqttTransport", mock(MqttTransportPort.class));
        ReflectionTestUtils.setField(impl, "localNodeId", "");

        Map<String, Object> st = impl.transportStatus();
        assertThat(st.get("nodeIdConfigured")).isEqualTo(false);
        assertThat(st.get("crossNodeReady")).isEqualTo(false);
        assertThat(String.valueOf(st.get("remedy"))).contains("nodeId");
        assertThat(String.valueOf(st.get("subscribedTopics"))).contains("+");
    }

    @Test
    void undeliverableReason_appendsActionableHint() {
        A2AProtocolServiceImpl impl = svc();
        ReflectionTestUtils.setField(impl, "a2aMqttEnabled", false);
        ReflectionTestUtils.setField(impl, "localNodeId", "node-a");
        String r = impl.enrichUndeliverableReason("无法定向投递");
        assertThat(r).startsWith("无法定向投递")
                .contains("-Dooder.a2a.mqtt.enabled=true")
                .contains("broker-url")
                .contains("node-a");
    }

    @Test
    void brokerMasking_removesUserInfoOnly() {
        assertThat(A2AProtocolServiceImpl.maskBroker("tcp://u:p@h:1883")).isEqualTo("tcp://***@h:1883");
        assertThat(A2AProtocolServiceImpl.maskBroker("tcp://h:1883")).isEqualTo("tcp://h:1883");
        assertThat(A2AProtocolServiceImpl.maskBroker("")).isEqualTo("");
    }
}
