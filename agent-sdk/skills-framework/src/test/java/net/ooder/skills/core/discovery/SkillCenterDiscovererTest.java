package net.ooder.skills.core.discovery;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

import net.ooder.sc.testkit.FakeSkillCenterServer;
import net.ooder.skills.api.SkillDiscoverer;
import net.ooder.skills.api.SkillPackage;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ §44.6：{@link SkillCenterDiscoverer} 端到端验证（SDK 假中心 = {@link FakeSkillCenterServer}）。
 *
 * <p>补齐 §44.5 登记的验证缺口：该类已迁到 SDK 目录面（{@code catalog().skills(...)}），
 * 但端到端需假中心提供 {@code GET /api/sc/app/skills}（本次同步补齐）。</p>
 *
 * <p>覆盖：字段映射（含 manifest 与 tags/size）/ capability **请求参数**（服务端过滤）/
 * 三处"死路径转正"的**客户端过滤**（search、tags、scene）/ 非 2xx ⇒ 空且不外抛 /
 * 未配置 endpoint ⇒ 休眠且**不发请求** / 本地过滤器生效。</p>
 */
class SkillCenterDiscovererTest {

    private static SkillCenterDiscoverer discoverer(FakeSkillCenterServer fake) {
        SkillCenterDiscoverer d = new SkillCenterDiscoverer();
        d.setEndpoint(fake.baseUrl());
        d.setAuthToken(fake.token());
        return d;
    }

    @Test
    void discover_maps_center_rows_to_packages() throws Exception {
        try (FakeSkillCenterServer fake = FakeSkillCenterServer.start()) {
            fake.addSkill("sk-1", "技能一", "cap-a");
            SkillPackage p = discoverer(fake).discover().get(5, TimeUnit.SECONDS).get(0);

            assertEquals("sk-1", p.getSkillId());
            assertEquals("技能一", p.getName());
            assertEquals("1.0.0", p.getVersion());
            assertEquals("scene-1", p.getSceneId());
            assertEquals("sum-sk-1", p.getChecksum());
            assertEquals(1024L, p.getSize());
            assertEquals("skillcenter:" + fake.baseUrl(), p.getSource());
            assertEquals(Arrays.asList("t1", "t2"), p.getTags());
            assertNotNull(p.getManifest(), "应同步构造 manifest（字段口径与原实现一致）");
            assertEquals("com.example.sk-1", p.getManifest().getMainClass());
            assertEquals("ooder", p.getManifest().getAuthor());
            assertEquals("Apache-2.0", p.getManifest().getLicense());
            assertTrue(fake.hasRequest("GET", "/api/sc/app/skills"), "读面应经 SDK 目录面（app 面）");
        }
    }

    @Test
    void searchByCapability_is_filtered_by_center_not_locally() throws Exception {
        try (FakeSkillCenterServer fake = FakeSkillCenterServer.start()) {
            fake.addSkill("sk-a", "A", "cap-a");
            fake.addSkill("sk-b", "B", "cap-b");

            List<SkillPackage> hit = discoverer(fake).searchByCapability("cap-a").get(5, TimeUnit.SECONDS);

            // 关键判据：只有 1 行返回 ⇒ 证明 capability **确实作为请求参数**发给了中心
            // （若参数未发出，假中心会返回全部 2 行 —— 服务端过滤口径与真实中心一致）
            assertEquals(1, hit.size(), "capability 应由中心服务端过滤");
            assertEquals("sk-a", hit.get(0).getSkillId());
        }
    }

    @Test
    void dead_paths_are_served_by_client_side_filters() throws Exception {
        try (FakeSkillCenterServer fake = FakeSkillCenterServer.start()) {
            fake.addSkill("sk-1", "流程编排", "cap-a");
            fake.addSkill("sk-2", "报表导出", "cap-a");
            SkillCenterDiscoverer d = discoverer(fake);

            // 原 POST skills/search（app 面无此端点）⇒ 客户端匹配
            assertEquals("sk-1", d.search("流程").get(5, TimeUnit.SECONDS).get(0).getSkillId());
            assertTrue(d.search("不存在的关键词").get(5, TimeUnit.SECONDS).isEmpty());

            // 原 GET skills?sceneId=（app 面无该条件）⇒ 客户端按 sceneId 过滤（夹具两行均为 scene-1）
            assertEquals(2, d.discoverByScene("scene-1").get(5, TimeUnit.SECONDS).size());
            assertTrue(d.discoverByScene("scene-x").get(5, TimeUnit.SECONDS).isEmpty());

            // 标签：两行都带 t1 ⇒ 2；不存在标签 ⇒ 0
            assertEquals(2, d.searchByTags(Arrays.asList("t1")).get(5, TimeUnit.SECONDS).size());
            assertTrue(d.searchByTags(Arrays.asList("nope")).get(5, TimeUnit.SECONDS).isEmpty());

            // 按 id（原 GET skills/{id} 在 app 面不存在）⇒ 全量 + 客户端比对
            assertEquals("sk-2", d.discover("sk-2").get(5, TimeUnit.SECONDS).getSkillId());
            assertNull(d.discover("sk-none").get(5, TimeUnit.SECONDS), "未命中 ⇒ null（与原语义一致）");
        }
    }

    @Test
    void non_2xx_yields_empty_without_throwing() throws Exception {
        try (FakeSkillCenterServer fake = FakeSkillCenterServer.start()) {
            fake.addSkill("sk-1", "技能一", "cap-a");
            fake.setForceAppStatus(403);   // 仅 app 面被拒（nodeClient 不受影响）

            assertTrue(discoverer(fake).discover().get(5, TimeUnit.SECONDS).isEmpty(),
                    "非 2xx ⇒ 空列表（best-effort，不得外抛）");
            assertTrue(fake.hasRequest("GET", "/api/sc/app/skills"), "确实请求过中心（非未配置短路）");
        }
    }

    @Test
    void unconfigured_endpoint_is_dormant_and_sends_no_request() throws Exception {
        try (FakeSkillCenterServer fake = FakeSkillCenterServer.start()) {
            fake.addSkill("sk-1", "技能一", "cap-a");
            SkillCenterDiscoverer d = new SkillCenterDiscoverer();   // 未配置 endpoint ⇒ 休眠

            assertFalse(d.isAvailable());
            assertTrue(d.discover().get(5, TimeUnit.SECONDS).isEmpty());
            assertFalse(fake.hasRequest("GET", "/api/sc/app/skills"), "未配置 ⇒ 不应发出任何请求");
        }
    }

    @Test
    void local_filter_is_applied() throws Exception {
        try (FakeSkillCenterServer fake = FakeSkillCenterServer.start()) {
            fake.addSkill("sk-1", "技能一", "cap-a");
            SkillCenterDiscoverer d = discoverer(fake);

            SkillDiscoverer.DiscoveryFilter f = new SkillDiscoverer.DiscoveryFilter();
            f.setVersion("9.9.9");   // 与夹具的 1.0.0 不符 ⇒ 全被过滤
            d.setFilter(f);
            assertTrue(d.discover().get(5, TimeUnit.SECONDS).isEmpty(), "本地过滤器不匹配 ⇒ 空");

            f.setVersion("1.0.0");
            assertEquals(1, d.discover().get(5, TimeUnit.SECONDS).size(), "版本匹配 ⇒ 通过");
        }
    }
}
