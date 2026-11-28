package net.ooder.sc.client;

import net.ooder.sc.client.internal.ScHttp;
import net.ooder.sc.client.internal.ScResponse;
import net.ooder.sc.client.internal.ScStream;
import net.ooder.sc.spi.SkillCenterClient;
import net.ooder.sc.spi.address.AgentAddress;
import net.ooder.sc.spi.address.ResolvedTarget;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ 组播寻址（{@code resolveCandidates}）单测 · 2026-10-13
 *
 * <p>覆盖**线上实测发现的缺口**：中心对"只给 {@code skills}/{@code role}"（无 agentId/nodeId）
 * 的响应是<b>在线候选集</b>（{@code candidates[]}，**无顶层 {@code nodeId}**）；旧实现只读顶层
 * {@code nodeId} ⇒ 判"不可投递"并写负缓存 ⇒ capability 寻址**永远 null**
 * （线上 {@code resolve(capabilityOnly)} 实测 null 才暴露）。</p>
 */
class DirectoryMulticastFlowTest {

    /** 本用例只走 resolve 回源 ⇒ 只需实现 {@code post}（避免再复制一份全量桩）。 */
    private static final class PostOnly implements ScHttp {

        private final List<String> paths = new ArrayList<String>();
        private final ScResponse response;

        PostOnly(ScResponse response) {
            this.response = response;
        }

        List<String> paths() {
            return paths;
        }

        @Override
        public ScResponse get(String path) {
            throw new UnsupportedOperationException("本用例不应走 GET: " + path);
        }

        @Override
        public ScResponse get(String path, java.util.Map<String, String> extraHeaders) {
            throw new UnsupportedOperationException("本用例不应走 GET: " + path);
        }

        @Override
        public ScResponse post(String path, Map<String, Object> body) {
            paths.add(path);
            return response;
        }

        @Override
        public ScResponse put(String path, Map<String, Object> body) {
            throw new UnsupportedOperationException("本用例不应走 PUT: " + path);
        }

        @Override
        public ScResponse exchange(String method, String path, Map<String, Object> body, String bearer) {
            paths.add(path);
            return response;
        }

        @Override
        public ScStream stream(String path) {
            throw new UnsupportedOperationException("本用例不应建流");
        }
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private static SkillCenterClient client(ScHttp http) {
        return new DefaultSkillCenterClient(SkillCenterClientBuilder.builder()
                .endpoint("http://fake-center:8125").nodeName("it-node").sseEnabled(false), http);
    }

    @Test
    void capability_only_resolves_to_candidate_set() {
        PostOnly http = new PostOnly(ScResponse.of(200, map(
                "matched", Boolean.TRUE,
                "multicast", Boolean.TRUE,
                "matchedBy", "skills-multicast",
                "count", 2,
                "candidates", List.of(
                        map("nodeId", "bpm-5340", "skillId", "mcp-server"),
                        map("nodeId", "studio-8104", "skillId", "mcp-server")))));
        SkillCenterClient c = client(http);

        List<ResolvedTarget> cands = c.directory().resolveCandidates(
                AgentAddress.capabilityOnly("mcp-server"));

        assertEquals(2, cands.size(), "组播响应应解析为 2 个候选（旧实现为 0）");
        assertEquals("bpm-5340", cands.get(0).getNodeId());
        assertEquals("studio-8104", cands.get(1).getNodeId());
        assertEquals("skills-multicast", cands.get(0).getMatchedBy(), "应保留中心口径 matchedBy");
    }

    @Test
    void multicast_does_not_poison_single_point_cache() {
        // ★ 关键回归：组播响应**不得**写负缓存 —— 否则"单点无解"会被固化成"确知不存在"，
        //   掩盖新上线的候选（且让能力寻址在负 TTL 内恒 null）。
        PostOnly http = new PostOnly(ScResponse.of(200, map(
                "matched", Boolean.TRUE, "multicast", Boolean.TRUE, "matchedBy", "skills-multicast",
                "candidates", List.of(map("nodeId", "bpm-5340", "skillId", "mcp-server")))));
        SkillCenterClient c = client(http);

        assertNull(c.directory().resolve(AgentAddress.capabilityOnly("mcp-server")),
                "组播 ⇒ 单点语义无唯一答案 ⇒ null");
        int afterFirst = http.paths().size();
        assertNull(c.directory().resolve(AgentAddress.capabilityOnly("mcp-server")),
                "第二次仍应为 null");
        assertTrue(http.paths().size() > afterFirst,
                "★ 第二次必须**再回源**（证明组播未写负缓存）: " + http.paths());
        // 且候选集仍可取
        assertEquals(1, c.directory().resolveCandidates(
                AgentAddress.capabilityOnly("mcp-server")).size());
    }

    @Test
    void single_hit_still_returns_singleton() {
        PostOnly http = new PostOnly(ScResponse.of(200, map(
                "matched", Boolean.TRUE, "nodeId", "studio-8104", "agentId", "fin.tax",
                "webUrl", "http://127.0.0.1:8104", "matchedBy", "agentId")));
        SkillCenterClient c = client(http);

        List<ResolvedTarget> cands = c.directory().resolveCandidates(AgentAddress.capabilityOnly("x-skill"));
        assertEquals(1, cands.size(), "单点命中应返回单元素候选集");
        assertEquals("studio-8104", cands.get(0).getNodeId());
        assertEquals("http://127.0.0.1:8104", cands.get(0).getWebUrl());
    }
}
