package net.ooder.scene.flow.definition;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * ★ S2/G3: {@link ActivityDefinition.EventMode} 解析与全局缺省回落回归用例。
 */
class EventModeTest {

    @Test
    @DisplayName("G3-1 声明解析：已知/未知/空")
    void fromCode() {
        assertEquals(ActivityDefinition.EventMode.SYNC_PAUSE, ActivityDefinition.EventMode.fromCode("SYNC_PAUSE"));
        assertEquals(ActivityDefinition.EventMode.PARALLEL_HOOK, ActivityDefinition.EventMode.fromCode("parallel_hook"));
        assertNull(ActivityDefinition.EventMode.fromCode("bogus"));
        assertNull(ActivityDefinition.EventMode.fromCode(null));
    }

    @Test
    @DisplayName("G3-2 resolve：活动声明优先")
    void resolveDeclaredWins() {
        assertEquals(ActivityDefinition.EventMode.PARALLEL_HOOK,
                ActivityDefinition.EventMode.resolve(ActivityDefinition.EventMode.PARALLEL_HOOK, "SYNC_PAUSE"));
        assertEquals(ActivityDefinition.EventMode.SYNC_PAUSE,
                ActivityDefinition.EventMode.resolve(ActivityDefinition.EventMode.SYNC_PAUSE, "PARALLEL_HOOK"));
    }

    @Test
    @DisplayName("G3-3 resolve：未声明 ⇒ 取全局缺省（可回退 PARALLEL_HOOK）")
    void resolveGlobalDefault() {
        assertEquals(ActivityDefinition.EventMode.PARALLEL_HOOK,
                ActivityDefinition.EventMode.resolve(null, "PARALLEL_HOOK"));
        assertEquals(ActivityDefinition.EventMode.SYNC_PAUSE,
                ActivityDefinition.EventMode.resolve(null, "SYNC_PAUSE"));
    }

    @Test
    @DisplayName("G3-4 resolve：全局缺省缺失/非法 ⇒ 回落 SYNC_PAUSE(默认)")
    void resolveFallback() {
        assertEquals(ActivityDefinition.EventMode.SYNC_PAUSE, ActivityDefinition.EventMode.resolve(null, null));
        assertEquals(ActivityDefinition.EventMode.SYNC_PAUSE, ActivityDefinition.EventMode.resolve(null, ""));
        assertEquals(ActivityDefinition.EventMode.SYNC_PAUSE, ActivityDefinition.EventMode.resolve(null, "garbage"));
    }
}
