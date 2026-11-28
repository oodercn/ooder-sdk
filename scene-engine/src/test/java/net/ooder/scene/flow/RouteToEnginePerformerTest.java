package net.ooder.scene.flow;

import net.ooder.scene.collaboration.UnifiedPerformerConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ★ W-05（2026-11-06）：办理人"静默跳过"改有声后的收集 / fail-closed 口径。
 *
 * <p>背景：引擎只能按人员 id 落办理人，ROLE/GROUP/RULE 等类型无法展开。本用例钉住口径：</p>
 * <ul>
 *   <li>USER（含未写类型）直通候选；ROLE/GROUP 保留 role:/group: 前缀交桥接层展开；
 *       其余类型逐个进 skipped 列表供调用方 WARN；</li>
 *   <li>HUMAN 目标声明了办理人却一个候选都没有 ⇒ fail-closed（不创建活动）；</li>
 *   <li>未声明办理人 ⇒ 不 fail-closed（沿用引擎默认）。</li>
 * </ul>
 */
class RouteToEnginePerformerTest {

    private static Map<String, Object> performer(String type, String id) {
        Map<String, Object> m = new HashMap<>();
        if (type != null) {
            m.put("performerType", type);
        }
        m.put("performerId", id);
        return m;
    }

    private static UnifiedPerformerConfig config(List<Map<String, Object>> list) {
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("performerList", list);
        return UnifiedPerformerConfig.fromConfig(cfg);
    }

    @Test
    @DisplayName("USER 进候选；ROLE/GROUP 以 role:/group: 前缀进候选（交桥接层展开）；RULE 逐个进 skipped")
    void collectSplitsUserAndNonUser() {
        UnifiedPerformerConfig cfg = config(Arrays.asList(
                performer("USER", "test"),
                performer("ROLE", "EMPLOYEE"),
                performer("PERFORMER_GROUP", "g-review"),
                performer("PERFORMER_RULE", "r-1"),
                performer(null, "admin")));

        List<String> users = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        RouteToEngine.collectUserPerformers(cfg, users, skipped);

        assertEquals(Arrays.asList("test", "role:EMPLOYEE", "group:g-review", "admin"), users,
                "USER 与未写类型直通；ROLE/GROUP 保留前缀交桥接层展开，且保持原顺序");
        assertEquals(Arrays.asList("PERFORMER_RULE:r-1"), skipped,
                "仍无法展开的类型必须逐条留痕");
    }

    @Test
    @DisplayName("仅配 ROLE 时仍有候选（不在收集阶段 fail-closed），由桥接层展开结果决定")
    void roleOnlyConfigStillHasCandidates() {
        UnifiedPerformerConfig cfg = config(Arrays.asList(performer("ROLE", "EMPLOYEE")));
        List<String> users = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        RouteToEngine.collectUserPerformers(cfg, users, skipped);

        assertEquals(Arrays.asList("role:EMPLOYEE"), users);
        assertTrue(skipped.isEmpty());
        assertFalse(RouteToEngine.failClosedOnPerformers("HUMAN", users, true),
                "角色候选非空 → 交给 resolvePersons 展开；展开为空时由 routeTo 前的空结果 fail-closed");
    }

    @Test
    @DisplayName("performerList 为空或 id 为空时不得产生可用候选")
    void collectHandlesEmpty() {
        List<String> users = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        RouteToEngine.collectUserPerformers(config(Arrays.asList(performer("USER", " "))), users, skipped);
        assertTrue(users.isEmpty());
        assertEquals(1, skipped.size(), "空 id 也要留痕");

        users.clear();
        skipped.clear();
        RouteToEngine.collectUserPerformers(null, users, skipped);
        assertTrue(users.isEmpty());
        assertTrue(skipped.isEmpty());
        assertFalse(RouteToEngine.hasDeclaredPerformers(null, null));
    }

    @Test
    @DisplayName("声明判定：performerList 或 legacy performers 非空即为已声明")
    void declaredPerformers() {
        UnifiedPerformerConfig cfg = config(Arrays.asList(performer("ROLE", "EMPLOYEE")));
        assertTrue(RouteToEngine.hasDeclaredPerformers(cfg, null));
        assertTrue(RouteToEngine.hasDeclaredPerformers(null, Arrays.asList("EMPLOYEE")));
        assertFalse(RouteToEngine.hasDeclaredPerformers(null, new ArrayList<>()));
        assertFalse(RouteToEngine.hasDeclaredPerformers(config(new ArrayList<>()), null));
    }

    @Test
    @DisplayName("HUMAN + 已声明 + 无可用 USER ⇒ fail-closed；其余组合放行")
    void failClosedRule() {
        assertTrue(RouteToEngine.failClosedOnPerformers("HUMAN", new ArrayList<>(), true),
                "全角色/全解析不了必须不创建活动");
        assertFalse(RouteToEngine.failClosedOnPerformers("HUMAN", Arrays.asList("test"), true));
        assertFalse(RouteToEngine.failClosedOnPerformers("HUMAN", new ArrayList<>(), false),
                "没配办理人沿用引擎默认，不算配置错误");
        assertFalse(RouteToEngine.failClosedOnPerformers("TASK", new ArrayList<>(), true),
                "非 HUMAN 目标不扩大影响面");
    }
}
