package net.ooder.sc.client.skillcenter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * ★ 2026-11-06：{@link AdvertiseUrls} 单一口径回归 —— 重点锁住"绝不产出 {@code http://:port}"。
 */
class AdvertiseUrlsTest {

    @Test
    @DisplayName("合法 http(s) 地址原样保留（不重写 loopback，避免单机部署被改成网卡地址）")
    void keepsValidUrl() {
        assertEquals("http://127.0.0.1:8081", AdvertiseUrls.normalize("http://127.0.0.1:8081"));
        assertEquals("https://10.1.2.3:8443", AdvertiseUrls.normalize(" https://10.1.2.3:8443 "));
    }

    @Test
    @DisplayName("缺 host / 非法 scheme ⇒ normalize 返回 null")
    void rejectsBadUrl() {
        assertNull(AdvertiseUrls.normalize("http://:8099"));
        assertNull(AdvertiseUrls.normalize("ftp://10.1.2.3:21"));
        assertNull(AdvertiseUrls.normalize(""));
        assertNull(AdvertiseUrls.normalize(null));
    }

    @Test
    @DisplayName("缺 host 的候选 ⇒ 用已知 ip + 端口重建（不再出现 http://:port）")
    void rebuildsMissingHost() {
        assertEquals("http://10.1.2.3:8099", AdvertiseUrls.resolve("http://:8099", "10.1.2.3", 8099));
    }

    @Test
    @DisplayName("回环 ip 不作为 host 候选，改用探测结果（探测不到 ⇒ null，绝不出坏 URL）")
    void ignoresLoopbackCandidateIp() {
        String detected = AdvertiseUrls.detectHost("127.0.0.1");
        String resolved = AdvertiseUrls.resolve(null, "127.0.0.1", 8104);
        if (detected == null) {
            assertNull(resolved);
        } else {
            assertEquals("http://" + AdvertiseUrls.formatHost(detected) + ":8104", resolved);
        }
    }

    @Test
    @DisplayName("IPv6 host 需要方括号")
    void formatsIpv6() {
        assertEquals("[fe80::1]", AdvertiseUrls.formatHost("fe80::1"));
        assertEquals("[fe80::1]", AdvertiseUrls.formatHost("[fe80::1]"));
        assertEquals("10.1.2.3", AdvertiseUrls.formatHost("10.1.2.3"));
    }
}
